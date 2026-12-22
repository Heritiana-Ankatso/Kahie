//! The documents one device offers to its paired devices: every notebook under the notebooks
//! folder (its outline and its pages), named in a way that is the same on every device.
//!
//! Directory names (`nb-0001`) differ between devices, so each notebook gets a sync id the
//! first time it syncs, kept in `<notebook>/sync-id` (a notebook shared through the relay keeps
//! its relay group as id, so the same notebook is not doubled). Document keys:
//! `o/<sync id>` for the outline, `p/<sync id>/<page id>` for a page (`assets` is the
//! notebook's PDF store).
//!
//! `.localsync.json` in the notebooks folder remembers which sync id lives in which directory.
//! A notebook removed for good on this device is remembered as gone, so a paired device does
//! not bring it back (the other devices keep their copy).

use super::registry;
use super::wire::{hex, random};
use crate::notebook::NotebookDoc;
use crate::PageDoc;
use loro::VersionVector;
use nb_model::crdt::CrdtPage;
use nb_model::library::CrdtLibrary;
use nb_model::notebook::CrdtNotebook;
use nb_store::Store;
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::path::{Path, PathBuf};
use std::time::SystemTime;

const STATE_FILE: &str = ".localsync.json";
const ID_FILE: &str = "sync-id";

#[derive(Serialize, Deserialize, Default, Clone)]
struct Persisted {
    /// sync id → directory name.
    known: BTreeMap<String, String>,
    /// Sync ids of notebooks removed for good here.
    gone: BTreeSet<String>,
}

/// What changed after an import, for the app to refresh.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) enum Changed {
    Outline { dir: String },
    Page { dir: String, page: String },
    NewNotebook { dir: String },
}

/// A notebook as offered to a peer.
#[derive(Serialize, Deserialize, Clone, Debug, Default, PartialEq)]
pub(crate) struct NotebookMeta {
    /// Folders from the top of the library down to the notebook (titles).
    #[serde(default)]
    pub(crate) folder: Vec<String>,
}

/// File size and modification times: when equal, the cached version is still right.
#[derive(Clone, PartialEq, Eq, Default)]
struct Stamp(Vec<(u64, Option<SystemTime>)>);

fn stamp(base: &Path) -> Stamp {
    let mut v = vec![];
    for suffix in ["", "-wal"] {
        let p = PathBuf::from(format!("{}{suffix}", base.display()));
        match std::fs::metadata(&p) {
            Ok(m) => v.push((m.len(), m.modified().ok())),
            Err(_) => v.push((0, None)),
        }
    }
    Stamp(v)
}

#[derive(Clone)]
struct CachedNotebook {
    stamp: Stamp,
    vv: VersionVector,
    pages: Vec<String>,
}

pub(crate) struct Docs {
    root: PathBuf,
    state: Persisted,
    pages: HashMap<PathBuf, (Stamp, VersionVector)>,
    notebooks: HashMap<PathBuf, CachedNotebook>,
}

fn load_chunks(path: &Path) -> Option<Vec<Vec<u8>>> {
    if !path.exists() {
        return None;
    }
    let store = Store::open(path).ok()?;
    let loaded = store.load().ok()?;
    let mut chunks: Vec<Vec<u8>> = loaded.snapshot.into_iter().collect();
    chunks.extend(loaded.updates);
    Some(chunks)
}

fn plain_name(d: &str) -> bool {
    !d.is_empty() && d != "." && d != ".." && !d.contains(['/', '\\'])
}

fn valid_id(s: &str) -> bool {
    !s.is_empty() && s.len() <= 80 && s.chars().all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_')
}

impl Docs {
    pub(crate) fn new(root: impl Into<PathBuf>) -> Self {
        let root = root.into();
        let state = std::fs::read(root.join(STATE_FILE))
            .ok()
            .and_then(|b| serde_json::from_slice(&b).ok())
            .unwrap_or_default();
        Self {
            root,
            state,
            pages: HashMap::new(),
            notebooks: HashMap::new(),
        }
    }

    fn save_state(&self) {
        if let Ok(b) = serde_json::to_vec_pretty(&self.state) {
            let tmp = self.root.join(format!("{STATE_FILE}.tmp"));
            if std::fs::write(&tmp, b).is_ok() {
                let _ = std::fs::rename(tmp, self.root.join(STATE_FILE));
            }
        }
    }

