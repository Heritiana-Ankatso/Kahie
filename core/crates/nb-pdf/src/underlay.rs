//! Annotated PDF export: the original PDF pages, **still vector**, under the pages the app
//! drew.
//!
//! The app draws every notebook page into a PDF of its own (ink, text, maths, plots…) and
//! leaves the area of a PDF page empty. [`add_underlays`] then puts each original PDF page
//! under the drawing of its notebook page: the page's content (and its annotations' normal
//! appearances, so filled-in forms and stamps stay visible) becomes a form XObject, copied
//! with the fonts, images and other resources it uses, and is drawn first, fitted and
//! centred in the rectangle the app gives. The text of the original stays real text
//! (selectable, searchable) and the file keeps its size, instead of one picture per page.

use crate::{err, Matrix, PdfDoc, PdfError, MAX_CONTENT};
use lopdf::{dictionary, Dictionary, Document, Object, ObjectId, Stream};
use std::collections::HashMap;

/// One original PDF page to draw under a page of the overlay.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Underlay {
    /// Page of the overlay (0-based) that the PDF page goes under.
    pub out_page: usize,
    /// Which of the `sources` the page comes from.
    pub source: usize,
    /// Page of that source (0-based).
    pub page: usize,
    /// Where it goes: `[left, top, width, height]` in points from the overlay page's
    /// top-left corner. The PDF page is fitted in it and centred, as on screen.
    pub rect: [f64; 4],
}

/// Name prefix of the form XObjects added to overlay pages (`KahieUnder0`, …).
pub const FORM_PREFIX: &str = "KahieUnder";

/// Draw each [`Underlay`] under its overlay page and return the new PDF. Every item must be
/// placed: an unreadable source, a missing page or an overlay that cannot be read is an
/// error (the app then falls back to pictures of the pages). Never panics on bad input.
pub fn add_underlays(overlay: &[u8], sources: &[&[u8]], items: &[Underlay]) -> Result<Vec<u8>, PdfError> {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| add_inner(overlay, sources, items)))
        .unwrap_or_else(|_| Err(PdfError("the PDF could not be combined with the annotations".into())))
}

fn add_inner(overlay: &[u8], sources: &[&[u8]], items: &[Underlay]) -> Result<Vec<u8>, PdfError> {
    let mut out = Document::load_mem(overlay).map_err(err)?;
    let out_pages: Vec<ObjectId> = out.get_pages().into_values().collect();
    let mut docs: Vec<Option<PdfDoc>> = (0..sources.len()).map(|_| None).collect();
    // Objects already copied, per source: fonts and images shared by pages are copied once.
    let mut maps: Vec<HashMap<ObjectId, ObjectId>> = vec![HashMap::new(); sources.len()];
    // Forms already made, per (source, page): the same PDF page twice is copied once.
    let mut forms: HashMap<(usize, usize), (ObjectId, f64, f64)> = HashMap::new();
    for (k, it) in items.iter().enumerate() {
        let page_id = *out_pages
            .get(it.out_page)
            .ok_or_else(|| PdfError(format!("no page {} in the drawing", it.out_page + 1)))?;
        let bytes = sources.get(it.source).ok_or_else(|| PdfError("missing PDF".into()))?;
        if docs[it.source].is_none() {
            docs[it.source] = Some(PdfDoc::load(bytes)?);
        }
        let src = docs[it.source].as_ref().expect("loaded above");
        let (form, w, h) = match forms.get(&(it.source, it.page)) {
            Some(f) => *f,
            None => {
                let f = make_form(&mut out, src, &mut maps[it.source], it.page)?;
                forms.insert((it.source, it.page), f);
                f
            }
        };
        place(&mut out, page_id, form, w, h, it.rect, &format!("{FORM_PREFIX}{k}"))?;
    }
    let mut bytes = Vec::with_capacity(overlay.len() + sources.iter().map(|s| s.len()).sum::<usize>());
    out.save_to(&mut bytes).map_err(err)?;
    Ok(bytes)
}

