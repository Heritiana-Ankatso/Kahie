//! One connection between two paired devices, after the handshake (`wire`).
//!
//! Messages (first byte):
//! - `1` HELLO: JSON `{device, name}`.
//! - `2` INVENTORY: JSON `{docs: {key: version (hex)}, nb: {sync id: meta}, gone: [sync id]}`:
//!   what this device holds. Sent at the start and every [`INVENTORY_EVERY`].
//! - `3` PART: `key length (u16) ‖ key ‖ part (u32) ‖ parts (u32) ‖ [version length (u32) ‖
//!   sender's version, first part only] ‖ bytes`: changes of one document, cut into parts of at
//!   most [`PART`] bytes.
//!
//! Each side keeps the version it believes the other holds for every document and, every
//! [`PUSH_EVERY`] (sooner after an inventory), sends what the other lacks (`updates_since`).
//! Merging is the CRDT's job, so a change received twice or out of order does no harm.

use super::docs::{Changed, NotebookMeta};
use super::wire::{self, hex, unhex, Channel};
use super::{LocalSyncListener, Shared};
use loro::VersionVector;
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashMap};
use std::net::TcpStream;
use std::sync::atomic::Ordering;
use std::sync::mpsc;
use std::sync::Arc;
use std::time::{Duration, Instant};

const PART: usize = 1 << 20;
// Tests use a long period so that they show open pages arriving through the live path.
const PUSH_EVERY: Duration = Duration::from_millis(if cfg!(test) { 3000 } else { 2000 });
/// Open documents (being written in) are checked this often, so writing shows up live.
const LIVE_EVERY: Duration = Duration::from_millis(150);
/// The pen position is sent at most this often.
const PRESENCE_EVERY: Duration = Duration::from_millis(50);
const INVENTORY_EVERY: Duration = Duration::from_secs(if cfg!(test) { 1 } else { 20 });

/// No message (not even the periodic inventory) for this long: the other device is gone.
const SILENT_LIMIT: Duration = Duration::from_secs(if cfg!(test) { 10 } else { 70 });

#[derive(Serialize, Deserialize)]
struct Hello {
    device: String,
    name: String,
}

#[derive(Serialize, Deserialize, Default)]
struct Inventory {
    docs: BTreeMap<String, String>,
    #[serde(default)]
    nb: BTreeMap<String, NotebookMeta>,
    #[serde(default)]
    gone: Vec<String>,
}

fn encode_part(key: &str, index: u32, count: u32, vv: Option<&[u8]>, bytes: &[u8]) -> Vec<u8> {
    let mut m = Vec::with_capacity(bytes.len() + key.len() + 32);
    m.push(3);
    m.extend_from_slice(&(key.len() as u16).to_be_bytes());
    m.extend_from_slice(key.as_bytes());
    m.extend_from_slice(&index.to_be_bytes());
    m.extend_from_slice(&count.to_be_bytes());
    if let Some(v) = vv {
        m.extend_from_slice(&(v.len() as u32).to_be_bytes());
        m.extend_from_slice(v);
    }
    m.extend_from_slice(bytes);
    m
}

struct Part {
    key: String,
    index: u32,
    count: u32,
    vv: Option<Vec<u8>>,
    bytes: Vec<u8>,
}

fn decode_part(m: &[u8]) -> Option<Part> {
    let take = |m: &[u8], at: usize, n: usize| m.get(at..at + n).map(<[u8]>::to_vec);
    let kl = u16::from_be_bytes(m.get(1..3)?.try_into().ok()?) as usize;
    let key = String::from_utf8(take(m, 3, kl)?).ok()?;
    let mut at = 3 + kl;
    let index = u32::from_be_bytes(m.get(at..at + 4)?.try_into().ok()?);
    let count = u32::from_be_bytes(m.get(at + 4..at + 8)?.try_into().ok()?);
    at += 8;
    if count == 0 || index >= count || count > 100_000 {
        return None;
    }
    let vv = if index == 0 {
        let vl = u32::from_be_bytes(m.get(at..at + 4)?.try_into().ok()?) as usize;
        let v = take(m, at + 4, vl)?;
        at += 4 + vl;
        Some(v)
    } else {
        None
    };
    Some(Part {
        key,
        index,
        count,
        vv,
        bytes: m.get(at..)?.to_vec(),
    })
}