    /// Notebook directories (sync id → directory name), giving new ones an id and noting the
    /// ones removed since the last look.
    pub(crate) fn notebooks(&mut self) -> BTreeMap<String, String> {
        let mut found = BTreeMap::new();
        if let Ok(rd) = std::fs::read_dir(&self.root) {
            for e in rd.flatten() {
                if !e.file_type().is_ok_and(|t| t.is_dir()) {
                    continue;
                }
                let Some(name) = e.file_name().to_str().map(str::to_string) else {
                    continue;
                };
                if !e.path().join("notebook.db").exists() {
                    continue;
                }
                let id = match std::fs::read_to_string(e.path().join(ID_FILE)) {
                    Ok(s) if valid_id(s.trim()) => s.trim().to_string(),
                    _ => {
                        let id = format!("k{}", hex(&random::<12>()));
                        if std::fs::write(e.path().join(ID_FILE), &id).is_err() {
                            continue;
                        }
                        id
                    }
                };
                found.insert(id, name);
            }
        }
        let mut dirty = false;
        for (id, dir) in self.state.known.clone() {
            if !found.contains_key(&id) {
                self.state.known.remove(&id);
                self.state.gone.insert(id.clone());
                dirty = true;
                let _ = dir;
            }
        }
        for (id, dir) in &found {
            if self.state.known.get(id) != Some(dir) {
                self.state.known.insert(id.clone(), dir.clone());
                dirty = true;
            }
            if self.state.gone.remove(id) {
                dirty = true;
            }
        }
        if dirty {
            self.save_state();
        }
        found
    }

    fn dir_of(&self, sid: &str) -> Option<PathBuf> {
        self.state.known.get(sid).map(|d| self.root.join(d))
    }

    /// Outline version and page ids of a notebook (from the open copy, or the file).
    fn notebook_info(&mut self, dir: &Path) -> Option<(VersionVector, Vec<String>)> {
        let dir_s = dir.to_string_lossy().into_owned();
        if let Some(live) = registry::notebook(&dir_s) {
            let st = live.state.lock().unwrap();
            return Some((st.nb.version(), page_list(&st.nb)));
        }
        let db = dir.join("notebook.db");
        let s = stamp(&db);
        if let Some(c) = self.notebooks.get(dir) {
            if c.stamp == s {
                return Some((c.vv.clone(), c.pages.clone()));
            }
        }
        let chunks = load_chunks(&db)?;
        let refs: Vec<&[u8]> = chunks.iter().map(Vec::as_slice).collect();
        let nb = if refs.is_empty() {
            CrdtNotebook::empty(1)
        } else {
            CrdtNotebook::load(&refs, 1).ok()?
        };
        let info = (nb.version(), page_list(&nb));
        self.notebooks.insert(
            dir.to_path_buf(),
            CachedNotebook {
                stamp: stamp(&db),
                vv: info.0.clone(),
                pages: info.1.clone(),
            },
        );
        Some(info)
    }

    fn page_version(&mut self, path: &Path) -> Option<VersionVector> {
        let path_s = path.to_string_lossy().into_owned();
        if let Some(live) = registry::page(&path_s) {
            return Some(live.state.lock().unwrap().doc.version());
        }
        let s = stamp(path);
        if let Some((st, vv)) = self.pages.get(path) {
            if *st == s {
                return Some(vv.clone());
            }
        }
        let chunks = load_chunks(path)?;
        let refs: Vec<&[u8]> = chunks.iter().map(Vec::as_slice).collect();
        let vv = if refs.is_empty() {
            VersionVector::default()
        } else {
            CrdtPage::load(&refs, 1).ok()?.version()
        };
        self.pages.insert(path.to_path_buf(), (stamp(path), vv.clone()));
        Some(vv)
    }

    /// Every document offered, with its version. Outlines come before their pages.
    pub(crate) fn inventory(&mut self) -> (BTreeMap<String, VersionVector>, BTreeMap<String, NotebookMeta>) {
        let mut docs = BTreeMap::new();
        let mut metas = BTreeMap::new();
        let folders = self.folders();
        for (sid, name) in self.notebooks() {
            let dir = self.root.join(&name);
            let Some((vv, pages)) = self.notebook_info(&dir) else {
                continue;
            };
            docs.insert(format!("o/{sid}"), vv);
            for p in pages.iter().map(String::as_str).chain(std::iter::once("assets")) {
                let path = dir.join(format!("{p}.kpage"));
                if !path.exists() {
                    continue;
                }
                if let Some(vv) = self.page_version(&path) {
                    docs.insert(format!("p/{sid}/{p}"), vv);
                }
            }
            metas.insert(
                sid,
                NotebookMeta {
                    folder: folders.get(&name).cloned().unwrap_or_default(),
                },
            );
        }
        (docs, metas)
    }

