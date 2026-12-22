//! Local Wi-Fi sync (step 1): paired devices on the same network sync every notebook directly,
//! with no server and no account. See `docs/local-sync.md`.
//!
//! - [`wire`]: the encrypted channel (group secret + ephemeral X25519, ChaCha20-Poly1305).
//! - [`pair`]: adding a device with a 6-digit code (SPAKE2).
//! - [`docs`]: which documents a device offers and how changes are merged in.
//! - [`session`]: one connection: inventories of versions, then the missing changes.
//! - [`registry`]: one open copy per page or notebook, shared with the app.
//!
//! The app finds the other devices (Android's network service discovery, `_kahie._tcp`, with
//! the group id and device id in the record) and calls [`LocalSync::connect`]; only the device
//! with the smaller id connects, so two devices make one connection. Every device also listens,
//! on the port it advertises.

mod docs;
mod pair;
pub(crate) mod registry;
mod session;
mod web;
mod wire;

use crate::CoreError;
use std::collections::{BTreeMap, HashSet};
use std::io::Read;
use std::net::{SocketAddr, TcpListener, TcpStream, ToSocketAddrs};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

/// Implemented by the app; called from sync threads (post to the UI thread).
#[uniffi::export(callback_interface)]
pub trait LocalSyncListener: Send + Sync {
    /// Changes from another device were merged into a notebook (`dir`: its directory name):
    /// its outline when `page_id` is `None`, else that page. Open copies already hold them:
    /// redraw.
    fn on_changed(&self, dir: String, page_id: Option<String>);
    /// A notebook arrived from another device into the new directory `dir`. `folder`: the
    /// folders it is in on that device (titles, top first), to place it the same way.
    fn on_new_notebook(&self, dir: String, folder: Vec<String>);
    /// Names of the devices connected now.
    fn on_peers(&self, names: Vec<String>);
    /// A new device was paired with this one, using the code shown here.
    fn on_paired(&self, name: String);
    /// The code shown here can no longer be used (expired, or too many wrong tries).
    fn on_pairing_ended(&self, wrong_tries: u32);
    fn on_error(&self, detail: String);
    /// Where another device's pen is on page `page_id` of notebook `dir` (page units), while
    /// someone writes there; `active` false: the pen left the page or was lifted for a while.
    #[allow(clippy::too_many_arguments)]
    fn on_presence(&self, dir: String, page_id: String, device: String, name: String, x: f64, y: f64, active: bool);
}

/// This device's pen, for the other devices.
#[derive(Clone, Default)]
pub(crate) struct PenAt {
    pub(crate) dir: String,
    pub(crate) page: String,
    pub(crate) x: f64,
    pub(crate) y: f64,
    pub(crate) active: bool,
}

#[derive(Clone, Default)]
pub(crate) struct Presence {
    pub(crate) seq: u64,
    pub(crate) at: Option<PenAt>,
}

pub(crate) struct Shared {
    pub(crate) device: String,
    pub(crate) name: String,
    secret: [u8; 32],
    pub(crate) stop: AtomicBool,
    pub(crate) docs: Mutex<docs::Docs>,
    /// Connected devices: id → name.
    peers: Mutex<BTreeMap<String, String>>,
    /// Addresses being connected to right now.
    dialing: Mutex<HashSet<String>>,
    pairing: Mutex<Option<pair::Pairing>>,
    pub(crate) presence: Mutex<Presence>,
    /// Browser links in use: token → what they may do (step 3).
    pub(crate) hosting: Mutex<std::collections::HashMap<String, web::Role>>,
    /// Pens of the browsers: client id → (pen, sequence number).
    pub(crate) web_pens: Mutex<std::collections::HashMap<String, (web::WebPen, u64)>>,
}

impl Shared {
    /// Mark device `id` connected; false if it already is (keep the first connection).
    pub(crate) fn claim(&self, id: &str, name: &str) -> bool {
        let mut p = self.peers.lock().unwrap();
        if p.contains_key(id) {
            return false;
        }
        p.insert(id.to_string(), name.to_string());
        true
    }

    pub(crate) fn release(&self, id: &str) {
        self.peers.lock().unwrap().remove(id);
    }

    pub(crate) fn peer_names(&self) -> Vec<String> {
        self.peers.lock().unwrap().values().cloned().collect()
    }
}

/// The result of joining a group with a code shown on another device.
#[derive(uniffi::Record, Clone, Debug, PartialEq, Eq)]
pub struct PairResult {
    /// The group secret to keep (protected) and pass to [`LocalSync::start`].
    pub secret: String,
    /// Name of the device that showed the code.
    pub host_name: String,
}

/// A new group secret, for the first device (64 hex digits). Keep it protected: any device that
/// has it can read and change every notebook.
#[uniffi::export]
pub fn local_sync_new_secret() -> String {
    wire::hex(&wire::random::<32>())
}

