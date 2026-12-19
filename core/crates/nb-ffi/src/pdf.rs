//! PDF pages in notebooks (P1-21 … P1-23).
//!
//! An imported PDF is stored **once per notebook**, not once per page: its bytes live in the
//! notebook's asset store `assets.kpage` (a page database holding only an `assets` map, so it
//! is saved, synced with the relay and exported like a page, but loaded only when a PDF page
//! is drawn), with a plain copy `pdf/<sha256>.pdf` that the platform renderer opens. Each
//! notebook page showing a PDF page records `pdf_source` (asset hash + page index) and the
//! page's **text layer** (words with normalised boxes, extracted by `nb-pdf`) in its own CRDT.
//! Pages are rendered on demand by the app at the resolution it needs.

use crate::notebook::NotebookDoc;
use crate::{CoreError, PageDoc};
use nb_model::PdfSource;
use std::path::{Path, PathBuf};
use std::sync::Arc;

/// File of a notebook's asset store, next to its pages. Its sync id is `assets`.
pub const ASSET_STORE: &str = "assets.kpage";

/// Where a notebook page's PDF page comes from.
#[derive(uniffi::Record, Clone, Debug, PartialEq, Eq)]
pub struct PdfPageRef {
    /// SHA-256 (hex) of the PDF; see [`pdf_file`].
    pub asset: String,
    /// Page of the PDF, from 0.
    pub page_index: u32,
}

/// A word of a PDF page's text layer. The box is normalised to the PDF page: (0, 0) is its
/// top-left corner and (1, 1) its bottom-right, however the page is fitted on screen.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct PdfWord {
    pub text: String,
    pub x0: f32,
    pub y0: f32,
    pub x1: f32,
    pub y1: f32,
}

/// What a drag over the text of a PDF page selects (see [`PageDoc::pdf_select`]).
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct PdfSelection {
    /// The selected text: words joined by spaces, lines by newlines.
    pub text: String,
    /// One box per line of the selection (normalised like [`PdfWord`]; `text` is empty), to
    /// highlight it.
    pub boxes: Vec<PdfWord>,
    /// Number of words selected.
    pub words: u32,
}

/// Displayed size of a PDF page in points (1/72 in), as the platform renderer reports it.
#[derive(uniffi::Record, Clone, Copy, Debug, PartialEq)]
pub struct PdfPageSize {
    pub width_pt: f64,
    pub height_pt: f64,
}

fn io(e: impl std::fmt::Display) -> CoreError {
    CoreError::Io { detail: e.to_string() }
}

fn sha256_hex(bytes: &[u8]) -> String {
    use sha2::Digest;
    sha2::Sha256::digest(bytes).iter().map(|b| format!("{b:02x}")).collect()
}

fn valid_hash(h: &str) -> bool {
    h.len() == 64 && h.bytes().all(|b| b.is_ascii_hexdigit())
}

/// Paper size for a PDF page of `w` × `h` points: a named size when it is one (±2 mm),
/// else a custom size, scaled into the allowed range if needed.
pub(crate) fn paper_for(w_pt: f64, h_pt: f64) -> String {
    let (w, h) = (w_pt * 25.4 / 72.0, h_pt * 25.4 / 72.0);
    let named = [("a4", 210.0, 297.0), ("a5", 148.0, 210.0), ("letter", 215.9, 279.4)];
    for (name, nw, nh) in named {
        if (w - nw).abs() <= 2.0 && (h - nh).abs() <= 2.0 {
            return name.into();
        }
        if (w - nh).abs() <= 2.0 && (h - nw).abs() <= 2.0 {
            return format!("{name}-landscape");
        }
    }
    let (lo, hi) = nb_model::CUSTOM_SIZE_MM;
    let mut s = 1.0;
    if w.max(h) > hi {
        s = hi / w.max(h);
    } else if w.min(h) < lo {
        s = (lo / w.min(h)).min(hi / w.max(h));
    }
    nb_model::custom_size(w * s, h * s).unwrap_or_else(|| if w > h { "a4-landscape" } else { "a4" }.into())
}

fn store_path(dir: &Path) -> PathBuf {
    dir.join(ASSET_STORE)
}

