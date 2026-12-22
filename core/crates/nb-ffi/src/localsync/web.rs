//! Browsers on the same Wi-Fi join the tablet (local sync, step 3).
//!
//! The tablet serves a small web client (`web/index.html`, `web/app.js`) and a WebSocket on its
//! local sync port. A browser opens `http://<tablet address>:<port>/k/<token>/`, where the token
//! (from [`super::LocalSync::start_hosting`]) says whether it may write or only look. The tablet
//! does every merge: the browser sends finished strokes and erasures, and gets the page's items
//! back as they change (also what paired devices and other browsers write), and the pens of the
//! others. Nothing is kept in the browser.
//!
//! The page and the WebSocket are plain HTTP on the local network: the token keeps out who does
//! not have the link, but someone who can read the Wi-Fi's traffic could read the pages shown
//! (see docs/local-sync.md). Hosting is off until the tablet turns it on, and stops with sync.

use super::docs::{parse_key, Key};
use super::wire::{hex, random};
use super::{LocalSyncListener, Shared};
use crate::PageDoc;
use nb_model::{Item, Op};
use serde::Deserialize;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::io::{Read, Write};
use std::net::TcpStream;
use std::sync::atomic::Ordering;
use std::sync::Arc;
use std::time::{Duration, Instant};

const INDEX: &str = include_str!("web/index.html");
const APP: &str = include_str!("web/app.js");
/// How often an open page is checked for changes made elsewhere.
const PAGE_EVERY: Duration = Duration::from_millis(150);

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Role {
    Edit,
    View,
}

/// A browser's pen, for the tablet and the other browsers.
#[derive(Clone)]
pub(crate) struct WebPen {
    pub(crate) sid: String,
    pub(crate) page: String,
    pub(crate) name: String,
    pub(crate) x: f64,
    pub(crate) y: f64,
    pub(crate) active: bool,
    pub(crate) at: Instant,
}

pub(crate) fn new_token() -> String {
    hex(&random::<16>())
}

/// The request bytes already read, then the rest of the connection.
struct Prefixed {
    pre: Vec<u8>,
    pos: usize,
    s: TcpStream,
}

impl Read for Prefixed {
    fn read(&mut self, buf: &mut [u8]) -> std::io::Result<usize> {
        if self.pos < self.pre.len() {
            let n = buf.len().min(self.pre.len() - self.pos);
            buf[..n].copy_from_slice(&self.pre[self.pos..self.pos + n]);
            self.pos += n;
            return Ok(n);
        }
        self.s.read(buf)
    }
}

impl Write for Prefixed {
    fn write(&mut self, buf: &[u8]) -> std::io::Result<usize> {
        self.s.write(buf)
    }
    fn flush(&mut self) -> std::io::Result<()> {
        self.s.flush()
    }
}

fn respond(s: &mut TcpStream, status: &str, kind: &str, body: &[u8]) {
    let head = format!(
        "HTTP/1.1 {status}\r\nContent-Type: {kind}\r\nContent-Length: {}\r\nCache-Control: no-store\r\n\
         Referrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\n\
         Content-Security-Policy: default-src 'self'; img-src 'self' data: blob:; connect-src 'self' ws: wss:; style-src 'self' 'unsafe-inline'\r\n\
         Connection: close\r\n\r\n",
        body.len()
    );
    let _ = s.write_all(head.as_bytes());
    let _ = s.write_all(body);
    let _ = s.flush();
}

fn mime_of(b: &[u8]) -> &'static str {
    if b.starts_with(b"\x89PNG") {
        "image/png"
    } else if b.starts_with(&[0xff, 0xd8]) {
        "image/jpeg"
    } else if b.starts_with(b"GIF8") {
        "image/gif"
    } else if b.starts_with(b"RIFF") && b.get(8..12) == Some(b"WEBP") {
        "image/webp"
    } else if crate::docexport::is_svg(b) {
        "image/svg+xml"
    } else {
        "application/octet-stream"
    }
}