/// Group id to advertise (hex), or `None` if `secret` is malformed.
#[uniffi::export]
pub fn local_sync_group_id(secret: String) -> Option<String> {
    parse_secret(&secret).map(|s| wire::hex(&wire::group_id(&s)))
}

/// Give a notebook its sync id when it has none (use the relay group of a notebook already
/// shared through the relay, so that both copies are recognised as the same notebook).
#[uniffi::export]
pub fn local_sync_set_notebook_id(dir: String, id: String) -> bool {
    docs::set_id_if_missing(std::path::Path::new(&dir), &id)
}

/// Join the group of the device at `host:port` that shows `code`. Blocking.
#[uniffi::export]
pub fn local_sync_pair(host: String, port: u16, code: String, device_name: String) -> Result<PairResult, CoreError> {
    let err = |detail: String| CoreError::Io { detail };
    let code = pair::clean_code(&code);
    if code.len() != 6 {
        return Err(err("the code has 6 digits".into()));
    }
    let addr = resolve(&host, port).ok_or_else(|| err(format!("cannot find {host}")))?;
    let mut s = TcpStream::connect_timeout(&addr, Duration::from_secs(5)).map_err(|e| err(e.to_string()))?;
    let _ = s.set_read_timeout(Some(Duration::from_secs(15)));
    let (secret, host_name) = pair::join(&mut s, &code, &device_name).map_err(err)?;
    Ok(PairResult {
        secret: wire::hex(&secret),
        host_name,
    })
}

fn parse_secret(s: &str) -> Option<[u8; 32]> {
    wire::unhex(s.trim())?.try_into().ok()
}

fn resolve(host: &str, port: u16) -> Option<SocketAddr> {
    (host, port).to_socket_addrs().ok()?.next()
}

#[derive(uniffi::Object)]
pub struct LocalSync {
    shared: Arc<Shared>,
    listener: Arc<dyn LocalSyncListener>,
    port: u16,
}

#[uniffi::export]
impl LocalSync {
    /// Start listening for paired devices on `port` (0: any free port; see [`Self::port`]).
    /// `notebooks_root`: the folder holding the notebook directories and `library.db`.
    #[uniffi::constructor]
    pub fn start(
        notebooks_root: String,
        secret: String,
        device_id: String,
        device_name: String,
        port: u16,
        listener: Box<dyn LocalSyncListener>,
    ) -> Result<Arc<Self>, CoreError> {
        let secret = parse_secret(&secret).ok_or_else(|| CoreError::Format {
            detail: "bad sync secret".into(),
        })?;
        let socket = TcpListener::bind(("0.0.0.0", port)).map_err(|e| CoreError::Io { detail: e.to_string() })?;
        let port = socket.local_addr().map(|a| a.port()).unwrap_or(port);
        socket
            .set_nonblocking(true)
            .map_err(|e| CoreError::Io { detail: e.to_string() })?;
        let shared = Arc::new(Shared {
            device: device_id,
            name: device_name,
            secret,
            stop: AtomicBool::new(false),
            docs: Mutex::new(docs::Docs::new(PathBuf::from(notebooks_root))),
            peers: Mutex::default(),
            dialing: Mutex::default(),
            pairing: Mutex::new(None),
            presence: Mutex::default(),
            hosting: Mutex::default(),
            web_pens: Mutex::default(),
        });
        let listener: Arc<dyn LocalSyncListener> = Arc::from(listener);
        let (sh, li) = (shared.clone(), listener.clone());
        std::thread::Builder::new()
            .name("kahie-lan-listen".into())
            .spawn(move || accept_loop(socket, sh, li))
            .map_err(|e| CoreError::Io { detail: e.to_string() })?;
        Ok(Arc::new(Self { shared, listener, port }))
    }

    /// The port this device listens on (to advertise).
    pub fn port(&self) -> u16 {
        self.port
    }

    /// The group id to advertise (hex).
    pub fn group_id(&self) -> String {
        wire::hex(&wire::group_id(&self.shared.secret))
    }

    /// Whether device `device_id` is connected now.
    pub fn is_connected(&self, device_id: String) -> bool {
        self.shared.peers.lock().unwrap().contains_key(&device_id)
    }

    /// Connect to a device found on the network (returns at once; the connection lives until
    /// either side stops or the network goes).
    pub fn connect(&self, host: String, port: u16) {
        let key = format!("{host}:{port}");
        if !self.shared.dialing.lock().unwrap().insert(key.clone()) {
            return;
        }
        let (sh, li) = (self.shared.clone(), self.listener.clone());
        let spawned = std::thread::Builder::new()
            .name("kahie-lan-dial".into())
            .spawn(move || {
                let r = dial(&host, port, &sh, &li);
                sh.dialing.lock().unwrap().remove(&key);
                if let Err(e) = r {
                    if !sh.stop.load(Ordering::Relaxed) {
                        li.on_error(e);
                    }
                }
            });
        if spawned.is_err() {
            self.shared.dialing.lock().unwrap().clear();
        }
    }