/// An update being received: parts so far, the sender's version, the bytes.
type Assembling = (u32, Option<Vec<u8>>, Vec<u8>);

#[derive(Serialize, Deserialize)]
struct PresenceMsg {
    nb: String,
    page: String,
    x: f64,
    y: f64,
    active: bool,
}

/// What we know of the other device.
#[derive(Default)]
struct Peer {
    /// The version it holds (at least) of each document.
    vv: HashMap<String, VersionVector>,
    /// Notebooks it removed for good.
    gone: Vec<String>,
    /// Documents it declined.
    refused: std::collections::HashSet<String>,
}

/// Send each document of `docs` that the other device lacks.
fn push(
    shared: &Shared,
    docs: BTreeMap<String, VersionVector>,
    peer: &mut Peer,
    writer: &mut TcpStream,
    key: &mut wire::Sealer,
) -> Result<(), String> {
    for (k, local) in docs {
        let sid = k.split('/').nth(1).unwrap_or_default();
        if peer.gone.iter().any(|g| g == sid) || peer.refused.contains(&k) {
            continue;
        }
        let known = peer.vv.get(&k).cloned().unwrap_or_default();
        if known.includes_vv(&local) {
            continue;
        }
        let Some(bytes) = shared.docs.lock().unwrap().updates_for(&k, &known) else {
            continue;
        };
        let vv = local.encode();
        let chunks: Vec<&[u8]> = if bytes.is_empty() {
            vec![&[][..]]
        } else {
            bytes.chunks(PART).collect()
        };
        let count = chunks.len() as u32;
        for (i, c) in chunks.into_iter().enumerate() {
            wire::send(
                writer,
                key,
                &encode_part(&k, i as u32, count, (i == 0).then_some(&vv[..]), c),
            )?;
        }
        let mut merged = known;
        merged.merge(&local);
        peer.vv.insert(k, merged);
    }
    Ok(())
}

pub(crate) struct Session {
    pub(crate) peer_device: String,
    pub(crate) peer_name: String,
}