/// Page `index` of `src` as a form XObject in `out`, in displayed orientation with its
/// bottom-left corner at (0, 0). Returns the form and its displayed size.
fn make_form(
    out: &mut Document,
    src: &PdfDoc,
    map: &mut HashMap<ObjectId, ObjectId>,
    index: usize,
) -> Result<(ObjectId, f64, f64), PdfError> {
    let page_id = *src
        .pages
        .get(index)
        .ok_or_else(|| PdfError(format!("the PDF has no page {}", index + 1)))?;
    let (bx, rotate) = src.page_box(page_id);
    let (bw, bh) = (bx[2] - bx[0], bx[3] - bx[1]);
    let content = src.doc.get_page_content_with_limit(page_id, MAX_CONTENT).map_err(err)?;
    let page = src.doc.get_dictionary(page_id).map_err(err)?;

    // Resources (inherited from the page tree when the page has none), copied into `out`
    // and made a dictionary of the form's own, so annotation appearances can be added.
    let mut resources = match inherited(&src.doc, page_id, b"Resources") {
        Some(r) => {
            let copied = import(out, &src.doc, map, r);
            resolve_dict(out, &copied)
        }
        None => Dictionary::new(),
    };

    let mut ops = Vec::with_capacity(content.len() + 64);
    ops.extend_from_slice(b"q\n");
    ops.extend_from_slice(&content);
    ops.extend_from_slice(b"\nQ\n");
    // Annotations' normal appearances, over the content (as viewers draw them).
    let mut xobjects = resources
        .get(b"XObject")
        .ok()
        .map(|o| resolve_dict(out, o))
        .unwrap_or_default();
    let mut n = 0;
    if let Ok(annots) = page.get_deref(b"Annots", &src.doc).and_then(Object::as_array) {
        for a in annots.iter().take(2000) {
            let Some((ap, m)) = appearance(&src.doc, a) else {
                continue;
            };
            let copied = import(out, &src.doc, map, &Object::Reference(ap));
            let name = format!("KahieAnnot{n}");
            n += 1;
            xobjects.set(name.as_bytes().to_vec(), copied);
            let [a, b, c, d, e, f] = m.0;
            ops.extend_from_slice(
                format!(
                    "q {} {} {} {} {} {} cm /{name} Do Q\n",
                    fmt(a),
                    fmt(b),
                    fmt(c),
                    fmt(d),
                    fmt(e),
                    fmt(f)
                )
                .as_bytes(),
            );
        }
    }
    if !xobjects.is_empty() {
        resources.set("XObject", Object::Dictionary(xobjects));
    }

    // Unrotated page box → displayed page with its bottom-left corner at the origin.
    let to_origin = Matrix::translate(-bx[0], -bx[1]);
    let (rot, w, h) = match rotate {
        90 => (Matrix([0.0, -1.0, 1.0, 0.0, 0.0, bw]), bh, bw),
        180 => (Matrix([-1.0, 0.0, 0.0, -1.0, bw, bh]), bw, bh),
        270 => (Matrix([0.0, 1.0, -1.0, 0.0, bh, 0.0]), bh, bw),
        _ => (Matrix::IDENTITY, bw, bh),
    };
    let m = to_origin.then(&rot);
    let mut dict = dictionary! {
        "Type" => "XObject",
        "Subtype" => "Form",
        "BBox" => vec![bx[0].into(), bx[1].into(), bx[2].into(), bx[3].into()],
        "Matrix" => m.0.iter().map(|&v| Object::Real(v as f32)).collect::<Vec<_>>(),
        "Resources" => Object::Dictionary(resources),
    };
    // A transparency group on the page keeps its blending inside the form.
    if let Ok(g) = page.get(b"Group") {
        let g = import(out, &src.doc, map, g);
        dict.set("Group", g);
    }
    let mut stream = Stream::new(dict, ops);
    let _ = stream.compress();
    Ok((out.add_object(stream), w, h))
}