    /// Folder path of each notebook directory in the library (read only).
    fn folders(&self) -> HashMap<String, Vec<String>> {
        let mut out = HashMap::new();
        let Some(chunks) = load_chunks(&self.root.join("library.db")) else {
            return out;
        };
        let refs: Vec<&[u8]> = chunks.iter().map(Vec::as_slice).collect();
        if refs.is_empty() {
            return out;
        }
        let Ok(lib) = CrdtLibrary::load(&refs, 1) else {
            return out;
        };
        for n in lib.all() {
            if let Some(d) = &n.dir {
                let path: Vec<String> = lib.ancestors(n.id).into_iter().map(|a| a.title).collect();
                out.insert(d.clone(), path);
            }
        }
        out
    }

    /// Changes of document `key` that the holder of `since` lacks (`None` if none or unknown).
    pub(crate) fn updates_for(&mut self, key: &str, since: &VersionVector) -> Option<Vec<u8>> {
        match parse_key(key)? {
            Key::Outline(sid) => {
                let dir = self.dir_of(&sid)?;
                let nb = NotebookDoc::open(dir.to_string_lossy().into_owned(), String::new()).ok()?;
                let st = nb.state.lock().unwrap();
                (!since.includes_vv(&st.nb.version())).then(|| st.nb.updates_since(since))
            }
            Key::Page(sid, page) => {
                let path = self.dir_of(&sid)?.join(format!("{page}.kpage"));
                if !path.exists() {
                    return None;
                }
                let vv = self.page_version(&path)?;
                if since.includes_vv(&vv) {
                    return None;
                }
                // Read without going through `PageDoc::open` when the page is not open, so an
                // upload never adds a version to the page's history.
                let path_s = path.to_string_lossy().into_owned();
                if let Some(live) = registry::page(&path_s) {
                    return Some(live.state.lock().unwrap().doc.updates_since(since));
                }
                let chunks = load_chunks(&path)?;
                let refs: Vec<&[u8]> = chunks.iter().map(Vec::as_slice).collect();
                Some(CrdtPage::load(&refs, 1).ok()?.updates_since(since))
            }
        }
    }

    /// Merge changes received for `key`; creates the notebook when it is new here.
    pub(crate) fn import(&mut self, key: &str, bytes: &[u8]) -> Result<Vec<Changed>, String> {
        let mut changed = vec![];
        match parse_key(key).ok_or("bad document key")? {
            Key::Outline(sid) => {
                if self.state.gone.contains(&sid) {
                    return Ok(changed);
                }
                let (dir, new) = match self.dir_of(&sid) {
                    Some(d) if d.join("notebook.db").exists() => (d, false),
                    _ => (self.new_notebook_dir(&sid)?, true),
                };
                let dir_s = dir.to_string_lossy().into_owned();
                let nb = NotebookDoc::join(dir_s.clone()).map_err(|e| e.to_string())?;
                {
                    let mut st = nb.state.lock().unwrap();
                    st.nb.import(bytes).map_err(|e| e.to_string())?;
                    st.persist();
                }
                let name = dir.file_name().and_then(|n| n.to_str()).unwrap_or_default().to_string();
                changed.push(if new {
                    Changed::NewNotebook { dir: name }
                } else {
                    Changed::Outline { dir: name }
                });
            }
            Key::Page(sid, page) => {
                let Some(dir) = self.dir_of(&sid) else {
                    return Ok(changed);
                };
                // Only pages the outline knows (in it or in its trash): a page removed for good
                // here is not brought back.
                let known =
                    page == "assets" || self.notebook_info(&dir).is_some_and(|(_, pages)| pages.contains(&page));
                if !known {
                    return Ok(changed);
                }
                let path = dir.join(format!("{page}.kpage"));
                let doc = PageDoc::open(path.to_string_lossy().into_owned()).map_err(|e| e.to_string())?;
                {
                    let mut st = doc.state.lock().unwrap();
                    st.doc.import(bytes).map_err(|e| e.to_string())?;
                    st.persist();
                }
                let name = dir.file_name().and_then(|n| n.to_str()).unwrap_or_default().to_string();
                changed.push(Changed::Page { dir: name, page });
            }
        }
        Ok(changed)
    }

