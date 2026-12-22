//! Open pages and notebooks, one object per file.
//!
//! The app and local sync must share the copy of a document that is open: each copy compacts
//! the file into a snapshot of what *it* holds (`nb_store::Store::compact`), so two copies of
//! one page would drop each other's changes from the file. `PageDoc::open` and
//! `NotebookDoc::open` therefore return the object that is already open for that path, if any.

use crate::notebook::NotebookDoc;
use crate::PageDoc;
use std::collections::HashMap;
use std::path::Path;
use std::sync::{Arc, Mutex, Weak};

static PAGES: Mutex<Option<HashMap<String, Weak<PageDoc>>>> = Mutex::new(None);
/// Held while a page is opened, so two threads opening one page get one copy.
pub(crate) static OPENING_PAGE: Mutex<()> = Mutex::new(());
/// The same for notebooks.
pub(crate) static OPENING_NOTEBOOK: Mutex<()> = Mutex::new(());
static NOTEBOOKS: Mutex<Option<HashMap<String, Weak<NotebookDoc>>>> = Mutex::new(None);

/// One key per file whatever way the path was written (`a/./b`, a trailing `/`).
fn key(path: &str) -> String {
    let p = Path::new(path);
    let mut out = std::path::PathBuf::new();
    for c in p.components() {
        match c {
            std::path::Component::CurDir => {}
            other => out.push(other),
        }
    }
    out.to_string_lossy().into_owned()
}

fn get<T>(map: &Mutex<Option<HashMap<String, Weak<T>>>>, path: &str) -> Option<Arc<T>> {
    let mut g = map.lock().unwrap();
    let m = g.get_or_insert_with(HashMap::new);
    let k = key(path);
    let live = m.get(&k).and_then(Weak::upgrade);
    if live.is_none() {
        m.remove(&k);
    }
    live
}

fn keep<T>(map: &Mutex<Option<HashMap<String, Weak<T>>>>, path: &str, doc: Arc<T>) -> Arc<T> {
    let mut g = map.lock().unwrap();
    let m = g.get_or_insert_with(HashMap::new);
    let k = key(path);
    // Another thread may have opened it meanwhile: keep the first one.
    if let Some(live) = m.get(&k).and_then(Weak::upgrade) {
        return live;
    }
    m.retain(|_, w| w.strong_count() > 0);
    m.insert(k, Arc::downgrade(&doc));
    doc
}

pub(crate) fn page(path: &str) -> Option<Arc<PageDoc>> {
    get(&PAGES, path)
}

pub(crate) fn keep_page(path: &str, doc: Arc<PageDoc>) -> Arc<PageDoc> {
    keep(&PAGES, path, doc)
}

pub(crate) fn notebook(dir: &str) -> Option<Arc<NotebookDoc>> {
    get(&NOTEBOOKS, dir)
}

pub(crate) fn keep_notebook(dir: &str, doc: Arc<NotebookDoc>) -> Arc<NotebookDoc> {
    keep(&NOTEBOOKS, dir, doc)
}

/// Pages open right now (path, copy).
pub(crate) fn live_pages() -> Vec<(String, Arc<PageDoc>)> {
    live(&PAGES)
}

/// Notebooks open right now (directory, copy).
pub(crate) fn live_notebooks() -> Vec<(String, Arc<NotebookDoc>)> {
    live(&NOTEBOOKS)
}

fn live<T>(map: &Mutex<Option<HashMap<String, Weak<T>>>>) -> Vec<(String, Arc<T>)> {
    let g = map.lock().unwrap();
    g.as_ref()
        .map(|m| m.iter().filter_map(|(k, w)| Some((k.clone(), w.upgrade()?))).collect())
        .unwrap_or_default()
}