/// Draw form `form` (displayed size `w` × `h`) first on overlay page `page_id`, fitted and
/// centred in `rect` (points from the page's top-left).
fn place(
    out: &mut Document,
    page_id: ObjectId,
    form: ObjectId,
    w: f64,
    h: f64,
    rect: [f64; 4],
    name: &str,
) -> Result<(), PdfError> {
    let media = page_rect(out, page_id);
    let [rx, ry, rw, rh] = rect;
    if !(w > 0.0 && h > 0.0 && rw > 0.0 && rh > 0.0) {
        return Err(PdfError("empty page".into()));
    }
    let s = (rw / w).min(rh / h);
    let left = media[0] + rx + (rw - w * s) / 2.0;
    let top = media[3] - ry - (rh - h * s) / 2.0;
    let m = Matrix([s, 0.0, 0.0, s, left, top - h * s]);

    // The page's own resources (it may share them, or inherit them): a copy with the form.
    let mut resources = inherited(out, page_id, b"Resources")
        .cloned()
        .map(|r| resolve_dict(out, &r))
        .unwrap_or_default();
    let mut xobjects = resources
        .get(b"XObject")
        .ok()
        .map(|o| resolve_dict(out, o))
        .unwrap_or_default();
    xobjects.set(name.as_bytes().to_vec(), Object::Reference(form));
    resources.set("XObject", Object::Dictionary(xobjects));

    let [a, b, c, d, e, f] = m.0;
    let ops = format!(
        "q {} {} {} {} {} {} cm /{name} Do Q\n",
        fmt(a),
        fmt(b),
        fmt(c),
        fmt(d),
        fmt(e),
        fmt(f)
    );
    let first = out.add_object(Stream::new(Dictionary::new(), ops.into_bytes()));
    let mut contents = vec![Object::Reference(first)];
    let page = out.get_dictionary(page_id).map_err(err)?;
    match page.get(b"Contents") {
        Ok(Object::Reference(id)) => match out.get_object(*id) {
            Ok(Object::Array(a)) => contents.extend(a.iter().cloned()),
            _ => contents.push(Object::Reference(*id)),
        },
        Ok(Object::Array(a)) => contents.extend(a.iter().cloned()),
        _ => {}
    }
    let page = out.get_dictionary_mut(page_id).map_err(err)?;
    page.set("Contents", Object::Array(contents));
    page.set("Resources", Object::Dictionary(resources));
    Ok(())
}

/// Normal appearance of annotation `a` (a form XObject in `doc`) and the matrix that puts it
/// on the page (ISO 32000-1 §12.5.5), or `None` when it is not shown.
fn appearance(doc: &Document, a: &Object) -> Option<(ObjectId, Matrix)> {
    let annot = doc.dereference(a).ok()?.1.as_dict().ok()?;
    let subtype = annot.get(b"Subtype").and_then(Object::as_name).unwrap_or(b"");
    if subtype == b"Popup" || subtype == b"Link" {
        return None;
    }
    let flags = annot.get_deref(b"F", doc).and_then(Object::as_i64).unwrap_or(0);
    if flags & (2 | 32) != 0 {
        return None; // Hidden, NoView
    }
    let ap = annot.get_deref(b"AP", doc).and_then(Object::as_dict).ok()?;
    let mut normal = ap.get(b"N").ok()?;
    // A dictionary of states (check boxes, radio buttons): the one named by /AS.
    if let Ok(states) = doc.dereference(normal).ok()?.1.as_dict() {
        let state = annot.get(b"AS").and_then(Object::as_name).ok()?;
        normal = states.get(state).ok()?;
    }
    let id = normal.as_reference().ok()?;
    let stream = doc.get_object(id).ok()?.as_stream().ok()?;
    let rect = rect_of(doc, annot, b"Rect")?;
    let bbox = rect_of(doc, &stream.dict, b"BBox")?;
    let matrix = stream
        .dict
        .get_deref(b"Matrix", doc)
        .and_then(Object::as_array)
        .ok()
        .filter(|m| m.len() == 6)
        .map(|m| {
            Matrix([
                crate::num(&m[0]),
                crate::num(&m[1]),
                crate::num(&m[2]),
                crate::num(&m[3]),
                crate::num(&m[4]),
                crate::num(&m[5]),
            ])
        })
        .unwrap_or(Matrix::IDENTITY);
    // The box transformed by the appearance's matrix, then mapped onto the annotation's rect.
    let corners = [
        (bbox[0], bbox[1]),
        (bbox[2], bbox[1]),
        (bbox[0], bbox[3]),
        (bbox[2], bbox[3]),
    ]
    .map(|(x, y)| matrix.apply(x, y));
    let x0 = corners.iter().map(|c| c.0).fold(f64::INFINITY, f64::min);
    let x1 = corners.iter().map(|c| c.0).fold(f64::NEG_INFINITY, f64::max);
    let y0 = corners.iter().map(|c| c.1).fold(f64::INFINITY, f64::min);
    let y1 = corners.iter().map(|c| c.1).fold(f64::NEG_INFINITY, f64::max);
    if !(x1 - x0 > 1e-6 && y1 - y0 > 1e-6) {
        return None;
    }
    let sx = (rect[2] - rect[0]) / (x1 - x0);
    let sy = (rect[3] - rect[1]) / (y1 - y0);
    Some((id, Matrix([sx, 0.0, 0.0, sy, rect[0] - x0 * sx, rect[1] - y0 * sy])))
}