/// Add `bytes` under `hash` to the asset store of notebook directory `dir` (once).
pub(crate) fn store_notebook_asset(dir: &Path, hash: &str, bytes: &[u8]) -> Result<(), CoreError> {
    let store = PageDoc::open(store_path(dir).to_string_lossy().into())?;
    let mut st = store.state.lock().unwrap();
    if st.doc.asset(hash).is_none() {
        st.doc.store_asset(hash, bytes);
        st.persist();
    }
    Ok(())
}

/// Every asset in the store of notebook directory `dir` (for `.kahie` export).
pub(crate) fn notebook_assets(dir: &Path) -> Vec<(String, Vec<u8>)> {
    let path = store_path(dir);
    if !path.exists() {
        return vec![];
    }
    let Ok(store) = PageDoc::open(path.to_string_lossy().into()) else {
        return vec![];
    };
    let st = store.state.lock().unwrap();
    st.doc
        .asset_hashes()
        .into_iter()
        .filter_map(|h| st.doc.asset(&h).map(|b| (h, b)))
        .collect()
}

/// Copy the assets of notebook `src` into notebook `dst` (notebook templates).
pub(crate) fn copy_notebook_assets(src: &Path, dst: &Path) -> Result<(), CoreError> {
    for (h, b) in notebook_assets(src) {
        store_notebook_asset(dst, &h, &b)?;
    }
    Ok(())
}

/// Text layer as stored in a page: JSON `[[text, x0, y0, x1, y1], …]`, 4 decimals.
pub(crate) fn encode_words(words: &[nb_pdf::Word]) -> String {
    let r = |v: f32| (f64::from(v) * 10_000.0).round() / 10_000.0;
    let list: Vec<serde_json::Value> = words
        .iter()
        .map(|w| serde_json::json!([w.text, r(w.x0), r(w.y0), r(w.x1), r(w.y1)]))
        .collect();
    serde_json::to_string(&list).unwrap_or_default()
}

pub(crate) fn decode_words(json: &str) -> Vec<PdfWord> {
    let Ok(serde_json::Value::Array(list)) = serde_json::from_str::<serde_json::Value>(json) else {
        return vec![];
    };
    list.iter()
        .filter_map(|v| {
            let a = v.as_array()?;
            let f = |i: usize| a.get(i).and_then(serde_json::Value::as_f64).map(|x| x as f32);
            Some(PdfWord {
                text: a.first()?.as_str()?.to_string(),
                x0: f(1)?,
                y0: f(2)?,
                x1: f(3)?,
                y1: f(4)?,
            })
        })
        .collect()
}

/// Plain text of a stored text layer (words joined by spaces, lines by newlines), with the line boxes: for each line, the char
/// offset where it starts in the text and its box in page units (`w` × `h`, the layer being
/// normalised), so a search hit can point at the line it was found on.
pub(crate) fn layer_lines(json: &str, w: f32, h: f32) -> (String, Vec<(u32, [f32; 4])>) {
    let words = decode_words(json);
    let mut text = String::new();
    let mut lines: Vec<(u32, [f32; 4])> = Vec::new();
    let mut chars = 0u32;
    let mut prev: Option<&PdfWord> = None;
    for wd in &words {
        let same_line = prev.is_some_and(|p| {
            let ph = (p.y1 - p.y0).max(1e-4);
            ((wd.y0 + wd.y1) - (p.y0 + p.y1)).abs() / 2.0 < ph * 0.6
        });
        let b = [wd.x0 * w, wd.y0 * h, wd.x1 * w, wd.y1 * h];
        if prev.is_some() {
            text.push(if same_line { ' ' } else { '\n' });
            chars += 1;
        }
        match lines.last_mut() {
            Some(l) if same_line => {
                l.1[0] = l.1[0].min(b[0]);
                l.1[1] = l.1[1].min(b[1]);
                l.1[2] = l.1[2].max(b[2]);
                l.1[3] = l.1[3].max(b[3]);
            }
            _ => lines.push((chars, b)),
        }
        text.push_str(&wd.text);
        chars += wd.text.chars().count() as u32;
        prev = Some(wd);
    }
    // Boxes as x, y, width, height.
    for l in &mut lines {
        l.1 = [l.1[0], l.1[1], l.1[2] - l.1[0], l.1[3] - l.1[1]];
    }
    (text, lines)
}

