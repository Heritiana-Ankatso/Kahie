use super::*;
use crate::notebook::NotebookDoc;
use crate::PageDoc;
use std::time::Instant;

#[derive(Default)]
struct Events(Mutex<Vec<String>>);

impl LocalSyncListener for Arc<Events> {
    fn on_changed(&self, dir: String, page_id: Option<String>) {
        self.0.lock().unwrap().push(format!("changed {dir} {page_id:?}"));
    }
    fn on_new_notebook(&self, dir: String, folder: Vec<String>) {
        self.0.lock().unwrap().push(format!("new {dir} {folder:?}"));
    }
    fn on_peers(&self, names: Vec<String>) {
        self.0.lock().unwrap().push(format!("peers {names:?}"));
    }
    fn on_paired(&self, name: String) {
        self.0.lock().unwrap().push(format!("paired {name}"));
    }
    fn on_pairing_ended(&self, wrong: u32) {
        self.0.lock().unwrap().push(format!("ended {wrong}"));
    }
    fn on_error(&self, detail: String) {
        self.0.lock().unwrap().push(format!("error {detail}"));
    }
    fn on_presence(&self, dir: String, page_id: String, _device: String, name: String, x: f64, y: f64, active: bool) {
        self.0
            .lock()
            .unwrap()
            .push(format!("pen {dir} {page_id} {name} {x} {y} {active}"));
    }
}

fn tmp(name: &str) -> PathBuf {
    let d = std::env::temp_dir().join(format!("kahie-lan-{name}-{}", wire::hex(&wire::random::<6>())));
    std::fs::create_dir_all(&d).unwrap();
    d
}

fn node(root: &std::path::Path, secret: &str, id: &str) -> (Arc<LocalSync>, Arc<Events>) {
    let ev = Arc::new(Events::default());
    let n = LocalSync::start(
        root.to_string_lossy().into_owned(),
        secret.to_string(),
        id.to_string(),
        format!("device {id}"),
        0,
        Box::new(ev.clone()),
    )
    .unwrap();
    (n, ev)
}

fn wait_for(what: &str, mut ok: impl FnMut() -> bool) {
    let t = Instant::now();
    while !ok() {
        assert!(t.elapsed() < Duration::from_secs(20), "timed out waiting for {what}");
        std::thread::sleep(Duration::from_millis(50));
    }
}

/// The notebook directories under `root` with their titles.
fn titles(root: &std::path::Path) -> Vec<(String, String)> {
    let mut v: Vec<(String, String)> = std::fs::read_dir(root)
        .unwrap()
        .flatten()
        .filter(|e| e.path().join("notebook.db").exists())
        .map(|e| {
            let name = e.file_name().to_string_lossy().into_owned();
            (name, crate::library::read_title(&e.path()).unwrap_or_default())
        })
        .collect();
    v.sort();
    v
}

fn first_page(dir: &std::path::Path) -> (Arc<NotebookDoc>, Arc<PageDoc>) {
    let nb = NotebookDoc::open(dir.to_string_lossy().into_owned(), String::new()).unwrap();
    let id = nb.page_ids()[0].clone();
    let page = PageDoc::open(nb.page_path(id)).unwrap();
    (nb, page)
}