    fn new_notebook_dir(&mut self, sid: &str) -> Result<PathBuf, String> {
        let next = std::fs::read_dir(&self.root)
            .map_err(|e| e.to_string())?
            .flatten()
            .filter_map(|e| e.file_name().to_str()?.strip_prefix("nb-")?.parse::<u32>().ok())
            .max()
            .unwrap_or(0)
            + 1;
        let name = format!("nb-{next:04}");
        let dir = self.root.join(&name);
        std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        std::fs::write(dir.join(ID_FILE), sid).map_err(|e| e.to_string())?;
        self.state.known.insert(sid.to_string(), name);
        self.save_state();
        Ok(dir)
    }

    /// Versions of the documents open right now (cheap: no file is read), for fast pushes.
    pub(crate) fn live_inventory(&self) -> BTreeMap<String, VersionVector> {
        let mut out = BTreeMap::new();
        let by_dir: HashMap<PathBuf, &String> = self
            .state
            .known
            .iter()
            .map(|(sid, d)| (self.root.join(d), sid))
            .collect();
        for (dir, nb) in registry::live_notebooks() {
            if let Some(sid) = by_dir.get(Path::new(&dir)) {
                out.insert(format!("o/{sid}"), nb.state.lock().unwrap().nb.version());
            }
        }
        for (path, page) in registry::live_pages() {
            let p = Path::new(&path);
            let (Some(parent), Some(stem)) = (p.parent(), p.file_stem().and_then(|s| s.to_str())) else {
                continue;
            };
            if let Some(sid) = by_dir.get(parent) {
                out.insert(format!("p/{sid}/{stem}"), page.state.lock().unwrap().doc.version());
            }
        }
        out
    }

    /// Notebooks for a browser: sync id, title and page ids in reading order.
    pub(crate) fn web_notebooks(&mut self) -> Vec<(String, String, Vec<String>)> {
        let mut out = vec![];
        for (sid, name) in self.notebooks() {
            let dir = self.root.join(&name);
            let title = crate::library::read_title(&dir).unwrap_or_default();
            let pages = match registry::notebook(&dir.to_string_lossy()) {
                Some(live) => live.state.lock().unwrap().nb.page_ids(),
                None => load_chunks(&dir.join("notebook.db"))
                    .and_then(|c| {
                        let refs: Vec<&[u8]> = c.iter().map(Vec::as_slice).collect();
                        CrdtNotebook::load(&refs, 1).ok().map(|nb| nb.page_ids())
                    })
                    .unwrap_or_default(),
            };
            out.push((sid, title, pages));
        }
        out.sort_by_key(|a| a.1.to_lowercase());
        out
    }

    /// File of page `page` of notebook `sid`.
    pub(crate) fn page_path(&self, sid: &str, page: &str) -> Option<PathBuf> {
        Some(self.dir_of(sid)?.join(format!("{page}.kpage")))
    }

    /// Sync id of a notebook directory (by its name).
    pub(crate) fn sid_of(&self, dir: &str) -> Option<String> {
        self.state
            .known
            .iter()
            .find(|(_, d)| d.as_str() == dir)
            .map(|(s, _)| s.clone())
    }

    /// Directory name of a notebook (by its sync id).
    pub(crate) fn dir_of_sid(&self, sid: &str) -> Option<String> {
        self.state.known.get(sid).cloned()
    }

    /// Sync ids of notebooks removed for good on this device.
    pub(crate) fn gone(&self) -> Vec<String> {
        self.state.gone.iter().cloned().collect()
    }
}

fn page_list(nb: &CrdtNotebook) -> Vec<String> {
    let mut v: Vec<String> = nb.page_ids();
    for n in nb.trash() {
        v.extend(nb.page_ids_under(n.id));
    }
    v.sort();
    v.dedup();
    v
}

pub(crate) enum Key {
    Outline(String),
    Page(String, String),
}

pub(crate) fn parse_key(key: &str) -> Option<Key> {
    let mut parts = key.split('/');
    let k = match (parts.next()?, parts.next(), parts.next(), parts.next()) {
        ("o", Some(sid), None, None) if valid_id(sid) => Key::Outline(sid.to_string()),
        ("p", Some(sid), Some(page), None) if valid_id(sid) && valid_id(page) && plain_name(page) => {
            Key::Page(sid.to_string(), page.to_string())
        }
        _ => return None,
    };
    Some(k)
}

/// Give a notebook directory its sync id if it has none yet (a notebook shared through the
/// relay uses its relay group, so the same notebook is never doubled).
pub(crate) fn set_id_if_missing(dir: &Path, id: &str) -> bool {
    if !valid_id(id) || dir.join(ID_FILE).exists() {
        return false;
    }
    std::fs::write(dir.join(ID_FILE), id).is_ok()
}