/// Run a connection until it fails or the node stops. Returns why it ended.
pub(crate) fn run(stream: TcpStream, ch: Channel, shared: Arc<Shared>, listener: Arc<dyn LocalSyncListener>) -> String {
    let Ok(mut reader) = stream.try_clone() else {
        return "socket error".into();
    };
    let mut writer = stream;
    let _ = writer.set_nodelay(true);
    // Reading happens on its own thread so that a big incoming update never stops uploads.
    let (tx, rx) = mpsc::channel::<Result<Vec<u8>, String>>();
    let Channel {
        tx: mut tx_key,
        rx: mut rx_key,
    } = ch;
    std::thread::Builder::new()
        .name("kahie-lan-read".into())
        .spawn(move || loop {
            let r = wire::recv(&mut reader, &mut rx_key);
            let stop = r.is_err();
            if tx.send(r).is_err() || stop {
                return;
            }
        })
        .ok();
    let send = |w: &mut TcpStream, k: &mut wire::Sealer, m: &[u8]| wire::send(w, k, m);

    let hello = Hello {
        device: shared.device.clone(),
        name: shared.name.clone(),
    };
    let mut m = vec![1u8];
    m.extend_from_slice(&serde_json::to_vec(&hello).unwrap_or_default());
    if let Err(e) = send(&mut writer, &mut tx_key, &m) {
        return e;
    }
    let mut session: Option<Session> = None;
    let mut peer = Peer::default();
    let mut peer_meta: BTreeMap<String, NotebookMeta> = BTreeMap::new();
    let mut assembling: HashMap<String, Assembling> = HashMap::new();
    let mut have_inventory = false;
    let mut last_inventory: Option<Instant> = None;
    let mut last_push = Instant::now();
    let mut push_now = false;
    let mut last_live = Instant::now();
    let mut last_presence = Instant::now();
    let mut presence_sent = 0u64;
    let mut last_rx = Instant::now();

    let result = loop {
        if shared.stop.load(Ordering::Relaxed) {
            break "stopped".to_string();
        }
        // Our inventory: at the start, then now and then so the other side can correct itself.
        if last_inventory.is_none_or(|t| t.elapsed() >= INVENTORY_EVERY) {
            let (docs, nb) = shared.docs.lock().unwrap().inventory();
            let gone = shared.docs.lock().unwrap().gone();
            let inv = Inventory {
                docs: docs.iter().map(|(k, v)| (k.clone(), hex(&v.encode()))).collect(),
                nb,
                gone,
            };
            let mut m = vec![2u8];
            m.extend_from_slice(&serde_json::to_vec(&inv).unwrap_or_default());
            if let Err(e) = send(&mut writer, &mut tx_key, &m) {
                break e;
            }
            last_inventory = Some(Instant::now());
        }
        // Send what the other device lacks: open documents often (live writing), all of them
        // now and then.
        if have_inventory && (push_now || last_push.elapsed() >= PUSH_EVERY) {
            push_now = false;
            last_push = Instant::now();
            last_live = Instant::now();
            let (docs, _) = shared.docs.lock().unwrap().inventory();
            if let Err(e) = push(&shared, docs, &mut peer, &mut writer, &mut tx_key) {
                break e;
            }
        } else if have_inventory && last_live.elapsed() >= LIVE_EVERY {
            last_live = Instant::now();
            let docs = shared.docs.lock().unwrap().live_inventory();
            if let Err(e) = push(&shared, docs, &mut peer, &mut writer, &mut tx_key) {
                break e;
            }
        }
        // Where this device's pen is, at most every PRESENCE_EVERY.
        if session.is_some() && last_presence.elapsed() >= PRESENCE_EVERY {
            let current = shared.presence.lock().unwrap().clone();
            if current.seq != presence_sent {
                presence_sent = current.seq;
                last_presence = Instant::now();
                if let Some(p) = current.at {
                    let sid = shared.docs.lock().unwrap().sid_of(&p.dir);
                    if let Some(nb) = sid {
                        let msg = PresenceMsg {
                            nb,
                            page: p.page,
                            x: p.x,
                            y: p.y,
                            active: p.active,
                        };
                        let mut m = vec![4u8];
                        m.extend_from_slice(&serde_json::to_vec(&msg).unwrap_or_default());
                        if let Err(e) = send(&mut writer, &mut tx_key, &m) {
                            break e;
                        }
                    }
                }
            }
        }
        if last_rx.elapsed() > SILENT_LIMIT {
            break "the other device stopped answering".into();
        }
        let msg = match rx.recv_timeout(Duration::from_millis(20)) {
            Ok(Ok(m)) => {
                last_rx = Instant::now();
                m
            }
            Ok(Err(e)) => break e,
            Err(mpsc::RecvTimeoutError::Timeout) => continue,
            Err(mpsc::RecvTimeoutError::Disconnected) => break "connection closed".into(),
        };
        match msg.first() {
            Some(1) => {
                let Ok(h) = serde_json::from_slice::<Hello>(&msg[1..]) else {
                    break "bad hello".into();
                };
                if h.device == shared.device || !shared.claim(&h.device, &h.name) {
                    break "already connected".into();
                }
                session = Some(Session {
                    peer_device: h.device,
                    peer_name: h.name,
                });
                listener.on_peers(shared.peer_names());
            }
            Some(2) if session.is_some() => {
                let Ok(inv) = serde_json::from_slice::<Inventory>(&msg[1..]) else {
                    break "bad inventory".into();
                };
                for (k, v) in inv.docs {
                    let Some(vv) = unhex(&v).and_then(|b| VersionVector::decode(&b).ok()) else {
                        continue;
                    };
                    // Keep what we sent since (it may still be on its way): add, never forget.
                    peer.vv.entry(k).or_default().merge(&vv);
                }
                peer.gone = inv.gone;
                peer_meta = inv.nb;
                have_inventory = true;
                push_now = true;
            }
            Some(3) if session.is_some() => {
                let Some(p) = decode_part(&msg) else {
                    break "bad update".into();
                };
                if super::docs::parse_key(&p.key).is_none() {
                    continue;
                }
                let entry = assembling.entry(p.key.clone()).or_insert((0, None, vec![]));
                if p.index != entry.0 {
                    // Parts come in order on one connection: anything else is a new update.
                    if p.index != 0 {
                        assembling.remove(&p.key);
                        continue;
                    }
                    *entry = (0, None, vec![]);
                }
                if p.index == 0 {
                    entry.1 = p.vv;
                }
                entry.0 += 1;
                entry.2.extend_from_slice(&p.bytes);
                if entry.2.len() > 1 << 30 {
                    break "update too large".into();
                }
                if entry.0 < p.count {
                    continue;
                }
                let (_, vv, bytes) = assembling.remove(&p.key).unwrap_or_default();
                if let Some(v) = vv.and_then(|b| VersionVector::decode(&b).ok()) {
                    peer.vv.entry(p.key.clone()).or_default().merge(&v);
                }
                let changed = shared.docs.lock().unwrap().import(&p.key, &bytes);
                match changed {
                    Ok(list) => {
                        if list.is_empty() {
                            // Declined here (e.g. a notebook removed for good): say so once.
                            let mut m = vec![5u8];
                            m.extend_from_slice(p.key.as_bytes());
                            if let Err(e) = send(&mut writer, &mut tx_key, &m) {
                                break e;
                            }
                        }
                        for c in list {
                            match c {
                                Changed::Outline { dir } => listener.on_changed(dir, None),
                                Changed::Page { dir, page } => listener.on_changed(dir, Some(page)),
                                Changed::NewNotebook { dir } => {
                                    let sid = p.key.strip_prefix("o/").unwrap_or_default();
                                    let folder = peer_meta.get(sid).map(|m| m.folder.clone()).unwrap_or_default();
                                    listener.on_new_notebook(dir, folder);
                                }
                            }
                        }
                        // What we hold now may be news for the other side too (a merge).
                        push_now = true;
                    }
                    Err(e) => listener.on_error(format!("{}: {e}", p.key)),
                }
            }
            Some(4) if session.is_some() => {
                let Ok(p) = serde_json::from_slice::<PresenceMsg>(&msg[1..]) else {
                    continue;
                };
                let dir = shared.docs.lock().unwrap().dir_of_sid(&p.nb);
                if let (Some(dir), Some(s)) = (dir, session.as_ref()) {
                    if p.x.is_finite()
                        && p.y.is_finite()
                        && super::docs::parse_key(&format!("p/{}/{}", p.nb, p.page)).is_some()
                    {
                        listener.on_presence(
                            dir,
                            p.page,
                            s.peer_device.clone(),
                            s.peer_name.clone(),
                            p.x,
                            p.y,
                            p.active,
                        );
                    }
                }
            }
            Some(5) if session.is_some() => {
                if let Ok(k) = std::str::from_utf8(&msg[1..]) {
                    peer.refused.insert(k.to_string());
                }
            }
            _ => {}
        }
    };
    let _ = writer.shutdown(std::net::Shutdown::Both);
    if let Some(s) = session {
        shared.release(&s.peer_device);
        listener.on_peers(shared.peer_names());
        let _ = s.peer_name;
    }
    result
}