/// Import the PDF at `pdf_path` into `notebook`: the file is stored once in the notebook's
/// assets, and one page per PDF page is inserted after `after_page_id` (at the end when
/// `None`), each sized like its PDF page, blank paper, showing the PDF page under its
/// content and carrying its text layer. `sizes` are the page sizes from the platform
/// renderer (authoritative for drawing) of the PDF pages `first_index`, `first_index + 1`…;
/// when empty, every page from `first_index` on is imported with sizes read from the PDF.
/// Returns the new page ids in order.
///
/// To show a long PDF quickly (P1-21: first page of 300 within 2 s), the app imports page 0
/// alone, opens it, then imports the rest after it with `first_index = 1`.
#[uniffi::export]
pub fn pdf_import(
    notebook: Arc<NotebookDoc>,
    after_page_id: Option<String>,
    pdf_path: String,
    sizes: Vec<PdfPageSize>,
    first_index: u32,
) -> Result<Vec<String>, CoreError> {
    let bytes = std::fs::read(&pdf_path).map_err(io)?;
    let hash = sha256_hex(&bytes);
    let parsed = nb_pdf::PdfDoc::load(&bytes);
    let sizes: Vec<PdfPageSize> = if !sizes.is_empty() {
        sizes
    } else {
        let pdf = parsed
            .as_ref()
            .map_err(|e| CoreError::Format { detail: e.to_string() })?;
        (first_index as usize..pdf.page_count())
            .filter_map(|i| pdf.page_info(i))
            .map(|p| PdfPageSize {
                width_pt: p.width_pt,
                height_pt: p.height_pt,
            })
            .collect()
    };
    let dir = notebook.dir();
    store_notebook_asset(&dir, &hash, &bytes)?;
    let cache = dir.join("pdf");
    std::fs::create_dir_all(&cache).map_err(io)?;
    let cached = cache.join(format!("{hash}.pdf"));
    if !cached.exists() {
        std::fs::write(&cached, &bytes).map_err(io)?;
    }
    let mut ids = Vec::with_capacity(sizes.len());
    let mut anchor = after_page_id;
    for (k, size) in sizes.iter().enumerate() {
        let i = first_index as usize + k;
        let id = notebook.add_page(anchor.clone());
        let page = PageDoc::open(notebook.page_path(id.clone()))?;
        {
            let mut st = page.state.lock().unwrap();
            st.doc.set_template("blank");
            st.doc.set_size(&paper_for(size.width_pt, size.height_pt));
            let words = parsed.as_ref().map(|p| p.words(i)).unwrap_or_default();
            let src = PdfSource {
                asset: hash.clone(),
                page_index: i as u32,
            };
            st.doc.set_pdf_source(Some(&src), Some(&encode_words(&words)));
            st.persist();
        }
        anchor = Some(id.clone());
        ids.push(id);
    }
    Ok(ids)
}

/// Path of the PDF `hash` of the notebook in `notebook_dir`, ready for the platform
/// renderer, or `None` when this device does not have it (yet: it arrives with sync).
#[uniffi::export]
pub fn pdf_file(notebook_dir: String, hash: String) -> Option<String> {
    if !valid_hash(&hash) {
        return None;
    }
    let dir = PathBuf::from(notebook_dir);
    let path = dir.join("pdf").join(format!("{hash}.pdf"));
    if path.exists() {
        return Some(path.to_string_lossy().into_owned());
    }
    if !store_path(&dir).exists() {
        return None;
    }
    let store = PageDoc::open(store_path(&dir).to_string_lossy().into()).ok()?;
    let bytes = store.state.lock().unwrap().doc.asset(&hash)?;
    std::fs::create_dir_all(dir.join("pdf")).ok()?;
    // Write then rename, so a reader never sees half a file.
    let tmp = path.with_extension("pdf.tmp");
    std::fs::write(&tmp, &bytes).ok()?;
    std::fs::rename(&tmp, &path).ok()?;
    Some(path.to_string_lossy().into_owned())
}

/// Plain text of every page of the PDF at `path` (one string per page), e.g. to index a PDF
/// before importing it. Empty strings for pages without readable text.
#[uniffi::export]
pub fn pdf_extract_text(path: String) -> Result<Vec<String>, CoreError> {
    let bytes = std::fs::read(&path).map_err(io)?;
    let pdf = nb_pdf::PdfDoc::load(&bytes).map_err(|e| CoreError::Format { detail: e.to_string() })?;
    Ok((0..pdf.page_count()).map(|i| pdf.text(i)).collect())
}