#[test]
fn notebooks_and_edits_flow_both_ways() {
    let secret = local_sync_new_secret();
    let (ra, rb) = (tmp("a"), tmp("b"));
    {
        let (nb, page) = first_page(&ra.join("nb-0001"));
        nb.set_title("Algèbre".into());
        page.add_text(10.0, 10.0, 200.0, 30.0, "x² + 1".into(), 16.0, 0);
    }
    let (a, _ea) = node(&ra, &secret, "a");
    let (b, eb) = node(&rb, &secret, "b");
    b.connect("127.0.0.1".into(), a.port());
    wait_for("the notebook on B", || titles(&rb).iter().any(|(_, t)| t == "Algèbre"));
    let dir_b = rb.join(&titles(&rb)[0].0);
    wait_for("the page on B", || {
        let nb = NotebookDoc::open(dir_b.to_string_lossy().into_owned(), String::new()).unwrap();
        nb.page_ids()
            .first()
            .is_some_and(|p| PageDoc::open(nb.page_path(p.clone())).unwrap().item_count() == 1)
    });
    assert!(eb.0.lock().unwrap().iter().any(|e| e.starts_with("new nb-0001")));

    // An edit on B while A has the page open reaches A's open copy.
    let (_nb_a, page_a) = first_page(&ra.join("nb-0001"));
    {
        let (_nb, page_b) = first_page(&dir_b);
        page_b.set_template("grid".into());
        page_b.add_text(10.0, 60.0, 200.0, 30.0, "second".into(), 16.0, 0);
    }
    wait_for("B's edit on A", || {
        page_a.item_count() == 2 && page_a.template() == "grid"
    });
    // And an edit on A reaches B.
    page_a.add_text(10.0, 120.0, 200.0, 30.0, "third".into(), 16.0, 0);
    wait_for("A's edit on B", || first_page(&dir_b).1.item_count() == 3);
    // A notebook made on B appears on A.
    {
        let (nb, _) = first_page(&rb.join("nb-0002"));
        nb.set_title("Géométrie".into());
    }
    wait_for("B's new notebook on A", || {
        titles(&ra).iter().any(|(_, t)| t == "Géométrie")
    });
    a.stop();
    b.stop();
}

#[test]
fn a_notebook_removed_for_good_does_not_come_back() {
    let secret = local_sync_new_secret();
    let (ra, rb) = (tmp("gone-a"), tmp("gone-b"));
    {
        let (nb, _) = first_page(&ra.join("nb-0001"));
        nb.set_title("Brouillon".into());
    }
    let (a, _) = node(&ra, &secret, "a");
    let (b, _) = node(&rb, &secret, "b");
    b.connect("127.0.0.1".into(), a.port());
    wait_for("the notebook on B", || titles(&rb).len() == 1);
    b.stop();
    a.stop();
    std::thread::sleep(Duration::from_millis(300));
    std::fs::remove_dir_all(rb.join("nb-0001")).unwrap();
    let (a, _) = node(&ra, &secret, "a2");
    let (b, eb) = node(&rb, &secret, "b2");
    b.connect("127.0.0.1".into(), a.port());
    wait_for("a connection", || {
        eb.0.lock()
            .unwrap()
            .iter()
            .any(|e| e.starts_with("peers [\"device a2\"]"))
    });
    std::thread::sleep(Duration::from_millis(1500));
    assert!(titles(&rb).is_empty(), "the removed notebook came back");
    assert_eq!(titles(&ra).len(), 1, "A keeps its own copy");
    a.stop();
    b.stop();
}

#[test]
fn another_group_cannot_sync() {
    let (ra, rb) = (tmp("other-a"), tmp("other-b"));
    {
        let (nb, _) = first_page(&ra.join("nb-0001"));
        nb.set_title("Privé".into());
    }
    let (a, _) = node(&ra, &local_sync_new_secret(), "a");
    let (b, eb) = node(&rb, &local_sync_new_secret(), "b");
    b.connect("127.0.0.1".into(), a.port());
    wait_for("the refusal", || {
        eb.0.lock().unwrap().iter().any(|e| e.starts_with("error"))
    });
    assert!(titles(&rb).is_empty());
    a.stop();
    b.stop();
}

#[test]
fn pairing_with_the_code_gives_the_group_secret() {
    let secret = local_sync_new_secret();
    let root = tmp("pair");
    let (a, ea) = node(&root, &secret, "a");
    let code = a.start_pairing();
    // A wrong code fails and costs one try; the right one works.
    let wrong = if code == "000000" { "000001" } else { "000000" };
    assert!(local_sync_pair("127.0.0.1".into(), a.port(), wrong.into(), "Phone".into()).is_err());
    let r = local_sync_pair("127.0.0.1".into(), a.port(), code.clone(), "Phone".into()).unwrap();
    assert_eq!(r.secret, secret);
    assert_eq!(r.host_name, "device a");
    wait_for("the pairing event", || {
        ea.0.lock().unwrap().iter().any(|e| e == "paired Phone")
    });
    // A code works once.
    assert!(local_sync_pair("127.0.0.1".into(), a.port(), code, "Other".into()).is_err());
    a.stop();
}