    /// Show a code that lets one more device join this group ([`local_sync_pair`] on it).
    pub fn start_pairing(&self) -> String {
        let p = pair::Pairing::new();
        let code = p.code.clone();
        *self.shared.pairing.lock().unwrap() = Some(p);
        code
    }

    pub fn stop_pairing(&self) {
        *self.shared.pairing.lock().unwrap() = None;
    }

    /// Where this device's pen is (page units) on page `page_id` of notebook directory `dir`;
    /// `active` false when it is lifted or leaves the page. Sent to connected devices, at most
    /// 20 times a second.
    pub fn set_presence(&self, dir: String, page_id: String, x: f64, y: f64, active: bool) {
        let mut p = self.shared.presence.lock().unwrap();
        p.seq += 1;
        p.at = Some(PenAt {
            dir,
            page: page_id,
            x,
            y,
            active,
        });
    }

    /// Let browsers on this network open the notebooks (step 3): returns the token of a link
    /// `http://<address>:<port>/k/<token>/`. With `read_only`, the browser only looks.
    pub fn start_hosting(&self, read_only: bool) -> String {
        let token = web::new_token();
        let role = if read_only { web::Role::View } else { web::Role::Edit };
        let mut h = self.shared.hosting.lock().unwrap();
        // One link of each kind at a time: a new one replaces the old.
        h.retain(|_, r| *r != role);
        h.insert(token.clone(), role);
        token
    }

    /// Close every browser link (open pages in browsers stop updating).
    pub fn stop_hosting(&self) {
        self.shared.hosting.lock().unwrap().clear();
    }

    /// Stop listening and close every connection.
    pub fn stop(&self) {
        self.shared.stop.store(true, Ordering::Relaxed);
    }
}

impl Drop for LocalSync {
    fn drop(&mut self) {
        self.shared.stop.store(true, Ordering::Relaxed);
    }
}

fn dial(host: &str, port: u16, sh: &Arc<Shared>, li: &Arc<dyn LocalSyncListener>) -> Result<(), String> {
    let addr = resolve(host, port).ok_or_else(|| format!("cannot find {host}"))?;
    let mut s = TcpStream::connect_timeout(&addr, Duration::from_secs(5)).map_err(|e| e.to_string())?;
    let _ = s.set_read_timeout(Some(Duration::from_secs(10)));
    let ch = wire::connect(&mut s, &sh.secret)?;
    let _ = s.set_read_timeout(None);
    session::run(s, ch, sh.clone(), li.clone());
    Ok(())
}

fn accept_loop(socket: TcpListener, sh: Arc<Shared>, li: Arc<dyn LocalSyncListener>) {
    while !sh.stop.load(Ordering::Relaxed) {
        match socket.accept() {
            Ok((s, _)) => {
                let (sh, li) = (sh.clone(), li.clone());
                let _ = std::thread::Builder::new()
                    .name("kahie-lan-conn".into())
                    .spawn(move || incoming(s, sh, li));
            }
            Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => std::thread::sleep(Duration::from_millis(100)),
            Err(_) => std::thread::sleep(Duration::from_millis(500)),
        }
        // A code is valid for a few minutes only.
        let mut p = sh.pairing.lock().unwrap();
        if p.as_ref().is_some_and(|p| !p.valid()) {
            let wrong = p.as_ref().map(|p| pair::TRIES - p.tries_left).unwrap_or(0);
            *p = None;
            drop(p);
            li.on_pairing_ended(wrong);
        }
    }
}

fn incoming(mut s: TcpStream, sh: Arc<Shared>, li: Arc<dyn LocalSyncListener>) {
    let _ = s.set_nonblocking(false);
    let _ = s.set_read_timeout(Some(Duration::from_secs(10)));
    let mut magic = [0u8; 4];
    if s.read_exact(&mut magic).is_err() {
        return;
    }
    if &magic == wire::MAGIC_SYNC {
        if let Ok(Some(ch)) = wire::accept(&mut s, &sh.secret) {
            let _ = s.set_read_timeout(None);
            session::run(s, ch, sh, li);
        }
    } else if &magic == b"GET " {
        if !sh.hosting.lock().unwrap().is_empty() {
            let _ = s.set_read_timeout(Some(Duration::from_secs(10)));
            web::serve(s, magic, sh, li);
        }
    } else if &magic == wire::MAGIC_PAIR {
        let code = match sh.pairing.lock().unwrap().as_ref() {
            Some(p) if p.valid() => p.code.clone(),
            _ => return,
        };
        match pair::host(&mut s, &code, &sh.secret, &sh.name) {
            Ok(pair::HostResult::Paired(name)) => {
                *sh.pairing.lock().unwrap() = None;
                li.on_paired(name);
            }
            Ok(pair::HostResult::WrongCode) => {
                let mut g = sh.pairing.lock().unwrap();
                if let Some(p) = g.as_mut() {
                    p.tries_left = p.tries_left.saturating_sub(1);
                }
            }
            _ => {}
        }
    }
}

#[cfg(test)]
mod tests;