/// One original PDF page to draw under a page of an exported PDF ([`pdf_add_underlays`]).
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct PdfUnderlay {
    /// Page of the drawn PDF (0-based) that the PDF page goes under.
    pub out_page: u32,
    /// The PDF file (e.g. from [`pdf_file`]).
    pub pdf_path: String,
    /// Page of that PDF (0-based).
    pub page_index: u32,
    /// Where it goes, in points from the drawn page's top-left corner; the PDF page is
    /// fitted in this rectangle and centred.
    pub left_pt: f64,
    pub top_pt: f64,
    pub width_pt: f64,
    pub height_pt: f64,
}

/// Annotated PDF export: put the original PDF pages, still vector (real text, small file),
/// under the pages of the PDF at `drawing_path` (drawn by the app with the PDF areas left
/// empty) and write the result to `out_path`. All or nothing: if any PDF cannot be read,
/// nothing is written and the app exports pictures of the pages instead.
#[uniffi::export]
pub fn pdf_add_underlays(drawing_path: String, out_path: String, underlays: Vec<PdfUnderlay>) -> Result<(), CoreError> {
    let drawing = std::fs::read(&drawing_path).map_err(io)?;
    let mut paths: Vec<&str> = vec![];
    let mut items = Vec::with_capacity(underlays.len());
    for u in &underlays {
        let source = match paths.iter().position(|p| *p == u.pdf_path) {
            Some(i) => i,
            None => {
                paths.push(&u.pdf_path);
                paths.len() - 1
            }
        };
        items.push(nb_pdf::underlay::Underlay {
            out_page: u.out_page as usize,
            source,
            page: u.page_index as usize,
            rect: [u.left_pt, u.top_pt, u.width_pt, u.height_pt],
        });
    }
    let sources: Vec<Vec<u8>> = paths.iter().map(std::fs::read).collect::<Result<_, _>>().map_err(io)?;
    let refs: Vec<&[u8]> = sources.iter().map(Vec::as_slice).collect();
    let out = nb_pdf::underlay::add_underlays(&drawing, &refs, &items)
        .map_err(|e| CoreError::Format { detail: e.to_string() })?;
    // Write then rename, so a reader never sees half a file.
    let tmp = format!("{out_path}.tmp");
    std::fs::write(&tmp, &out).map_err(io)?;
    std::fs::rename(&tmp, &out_path).map_err(io)
}

#[uniffi::export]
impl PageDoc {
    /// The PDF page shown under this page, if any.
    pub fn pdf_source(&self) -> Option<PdfPageRef> {
        self.state.lock().unwrap().doc.pdf_source().map(|p| PdfPageRef {
            asset: p.asset,
            page_index: p.page_index,
        })
    }

    /// Words of the PDF page's text layer, in reading order (selection, copy, highlights).
    pub fn pdf_words(&self) -> Vec<PdfWord> {
        decode_words(&self.state.lock().unwrap().doc.pdf_text_layer())
    }

    /// Plain text of the PDF page (words joined by spaces, lines by newlines), for copy and
    /// search indexing. Empty when the page shows no PDF or the PDF page has no text.
    pub fn pdf_text(&self) -> String {
        let words: Vec<nb_pdf::Word> = self
            .pdf_words()
            .into_iter()
            .map(|w| nb_pdf::Word {
                text: w.text,
                x0: w.x0,
                y0: w.y0,
                x1: w.x1,
                y1: w.y1,
            })
            .collect();
        nb_pdf::words_to_text(&words)
    }

    /// Text selection by dragging from (`sx`, `sy`) to (`ex`, `ey`), normalised on the PDF page:
    /// every word from the one under the start to the one under the end, in reading order. The
    /// result carries the text and one box per line to highlight.
    pub fn pdf_select(&self, sx: f32, sy: f32, ex: f32, ey: f32) -> PdfSelection {
        select_span(&self.pdf_words(), sx, sy, ex, ey)
    }

    /// Text of the PDF words whose boxes intersect the normalised rectangle
    /// (`x0, y0` – `x1, y1`, 0–1 on the PDF page), in reading order: what a selection drag
    /// over the PDF copies.
    pub fn pdf_text_in(&self, x0: f32, y0: f32, x1: f32, y1: f32) -> String {
        let (ax, bx) = (x0.min(x1), x0.max(x1));
        let (ay, by) = (y0.min(y1), y0.max(y1));
        let words: Vec<nb_pdf::Word> = self
            .pdf_words()
            .into_iter()
            .filter(|w| w.x0 <= bx && w.x1 >= ax && w.y0 <= by && w.y1 >= ay)
            .map(|w| nb_pdf::Word {
                text: w.text,
                x0: w.x0,
                y0: w.y0,
                x1: w.x1,
                y1: w.y1,
            })
            .collect();
        nb_pdf::words_to_text(&words)
    }
}