#[test]
fn three_wrong_codes_end_the_pairing() {
    let root = tmp("pair3");
    let (a, ea) = node(&root, &local_sync_new_secret(), "a");
    let code = a.start_pairing();
    let wrong = if code == "000000" { "000001" } else { "000000" };
    for _ in 0..3 {
        assert!(local_sync_pair("127.0.0.1".into(), a.port(), wrong.into(), "Phone".into()).is_err());
    }
    wait_for("the end of pairing", || {
        ea.0.lock().unwrap().iter().any(|e| e == "ended 3")
    });
    assert!(local_sync_pair("127.0.0.1".into(), a.port(), code, "Phone".into()).is_err());
    a.stop();
}

#[test]
fn registry_shares_one_open_copy() {
    let root = tmp("reg");
    let p = root.join("p1.kpage").to_string_lossy().into_owned();
    let a = PageDoc::open(p.clone()).unwrap();
    let b = PageDoc::open(p.clone()).unwrap();
    assert!(Arc::ptr_eq(&a, &b));
    drop((a, b));
    let c = PageDoc::open(p).unwrap();
    assert_eq!(Arc::strong_count(&c), 1);
}

#[test]
fn writing_on_an_open_page_shows_up_live_with_the_pen() {
    let secret = local_sync_new_secret();
    let (ra, rb) = (tmp("live-a"), tmp("live-b"));
    {
        let (nb, _) = first_page(&ra.join("nb-0001"));
        nb.set_title("Ensemble".into());
    }
    let (a, _) = node(&ra, &secret, "a");
    let (b, eb) = node(&rb, &secret, "b");
    b.connect("127.0.0.1".into(), a.port());
    wait_for("the notebook on B", || titles(&rb).len() == 1);
    let dir_b = rb.join(&titles(&rb)[0].0);
    wait_for("the page on B", || {
        let nb = NotebookDoc::open(dir_b.to_string_lossy().into_owned(), String::new()).unwrap();
        !nb.page_ids().is_empty() && std::path::Path::new(&nb.page_path(nb.page_ids()[0].clone())).exists()
    });
    // Both devices have the page open, as when two people write on it.
    let (_na, page_a) = first_page(&ra.join("nb-0001"));
    let (_nb, page_b) = first_page(&dir_b);
    let page_id = _na.page_ids()[0].clone();
    std::thread::sleep(Duration::from_millis(400));
    let t = Instant::now();
    page_a.add_text(10.0, 10.0, 100.0, 20.0, "live".into(), 16.0, 0);
    wait_for("the text on B", || page_b.item_count() == 1);
    assert!(t.elapsed() < Duration::from_millis(1500), "took {:?}", t.elapsed());
    // A's pen position reaches B.
    a.set_presence("nb-0001".into(), page_id.clone(), 120.5, 80.0, true);
    wait_for("A's pen on B", || {
        eb.0.lock()
            .unwrap()
            .iter()
            .any(|e| e.starts_with("pen nb-0001 ") && e.contains("device a 120.5 80 true"))
    });
    a.stop();
    b.stop();
}

fn http_get(port: u16, path: &str) -> (String, String) {
    use std::io::{Read, Write};
    let mut s = std::net::TcpStream::connect(("127.0.0.1", port)).unwrap();
    write!(s, "GET {path} HTTP/1.1\r\nHost: x\r\n\r\n").unwrap();
    let mut out = String::new();
    // A refused request is closed without an answer.
    let _ = s.read_to_string(&mut out);
    let (head, body) = out.split_once("\r\n\r\n").unwrap_or((&out, ""));
    (head.lines().next().unwrap_or_default().to_string(), body.to_string())
}