fn rect_of(doc: &Document, d: &Dictionary, key: &[u8]) -> Option<[f64; 4]> {
    let a = d.get_deref(key, doc).ok()?.as_array().ok()?;
    if a.len() != 4 {
        return None;
    }
    let v: Vec<f64> = a
        .iter()
        .map(|o| doc.dereference(o).map(|(_, o)| crate::num(o)).unwrap_or(0.0))
        .collect();
    let r = [v[0].min(v[2]), v[1].min(v[3]), v[0].max(v[2]), v[1].max(v[3])];
    r.iter().all(|x| x.is_finite()).then_some(r)
}

/// Media box of `page` in `doc` (inherited), `[x0, y0, x1, y1]`.
fn page_rect(doc: &Document, page: ObjectId) -> [f64; 4] {
    inherited(doc, page, b"MediaBox")
        .and_then(|o| {
            let a = doc.dereference(o).ok()?.1.as_array().ok()?;
            (a.len() == 4).then(|| {
                let v: Vec<f64> = a
                    .iter()
                    .map(|o| doc.dereference(o).map(|(_, o)| crate::num(o)).unwrap_or(0.0))
                    .collect();
                [v[0].min(v[2]), v[1].min(v[3]), v[0].max(v[2]), v[1].max(v[3])]
            })
        })
        .unwrap_or([0.0, 0.0, 612.0, 792.0])
}

/// The value of `key` on `page` or the nearest parent that has it (inheritable attributes).
fn inherited<'a>(doc: &'a Document, page: ObjectId, key: &[u8]) -> Option<&'a Object> {
    let mut cur = Some(page);
    for _ in 0..64 {
        let d = doc.get_dictionary(cur?).ok()?;
        if let Ok(v) = d.get(key) {
            return Some(v);
        }
        cur = d.get(b"Parent").and_then(Object::as_reference).ok();
    }
    None
}

/// `o` as a dictionary of `doc` (followed through references), cloned; empty if it is none.
fn resolve_dict(doc: &Document, o: &Object) -> Dictionary {
    doc.dereference(o)
        .ok()
        .and_then(|(_, o)| o.as_dict().ok().cloned())
        .unwrap_or_default()
}

/// Copy `obj` from `src` into `out` with everything it refers to, renumbered. Pages and page
/// tree nodes reached by a reference (an annotation's /P, a bookmark…) become null, so the
/// original page tree is not dragged along.
fn import(out: &mut Document, src: &Document, map: &mut HashMap<ObjectId, ObjectId>, obj: &Object) -> Object {
    let mut queue = vec![];
    let result = rewrite(out, map, obj, &mut queue);
    while let Some(id) = queue.pop() {
        let new_id = map[&id];
        let copied = match src.get_object(id) {
            Ok(o) if !is_page_node(o) => rewrite(out, map, o, &mut queue),
            _ => Object::Null,
        };
        out.objects.insert(new_id, copied);
    }
    result
}

fn rewrite(
    out: &mut Document,
    map: &mut HashMap<ObjectId, ObjectId>,
    obj: &Object,
    queue: &mut Vec<ObjectId>,
) -> Object {
    match obj {
        Object::Reference(id) => {
            if let Some(n) = map.get(id) {
                return Object::Reference(*n);
            }
            let n = out.new_object_id();
            map.insert(*id, n);
            queue.push(*id);
            Object::Reference(n)
        }
        Object::Array(a) => Object::Array(a.iter().map(|o| rewrite(out, map, o, queue)).collect()),
        Object::Dictionary(d) => Object::Dictionary(rewrite_dict(out, map, d, queue)),
        Object::Stream(s) => {
            let dict = rewrite_dict(out, map, &s.dict, queue);
            Object::Stream(Stream::new(dict, s.content.clone()).with_compression(false))
        }
        o => o.clone(),
    }
}

fn rewrite_dict(
    out: &mut Document,
    map: &mut HashMap<ObjectId, ObjectId>,
    d: &Dictionary,
    queue: &mut Vec<ObjectId>,
) -> Dictionary {
    let mut r = Dictionary::new();
    for (k, v) in d.iter() {
        r.set(k.clone(), rewrite(out, map, v, queue));
    }
    r
}

fn is_page_node(o: &Object) -> bool {
    o.as_dict()
        .ok()
        .and_then(|d| d.get(b"Type").and_then(Object::as_name).ok())
        .is_some_and(|t| t == b"Page" || t == b"Pages")
}

/// A number for a content stream: short, never in exponent notation.
fn fmt(v: f64) -> String {
    if !v.is_finite() {
        return "0".into();
    }
    let s = format!("{v:.4}");
    let s = s.trim_end_matches('0').trim_end_matches('.');
    if s == "-0" || s.is_empty() {
        "0".into()
    } else {
        s.to_string()
    }
}