/// Nearest word to (x, y), as an index, with its weighted distance (vertical gaps count three
/// times, so a point in the margin of a line picks that line's first or last word, not a word on
/// the next line). Words are in reading order.
fn nearest_word(words: &[PdfWord], x: f32, y: f32) -> Option<(usize, f32)> {
    words
        .iter()
        .enumerate()
        .map(|(i, w)| {
            let dx = (w.x0 - x).max(x - w.x1).max(0.0);
            let dy = (w.y0 - y).max(y - w.y1).max(0.0);
            (i, dx.hypot(3.0 * dy))
        })
        .min_by(|a, b| a.1.total_cmp(&b.1))
}

/// Selection from the word under (`sx`, `sy`) to the word under (`ex`, `ey`), in reading order,
/// both ends included (normalised page coordinates). Empty when an end is far from any text.
pub(crate) fn select_span(words: &[PdfWord], sx: f32, sy: f32, ex: f32, ey: f32) -> PdfSelection {
    const FAR: f32 = 0.08;
    let none = PdfSelection {
        text: String::new(),
        boxes: vec![],
        words: 0,
    };
    let (Some((a, da)), Some((b, db))) = (nearest_word(words, sx, sy), nearest_word(words, ex, ey)) else {
        return none;
    };
    if da > FAR || db > FAR {
        return none;
    }
    let (lo, hi) = (a.min(b), a.max(b));
    let picked = &words[lo..=hi];
    let mut boxes: Vec<PdfWord> = Vec::new();
    for w in picked {
        match boxes.last_mut() {
            Some(l)
                if ((l.y0 + l.y1) - (w.y0 + w.y1)).abs() < 0.5 * (l.y1 - l.y0).max(w.y1 - w.y0)
                    && w.x0 >= l.x0 - 0.01 =>
            {
                l.x1 = l.x1.max(w.x1);
                l.y0 = l.y0.min(w.y0);
                l.y1 = l.y1.max(w.y1);
            }
            _ => boxes.push(PdfWord {
                text: String::new(),
                x0: w.x0,
                y0: w.y0,
                x1: w.x1,
                y1: w.y1,
            }),
        }
    }
    let text = nb_pdf::words_to_text(
        &picked
            .iter()
            .map(|w| nb_pdf::Word {
                text: w.text.clone(),
                x0: w.x0,
                y0: w.y0,
                x1: w.x1,
                y1: w.y1,
            })
            .collect::<Vec<_>>(),
    );
    PdfSelection {
        text,
        boxes,
        words: picked.len() as u32,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use nb_pdf::testgen::{generate, Spec};

    fn w(t: &str, x0: f32, y0: f32, x1: f32, y1: f32) -> PdfWord {
        PdfWord {
            text: t.into(),
            x0,
            y0,
            x1,
            y1,
        }
    }

    #[test]
    fn lines_of_a_text_layer() {
        let layer = encode_words(&[
            nb_pdf::Word {
                text: "Hello".into(),
                x0: 0.1,
                y0: 0.1,
                x1: 0.2,
                y1: 0.12,
            },
            nb_pdf::Word {
                text: "wörld".into(),
                x0: 0.21,
                y0: 0.1,
                x1: 0.3,
                y1: 0.12,
            },
            nb_pdf::Word {
                text: "Next".into(),
                x0: 0.1,
                y0: 0.3,
                x1: 0.2,
                y1: 0.32,
            },
        ]);
        let (text, lines) = layer_lines(&layer, 200.0, 100.0);
        assert_eq!(text, "Hello wörld\nNext");
        assert_eq!(lines.len(), 2);
        assert_eq!(lines[0].0, 0);
        assert_eq!(lines[1].0, 12, "char offset (not bytes) of the second line");
        let near = |a: f32, b: f32| (a - b).abs() < 0.01;
        assert!(near(lines[0].1[0], 20.0) && near(lines[0].1[2], 40.0), "{:?}", lines[0]); // x .1→.3, width .2·200
        assert!(near(lines[1].1[1], 30.0));
    }

    #[test]
    fn drag_selects_words_in_reading_order() {
        let words = vec![
            w("The", 0.1, 0.10, 0.2, 0.12),
            w("quick", 0.22, 0.10, 0.35, 0.12),
            w("brown", 0.37, 0.10, 0.5, 0.12),
            w("fox", 0.1, 0.14, 0.2, 0.16),
            w("jumps", 0.22, 0.14, 0.35, 0.16),
            w("over", 0.1, 0.18, 0.2, 0.20),
        ];
        // From inside "quick" to inside "jumps": the rest of line 1, then line 2 up to "jumps".
        let s = select_span(&words, 0.3, 0.11, 0.3, 0.15);
        assert_eq!(s.text, "quick brown\nfox jumps");
        assert_eq!(s.words, 4);
        assert_eq!(s.boxes.len(), 2, "one box per line");
        assert_eq!((s.boxes[0].x0, s.boxes[0].x1), (0.22, 0.5));
        // Dragging backwards selects the same words.
        assert_eq!(select_span(&words, 0.3, 0.15, 0.3, 0.11), s);
        // A start in the left margin of a line picks that line's first word.
        assert_eq!(select_span(&words, 0.02, 0.11, 0.15, 0.11).text, "The");
        // Far from any text: nothing.
        assert_eq!(select_span(&words, 0.9, 0.9, 0.95, 0.95).words, 0);
        assert_eq!(select_span(&[], 0.1, 0.1, 0.2, 0.2).words, 0);
    }

    fn tmp(name: &str) -> PathBuf {
        let d = std::env::temp_dir().join(format!("kahie-pdf-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&d);
        std::fs::create_dir_all(&d).unwrap();
        d
    }

    #[test]
    fn paper_sizes_follow_the_pdf_page() {
        assert_eq!(paper_for(595.28, 841.89), "a4");
        assert_eq!(paper_for(841.89, 595.28), "a4-landscape");
        assert_eq!(paper_for(612.0, 792.0), "letter");
        assert_eq!(paper_for(420.0, 595.0), "a5");
        assert_eq!(paper_for(1000.0, 300.0), "352.8x105.8mm");
        // Too small or too large pages are scaled into range, keeping their shape.
        assert_eq!(paper_for(100.0, 100.0), "50x50mm");
        assert_eq!(paper_for(5000.0, 2500.0), "1000x500mm");
    }

    #[test]
    fn annotated_export_keeps_the_pdf_under_the_drawing() {
        let base = tmp("underlay");
        std::fs::create_dir_all(&base).unwrap();
        let src = base.join("src.pdf");
        std::fs::write(&src, generate(&Spec::simple("src", 2))).unwrap();
        // The "drawing": two A4 pages (any PDF will do for the core).
        let drawing = base.join("drawing.pdf");
        let mut d = Spec::simple("drawing", 2);
        d.font = nb_pdf::testgen::FontKind::Standard;
        std::fs::write(&drawing, generate(&d)).unwrap();
        let out = base.join("out.pdf");
        let under = |out_page, page_index| PdfUnderlay {
            out_page,
            pdf_path: src.to_string_lossy().into(),
            page_index,
            left_pt: 0.0,
            top_pt: 0.0,
            width_pt: 595.0,
            height_pt: 842.0,
        };
        let path = |p: &std::path::Path| p.to_string_lossy().into_owned();
        // Page 2 of the source under page 1 of the drawing; page 2 has none.
        pdf_add_underlays(path(&drawing), path(&out), vec![under(0, 1)]).unwrap();
        let text = pdf_extract_text(path(&out)).unwrap();
        assert_eq!(text.len(), 2);
        assert!(text[0].contains("page 2") && text[0].contains("élève"), "{:?}", text[0]);
        assert!(!text[1].contains("élève"), "{:?}", text[1]);
        // The smoke test (smoke.sh) looks for the form's name and counts the pages in the raw file.
        let raw = std::fs::read(&out).unwrap();
        let has = |n: &[u8]| raw.windows(n.len()).filter(|w| *w == n).count();
        assert!(has(b"/KahieUnder") > 0);
        let pages = (0..raw.len())
            .filter(|&i| raw[i..].starts_with(b"/Type"))
            .map(|i| {
                raw[i + 5..]
                    .iter()
                    .skip_while(|c| c.is_ascii_whitespace())
                    .take(6)
                    .copied()
                    .collect::<Vec<u8>>()
            })
            .filter(|t| t.starts_with(b"/Page") && !t[5..].first().is_some_and(|c| c.is_ascii_alphanumeric()))
            .count();
        assert_eq!(pages, 2);
        // A PDF that cannot be read: an error, and nothing written.
        std::fs::write(base.join("bad.pdf"), b"not a pdf").unwrap();
        let mut bad = under(0, 0);
        bad.pdf_path = path(&base.join("bad.pdf"));
        let out2 = base.join("out2.pdf");
        assert!(pdf_add_underlays(path(&drawing), path(&out2), vec![bad]).is_err());
        assert!(!out2.exists());
        std::fs::remove_dir_all(base).unwrap();
    }

    #[test]
    fn import_stores_the_pdf_once_and_pages_carry_source_and_text() {
        let base = tmp("import");
        let pdf_path = base.join("in.pdf");
        std::fs::write(&pdf_path, generate(&Spec::simple("import", 3))).unwrap();
        let nb = NotebookDoc::open(base.join("nb").to_string_lossy().into(), "T".into()).unwrap();
        let first = nb.page_ids()[0].clone();
        let ids = pdf_import(
            nb.clone(),
            Some(first.clone()),
            pdf_path.to_string_lossy().into(),
            vec![],
            0,
        )
        .unwrap();
        assert_eq!(ids.len(), 3);
        assert_eq!(nb.page_ids()[1..], ids[..], "inserted after the first page, in order");

        let page = PageDoc::open(nb.page_path(ids[2].clone())).unwrap();
        let src = page.pdf_source().unwrap();
        assert_eq!(src.page_index, 2);
        assert_eq!(page.page_size(), "a4");
        assert_eq!(page.template(), "blank");
        assert_eq!(page.pdf_text(), "Kahie corpus\npage 3\nélève\nhello world");
        let w = &page.pdf_words()[0];
        assert_eq!(w.text, "Kahie");
        assert_eq!(page.pdf_text_in(w.x0, w.y0, w.x1 + 0.08, w.y1), "Kahie corpus");

        // The PDF is stored once: page files stay small, the asset store holds the bytes.
        let pdf_len = std::fs::metadata(&pdf_path).unwrap().len();
        let page_len = std::fs::metadata(nb.page_path(ids[1].clone())).unwrap().len();
        assert!(page_len < pdf_len + 40_000, "page {page_len} vs pdf {pdf_len}");
        let assets = notebook_assets(&base.join("nb"));
        assert_eq!(assets.len(), 1);
        assert_eq!(assets[0].0, src.asset);

        // The cached file can be rebuilt from the asset store (e.g. after sync).
        let dir: String = base.join("nb").to_string_lossy().into();
        std::fs::remove_dir_all(base.join("nb/pdf")).unwrap();
        let f = pdf_file(dir.clone(), src.asset.clone()).unwrap();
        assert_eq!(std::fs::read(f).unwrap(), std::fs::read(&pdf_path).unwrap());
        assert_eq!(pdf_file(dir, "00".repeat(32)), None);

        // Importing the same PDF again reuses the stored asset.
        pdf_import(nb.clone(), None, pdf_path.to_string_lossy().into(), vec![], 0).unwrap();
        assert_eq!(notebook_assets(&base.join("nb")).len(), 1);
        assert_eq!(nb.page_ids().len(), 7);
        std::fs::remove_dir_all(base).unwrap();
    }

    #[test]
    fn kahie_export_carries_the_pdf_once_and_templates_copy_it() {
        let base = tmp("kahie");
        let pdf_path = base.join("in.pdf");
        std::fs::write(&pdf_path, generate(&Spec::simple("kahie", 2))).unwrap();
        let src_dir = base.join("nb");
        let nb = NotebookDoc::open(src_dir.to_string_lossy().into(), "T".into()).unwrap();
        let ids = pdf_import(nb.clone(), None, pdf_path.to_string_lossy().into(), vec![], 0).unwrap();
        let hash = PageDoc::open(nb.page_path(ids[0].clone()))
            .unwrap()
            .pdf_source()
            .unwrap()
            .asset;
        let out = base.join("x.kahie");
        crate::export_kahie(src_dir.to_string_lossy().into(), out.to_string_lossy().into()).unwrap();
        let mut z = zip::ZipArchive::new(std::fs::File::open(&out).unwrap()).unwrap();
        assert_eq!(
            z.file_names()
                .filter(|n| n.as_ref().is_ok_and(|n| n.starts_with("assets/")))
                .count(),
            1
        );
        let mut doc = String::new();
        std::io::Read::read_to_string(&mut z.by_name("document.json").unwrap(), &mut doc).unwrap();
        assert!(
            doc.contains(&format!("\"asset\": \"{hash}\"")),
            "document.json names the PDF"
        );

        let imported =
            crate::import_kahie(out.to_string_lossy().into(), base.join("lib").to_string_lossy().into()).unwrap();
        let f = pdf_file(imported.clone(), hash.clone()).expect("PDF restored");
        assert_eq!(std::fs::read(f).unwrap(), std::fs::read(&pdf_path).unwrap());
        let nb2 = NotebookDoc::open(imported, String::new()).unwrap();
        let p = PageDoc::open(nb2.page_path(ids[1].clone())).unwrap();
        assert_eq!(p.pdf_text(), "Kahie corpus\npage 2\nélève\nhello world");

        // A notebook made from it as a template gets the PDF too.
        let copy_dir = base.join("copy");
        let copy = NotebookDoc::open(copy_dir.to_string_lossy().into(), "C".into()).unwrap();
        copy.copy_from_template(nb.clone()).unwrap();
        assert!(pdf_file(copy_dir.to_string_lossy().into(), hash).is_some());
        std::fs::remove_dir_all(base).unwrap();
    }

    #[test]
    fn platform_sizes_win_and_unreadable_pdfs_still_import_without_text() {
        let base = tmp("sizes");
        let pdf_path = base.join("in.pdf");
        std::fs::write(&pdf_path, b"%PDF-1.4 not really a pdf").unwrap();
        let nb = NotebookDoc::open(base.join("nb").to_string_lossy().into(), "T".into()).unwrap();
        let path: String = pdf_path.to_string_lossy().into();
        assert!(
            pdf_import(nb.clone(), None, path.clone(), vec![], 0).is_err(),
            "no sizes, unreadable"
        );
        let sizes = vec![PdfPageSize {
            width_pt: 842.0,
            height_pt: 595.0,
        }];
        let ids = pdf_import(nb.clone(), None, path, sizes, 0).unwrap();
        let page = PageDoc::open(nb.page_path(ids[0].clone())).unwrap();
        assert_eq!(page.page_size(), "a4-landscape");
        assert!(page.pdf_words().is_empty() && page.pdf_text().is_empty());
        assert!(page.pdf_source().is_some());
        std::fs::remove_dir_all(base).unwrap();
    }

    /// P1-21: a 300-page PDF is imported (pages created, text extracted) quickly enough that
    /// the first page shows within the 2 s budget. Debug build, so the bound is loose; the
    /// release benchmark (`nb-bench`) tracks the real figure.
    #[test]
    fn three_hundred_page_pdf_imports() {
        let base = tmp("big");
        let pdf_path = base.join("big.pdf");
        std::fs::write(&pdf_path, generate(&Spec::simple("big", 300))).unwrap();
        let nb = NotebookDoc::open(base.join("nb").to_string_lossy().into(), "T".into()).unwrap();
        let t = std::time::Instant::now();
        let ids = pdf_import(nb.clone(), None, pdf_path.to_string_lossy().into(), vec![], 0).unwrap();
        let secs = t.elapsed().as_secs_f64();
        assert_eq!(ids.len(), 300);
        assert!(secs < 60.0, "{secs} s");

        // Two-step import: the first page alone, then the rest after it.
        let nb2 = NotebookDoc::open(base.join("nb2").to_string_lossy().into(), "T".into()).unwrap();
        let path: String = pdf_path.to_string_lossy().into();
        let first = pdf_import(
            nb2.clone(),
            None,
            path.clone(),
            vec![PdfPageSize {
                width_pt: 595.0,
                height_pt: 842.0,
            }],
            0,
        )
        .unwrap();
        let rest = pdf_import(nb2.clone(), Some(first[0].clone()), path, vec![], 1).unwrap();
        assert_eq!(rest.len(), 299);
        let last = PageDoc::open(nb2.page_path(rest[298].clone())).unwrap();
        assert_eq!(last.pdf_source().unwrap().page_index, 299);
        assert!(last.pdf_text().contains("page 300"));
        assert_eq!(nb2.page_ids()[1], first[0]);
        std::fs::remove_dir_all(base).unwrap();
    }
}