/// Serve one HTTP connection whose first 4 bytes (`magic`) were already read.
pub(crate) fn serve(mut s: TcpStream, magic: [u8; 4], shared: Arc<Shared>, listener: Arc<dyn LocalSyncListener>) {
    let mut head = magic.to_vec();
    let mut b = [0u8; 1024];
    while !head.windows(4).any(|w| w == b"\r\n\r\n") {
        if head.len() > 16 * 1024 {
            return;
        }
        match s.read(&mut b) {
            Ok(0) | Err(_) => return,
            Ok(n) => head.extend_from_slice(&b[..n]),
        }
    }
    let text = String::from_utf8_lossy(&head).into_owned();
    let line = text.lines().next().unwrap_or_default();
    let mut parts = line.split(' ');
    let (method, path) = (parts.next().unwrap_or_default(), parts.next().unwrap_or_default());
    if method != "GET" {
        return respond(&mut s, "405 Method Not Allowed", "text/plain", b"");
    }
    let path = path.split('?').next().unwrap_or_default();
    let Some(rest) = path.strip_prefix("/k/") else {
        return respond(&mut s, "404 Not Found", "text/plain", b"Not found");
    };
    let (token, route) = rest.split_once('/').unwrap_or((rest, ""));
    let role = shared.hosting.lock().unwrap().get(token).copied();
    let Some(role) = role else {
        return respond(
            &mut s,
            "404 Not Found",
            "text/plain",
            b"This link no longer works. Ask for a new one on the tablet.",
        );
    };
    match route {
        "" => respond(&mut s, "200 OK", "text/html; charset=utf-8", INDEX.as_bytes()),
        "app.js" => respond(&mut s, "200 OK", "text/javascript; charset=utf-8", APP.as_bytes()),
        "api/notebooks" => {
            let list = shared.docs.lock().unwrap().web_notebooks();
            let v: Vec<Value> = list
                .into_iter()
                .map(|(sid, title, pages)| json!({ "id": sid, "title": title, "pages": pages }))
                .collect();
            let body = json!({ "notebooks": v, "canWrite": role == Role::Edit, "host": shared.name }).to_string();
            respond(&mut s, "200 OK", "application/json", body.as_bytes())
        }
        "ws" => {
            let ws = tungstenite::accept(Prefixed { pre: head, pos: 0, s });
            if let Ok(ws) = ws {
                socket(ws, role, shared, listener);
            }
        }
        r if r.starts_with("asset/") => {
            // asset/<sid>/<page>/<hash>
            let mut it = r["asset/".len()..].split('/');
            let (sid, page, hash) = (
                it.next().unwrap_or_default(),
                it.next().unwrap_or_default(),
                it.next().unwrap_or_default(),
            );
            let bytes = page_doc(&shared, sid, page).and_then(|d| d.state.lock().unwrap().doc.asset(hash));
            match bytes {
                Some(b) => respond(&mut s, "200 OK", mime_of(&b), &b),
                None => respond(&mut s, "404 Not Found", "text/plain", b""),
            }
        }
        _ => respond(&mut s, "404 Not Found", "text/plain", b"Not found"),
    }
}

/// The page `page` of notebook `sid`, opened (shared with the app) if it exists here.
fn page_doc(shared: &Shared, sid: &str, page: &str) -> Option<Arc<PageDoc>> {
    let Some(Key::Page(sid, page)) = parse_key(&format!("p/{sid}/{page}")) else {
        return None;
    };
    let path = shared.docs.lock().unwrap().page_path(&sid, &page)?;
    if !path.exists() {
        return None;
    }
    PageDoc::open(path.to_string_lossy().into_owned()).ok()
}