#[test]
fn a_browser_with_the_link_sees_and_writes_on_a_page() {
    let root = tmp("web");
    let (nb, page) = first_page(&root.join("nb-0001"));
    nb.set_title("Tableau".into());
    page.add_text(10.0, 10.0, 100.0, 20.0, "bonjour".into(), 16.0, 0);
    let (a, ev) = node(&root, &local_sync_new_secret(), "a");
    // Nothing is served before hosting starts, and nothing without the link.
    assert!(http_get(a.port(), "/k/nope/").0.is_empty());
    let edit = a.start_hosting(false);
    assert!(http_get(a.port(), "/k/nope/").0.contains("404"));
    let view = a.start_hosting(true);
    let (status, body) = http_get(a.port(), &format!("/k/{edit}/"));
    assert!(status.contains("200") && body.contains("app.js"));
    let (_, list) = http_get(a.port(), &format!("/k/{edit}/api/notebooks"));
    let list: serde_json::Value = serde_json::from_str(&list).unwrap();
    assert_eq!(list["notebooks"][0]["title"], "Tableau");
    assert_eq!(list["canWrite"], true);
    let sid = list["notebooks"][0]["id"].as_str().unwrap().to_string();
    let pid = list["notebooks"][0]["pages"][0].as_str().unwrap().to_string();

    let ws_url = |t: &str| format!("ws://127.0.0.1:{}/k/{t}/ws", a.port());
    let open = serde_json::json!({ "t": "open", "nb": sid, "page": pid }).to_string();
    let read_items = |ws: &mut tungstenite::WebSocket<tungstenite::stream::MaybeTlsStream<std::net::TcpStream>>| loop {
        if let tungstenite::Message::Text(t) = ws.read().unwrap() {
            let v: serde_json::Value = serde_json::from_str(&t).unwrap();
            if v["t"] == "items" {
                return v;
            }
        }
    };
    let (mut ws, _) = tungstenite::connect(ws_url(&edit)).unwrap();
    ws.send(tungstenite::Message::Text(open.clone().into())).unwrap();
    let first = read_items(&mut ws);
    assert_eq!(first["order"].as_array().unwrap().len(), 1);
    assert_eq!(first["upsert"][0]["content"]["text"], "bonjour");
    // A stroke from the browser lands in the tablet's open page, and comes back.
    let stroke = serde_json::json!({ "t": "stroke", "tool": "pen", "color": 0x2f6fde, "width": 2.2, "points": [10.0, 50.0, 0.5, 60.0, 55.0, 0.6] });
    ws.send(tungstenite::Message::Text(stroke.to_string().into())).unwrap();
    let after = read_items(&mut ws);
    assert_eq!(after["order"].as_array().unwrap().len(), 2);
    assert_eq!(page.item_count(), 2);
    wait_for("the change event", || {
        ev.0.lock().unwrap().iter().any(|e| e.starts_with("changed nb-0001"))
    });
    // The tablet's own writing shows up in the browser.
    page.add_text(10.0, 90.0, 100.0, 20.0, "salut".into(), 16.0, 0);
    let more = read_items(&mut ws);
    assert_eq!(more["order"].as_array().unwrap().len(), 3);
    // The pen of the browser reaches the tablet.
    ws.send(tungstenite::Message::Text(
        serde_json::json!({ "t": "pen", "x": 5.0, "y": 6.0, "active": true })
            .to_string()
            .into(),
    ))
    .unwrap();
    wait_for("the browser's pen", || {
        ev.0.lock()
            .unwrap()
            .iter()
            .any(|e| e.starts_with("pen nb-0001") && e.contains("Browser 5 6 true"))
    });

    // A read-only link sees the page but cannot write.
    let (mut ro, _) = tungstenite::connect(ws_url(&view)).unwrap();
    ro.send(tungstenite::Message::Text(open.into())).unwrap();
    assert_eq!(read_items(&mut ro)["order"].as_array().unwrap().len(), 3);
    ro.send(tungstenite::Message::Text(stroke.to_string().into())).unwrap();
    std::thread::sleep(Duration::from_millis(500));
    assert_eq!(page.item_count(), 3);
    // After hosting stops, the links stop working.
    a.stop_hosting();
    assert!(
        http_get(a.port(), &format!("/k/{edit}/")).0.is_empty()
            || http_get(a.port(), &format!("/k/{edit}/")).0.contains("404")
    );
    a.stop();
}