#[derive(Deserialize)]
#[serde(tag = "t", rename_all = "lowercase")]
enum FromBrowser {
    Open {
        nb: String,
        page: String,
    },
    Stroke {
        tool: String,
        color: u32,
        width: f64,
        points: Vec<f64>,
    },
    Erase {
        ids: Vec<String>,
    },
    Pen {
        x: f64,
        y: f64,
        active: bool,
    },
    Name {
        name: String,
    },
}

fn send(ws: &mut tungstenite::WebSocket<Prefixed>, v: Value) -> bool {
    ws.send(tungstenite::Message::Text(v.to_string().into())).is_ok()
}

/// One browser, until it leaves or hosting stops.
fn socket(
    mut ws: tungstenite::WebSocket<Prefixed>,
    role: Role,
    shared: Arc<Shared>,
    listener: Arc<dyn LocalSyncListener>,
) {
    let _ = ws.get_mut().s.set_read_timeout(Some(Duration::from_millis(30)));
    let client = format!("web-{}", hex(&random::<4>()));
    let mut name = "Browser".to_string();
    let mut open: Option<(String, String, String, Arc<PageDoc>)> = None; // sid, page, dir, doc
    let mut sent: HashMap<String, String> = HashMap::new();
    let mut sent_order: Vec<String> = vec![];
    let mut last_check = Instant::now();
    let mut seen_pens: HashMap<String, u64> = HashMap::new();
    let mut host_pen_seq = 0u64;
    loop {
        if shared.stop.load(Ordering::Relaxed) || !shared.hosting.lock().unwrap().values().any(|r| *r == role) {
            let _ = ws.close(None);
            break;
        }
        match ws.read() {
            Ok(tungstenite::Message::Text(t)) => {
                let Ok(msg) = serde_json::from_str::<FromBrowser>(&t) else {
                    continue;
                };
                match msg {
                    FromBrowser::Name { name: n } => name = n.chars().filter(|c| !c.is_control()).take(40).collect(),
                    FromBrowser::Open { nb, page } => {
                        let dir = shared.docs.lock().unwrap().dir_of_sid(&nb);
                        open = match (dir, page_doc(&shared, &nb, &page)) {
                            (Some(dir), Some(doc)) => Some((nb, page, dir, doc)),
                            _ => None,
                        };
                        sent.clear();
                        sent_order.clear();
                        last_check = Instant::now() - PAGE_EVERY;
                        if open.is_none() && !send(&mut ws, json!({ "t": "missing" })) {
                            break;
                        }
                    }
                    FromBrowser::Stroke {
                        tool,
                        color,
                        width,
                        points,
                    } if role == Role::Edit => {
                        let Some((_, page, dir, doc)) = &open else { continue };
                        if let Some(item) = stroke_item(&tool, color, width, &points) {
                            let mut st = doc.state.lock().unwrap();
                            let at = st.doc.page().items.len();
                            st.commit(Op::Add(vec![(at, item)]));
                            drop(st);
                            listener.on_changed(dir.clone(), Some(page.clone()));
                        }
                    }
                    FromBrowser::Erase { ids } if role == Role::Edit => {
                        let Some((_, page, dir, doc)) = &open else { continue };
                        let ids: Vec<String> = ids.into_iter().take(10_000).collect();
                        if doc.delete_items(ids) {
                            listener.on_changed(dir.clone(), Some(page.clone()));
                        }
                    }
                    FromBrowser::Pen { x, y, active } if x.is_finite() && y.is_finite() => {
                        let Some((sid, page, dir, _)) = &open else { continue };
                        let pen = WebPen {
                            sid: sid.clone(),
                            page: page.clone(),
                            name: name.clone(),
                            x,
                            y,
                            active,
                            at: Instant::now(),
                        };
                        shared
                            .web_pens
                            .lock()
                            .unwrap()
                            .insert(client.clone(), (pen, next_seq()));
                        listener.on_presence(dir.clone(), page.clone(), client.clone(), name.clone(), x, y, active);
                    }
                    _ => {}
                }
            }
            Ok(tungstenite::Message::Close(_)) => break,
            Ok(_) => {}
            Err(tungstenite::Error::Io(e))
                if matches!(e.kind(), std::io::ErrorKind::WouldBlock | std::io::ErrorKind::TimedOut) => {}
            Err(_) => break,
        }
        let Some((sid, page, dir, doc)) = &open else { continue };
        // The page's items as they are now: send the ones the browser lacks.
        if last_check.elapsed() >= PAGE_EVERY {
            last_check = Instant::now();
            let p = doc.state.lock().unwrap().doc.page().clone();
            let order: Vec<String> = p.items.iter().map(|i| i.id.clone()).collect();
            let mut upsert = vec![];
            for item in &p.items {
                let j = serde_json::to_string(item).unwrap_or_default();
                if sent.get(&item.id) != Some(&j) {
                    upsert.push(serde_json::from_str::<Value>(&j).unwrap_or(Value::Null));
                    sent.insert(item.id.clone(), j);
                }
            }
            if !upsert.is_empty() || order != sent_order {
                sent.retain(|k, _| order.contains(k));
                let msg = json!({
                    "t": "items", "order": order, "upsert": upsert,
                    "template": p.template, "size": p.size,
                    "layers": p.layers, "layerOf": p.layer_of,
                });
                sent_order = order;
                if !send(&mut ws, msg) {
                    break;
                }
            }
        }
        // The tablet's pen and the other browsers' pens on this page.
        let host = shared.presence.lock().unwrap().clone();
        if host.seq != host_pen_seq {
            host_pen_seq = host.seq;
            if let Some(h) = host.at.filter(|h| h.dir == *dir && h.page == *page) {
                if !send(
                    &mut ws,
                    json!({ "t": "pen", "id": "host", "name": shared.name, "x": h.x, "y": h.y, "active": h.active }),
                ) {
                    break;
                }
            }
        }
        let pens: Vec<(String, WebPen, u64)> = shared
            .web_pens
            .lock()
            .unwrap()
            .iter()
            .filter(|(id, (p, _))| {
                **id != client && p.sid == *sid && p.page == *page && p.at.elapsed() < Duration::from_secs(5)
            })
            .map(|(id, (p, seq))| (id.clone(), p.clone(), *seq))
            .collect();
        for (id, p, seq) in pens {
            if seen_pens.get(&id) == Some(&seq) {
                continue;
            }
            seen_pens.insert(id.clone(), seq);
            if !send(
                &mut ws,
                json!({ "t": "pen", "id": id, "name": p.name, "x": p.x, "y": p.y, "active": p.active }),
            ) {
                break;
            }
        }
    }
    shared.web_pens.lock().unwrap().remove(&client);
}

fn next_seq() -> u64 {
    static SEQ: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);
    SEQ.fetch_add(1, Ordering::Relaxed)
}

/// A stroke from the browser: `points` is x, y, pressure, … in page units.
fn stroke_item(tool: &str, color: u32, width: f64, points: &[f64]) -> Option<Item> {
    if points.len() < 3 || points.len() > 3 * 20_000 || !(0.1..=200.0).contains(&width) {
        return None;
    }
    let tool = match tool {
        "highlighter" => "highlighter",
        _ => "pen",
    };
    let pts: Vec<Value> = points
        .chunks_exact(3)
        .filter(|c| c.iter().all(|v| v.is_finite()))
        .map(|c| json!({ "x": c[0], "y": c[1], "p": c[2].clamp(0.0, 1.0) }))
        .collect();
    if pts.is_empty() {
        return None;
    }
    let v = json!({
        "id": format!("w{}", hex(&random::<8>())),
        "content": { "type": "stroke", "tool": tool, "color": color & 0xFF_FFFF, "width": width, "points": pts, "interp": null },
    });
    serde_json::from_value(v).ok()
}
