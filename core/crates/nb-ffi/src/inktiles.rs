//! Ink tiles for the Android tile cache (P0-05): the page's strokes as `nb-render` display
//! lists, so the UI rasterises a screen tile once and redraws the bitmap while panning.
//!
//! The scene (spatial index and level-of-detail geometry) is rebuilt lazily after the page's
//! drawing order changed (`layout` notes it). Items are kept by their content key, so strokes
//! that did not change keep the geometry already computed for them.

use super::{item_key, GeometryKind, PageDoc, RenderItem};
use nb_ink::Point;
use nb_model::{Content, Interp};
use nb_render::{DrawOp, Geom, InkItem, Rect, Scene};
use std::collections::HashMap;
use std::sync::Arc;

/// Grid cell of the index, in page units (about one tile at 100 % zoom).
const CELL: f64 = 256.0;

pub(crate) struct TileScene {
    /// Keys of the drawing order the scene was built for (`None`: never built).
    built: Option<Vec<String>>,
    /// Keys of the current drawing order, as last reported by `layout`.
    current: Vec<String>,
    scene: Scene,
    index: HashMap<String, u32>,
    pool: HashMap<String, Arc<InkItem>>,
}

impl Default for TileScene {
    fn default() -> Self {
        Self {
            built: None,
            current: Vec::new(),
            scene: Scene::new(CELL),
            index: HashMap::new(),
            pool: HashMap::new(),
        }
    }
}

impl TileScene {
    /// The page's drawing order is now `keys`.
    pub(crate) fn note_layout(&mut self, keys: &[String]) {
        if self.current != keys {
            self.current = keys.to_vec();
        }
    }

    fn rebuild(&mut self, items: &[(String, &nb_model::Item)]) {
        let mut pool = std::mem::take(&mut self.pool);
        let mut next = HashMap::new();
        let mut scene = Scene::new(CELL);
        let mut index = HashMap::new();
        for (key, item) in items {
            let Content::Stroke(s) = &item.content else { continue };
            let arc = pool.remove(key).unwrap_or_else(|| Arc::new(to_item(s)));
            let id = scene.push(arc.clone());
            index.insert(key.clone(), id);
            next.insert(key.clone(), arc);
        }
        self.scene = scene;
        self.index = index;
        self.pool = next;
        self.built = Some(items.iter().map(|(k, _)| k.clone()).collect());
    }
}

fn to_item(s: &nb_model::Stroke) -> InkItem {
    let nib = s.tool.nib();
    let alpha = nib.alpha();
    if !s.dash.is_solid() {
        let width = s.width * 0.9;
        let pts = crate::linestyle::dashed(&crate::stroke_line(s), width, s.dash, s.dash_scale);
        return InkItem::new(
            Geom::Line { closed: false },
            pts,
            f64::from(width as f32),
            s.color,
            alpha,
        );
    }
    match &s.interp {
        Some(Interp { shape, show: true }) => {
            let closed = shape.closed();
            let pts: Vec<Point> = shape.outline();
            InkItem::new(
                Geom::Line { closed },
                pts,
                f64::from((s.width * 0.9) as f32),
                s.color,
                alpha,
            )
        }
        _ => InkItem::new(Geom::Nib(nib), s.points.clone(), s.width, s.color, alpha),
    }
}

#[uniffi::export]
impl PageDoc {
    /// Display list of the ink in the page rectangle (x0, y0)–(x1, y1) at `scale` screen pixels
    /// per page unit, in drawing order, leaving out the strokes named in `exclude` (keys as
    /// returned by `layout`: ink being erased or moved, which the UI draws itself). Fills are
    /// `GeometryKind::Fill`, shapes and far-away ink `GeometryKind::Line`; `key` is empty.
    pub fn ink_tile(&self, x0: f64, y0: f64, x1: f64, y1: f64, scale: f64, exclude: Vec<String>) -> Vec<RenderItem> {
        let mut st = self.state.lock().unwrap();
        let st = &mut *st;
        let stale = st.tiles.built.as_ref() != Some(&st.tiles.current);
        if stale {
            let items: Vec<(String, &nb_model::Item)> = st
                .doc
                .page()
                .drawing_order()
                .into_iter()
                .map(|it| (item_key(it), it))
                .collect();
            st.tiles.rebuild(&items);
        }
        let skip: Vec<u32> = exclude.iter().filter_map(|k| st.tiles.index.get(k).copied()).collect();
        let view = Rect::new(x0.min(x1), y0.min(y1), x0.max(x1), y0.max(y1));
        let scale = if scale > 0.0 { scale } else { 1.0 };
        let list = st.tiles.scene.tile_with(view, scale, |i| skip.contains(&i));
        list.ops
            .into_iter()
            .map(|op| match op {
                DrawOp::Fill { color, alpha, coords } => RenderItem {
                    key: String::new(),
                    kind: GeometryKind::Fill,
                    closed: true,
                    color,
                    alpha,
                    width: 0.0,
                    coords,
                },
                DrawOp::Stroke {
                    color,
                    alpha,
                    width,
                    closed,
                    coords,
                } => RenderItem {
                    key: String::new(),
                    kind: GeometryKind::Line,
                    closed,
                    color,
                    alpha,
                    width,
                    coords,
                },
            })
            .collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::InkTool;

    fn draw(doc: &PageDoc, x: f64, y: f64) {
        doc.begin_stroke(InkTool::Pen, 0x1d1d1f, 3.0, x, y, 0.5);
        for k in 1..30 {
            doc.add_point(x + k as f64 * 2.0, y + (k as f64 * 0.3).sin() * 6.0, 0.6);
        }
        doc.end_stroke(1.0, false);
    }

    #[test]
    fn tiles_follow_the_page() {
        let doc = PageDoc::new_in_memory();
        draw(&doc, 10.0, 10.0);
        draw(&doc, 500.0, 500.0);
        let keys = doc.layout();
        assert_eq!(keys.len(), 2);
        let all = doc.ink_tile(0.0, 0.0, 800.0, 800.0, 1.0, vec![]);
        assert_eq!(all.len(), 2);
        assert!(all
            .iter()
            .all(|i| matches!(i.kind, GeometryKind::Fill) && i.coords.len() > 20));
        // Only the stroke in the rectangle; the other one is skipped by `exclude`.
        assert_eq!(doc.ink_tile(0.0, 0.0, 200.0, 200.0, 1.0, vec![]).len(), 1);
        assert_eq!(
            doc.ink_tile(0.0, 0.0, 800.0, 800.0, 1.0, vec![keys[0].clone()]).len(),
            1
        );
        // The same geometry as the plain path (`geometry`) at full zoom.
        let plain = doc.geometry(keys[0].clone()).unwrap();
        let tile = doc.ink_tile(0.0, 0.0, 200.0, 200.0, 2.0, vec![]);
        assert_eq!(tile[0].coords.len(), plain.coords.len());
        assert_eq!(tile[0].alpha, plain.alpha);
        // A stroke drawn later shows up after `layout`; an undone one disappears.
        draw(&doc, 20.0, 100.0);
        doc.layout();
        assert_eq!(doc.ink_tile(0.0, 0.0, 800.0, 800.0, 1.0, vec![]).len(), 3);
        doc.undo();
        doc.layout();
        assert_eq!(doc.ink_tile(0.0, 0.0, 800.0, 800.0, 1.0, vec![]).len(), 2);
    }

    #[test]
    fn tidied_shapes_are_lines() {
        let doc = PageDoc::new_in_memory();
        doc.begin_stroke(InkTool::Pen, 0, 3.0, 100.0, 100.0, 0.5);
        for i in 1..=60 {
            let a = i as f64 / 60.0 * std::f64::consts::TAU;
            doc.add_point(100.0 + 50.0 * a.cos(), 100.0 + 50.0 * a.sin(), 0.6);
        }
        doc.snap_current();
        doc.end_stroke(1.0, false);
        doc.layout();
        let t = doc.ink_tile(0.0, 0.0, 300.0, 300.0, 1.0, vec![]);
        assert_eq!(t.len(), 1);
        assert!(matches!(t[0].kind, GeometryKind::Line));
        let plain = doc.geometry(doc.layout()[0].clone()).unwrap();
        assert_eq!(t[0].closed, plain.closed);
        assert!((t[0].width - plain.width).abs() < 1e-6);
    }

    /// A page with thousands of strokes: building the scene and a 512 px tile stays cheap, and
    /// a tile after one more stroke reuses the geometry of the others. Budgets are loose in
    /// debug builds; the figures are printed (`cargo test --release -p nb-ffi dense -- --nocapture`).
    #[test]
    fn dense_page_tiles_are_cheap() {
        let doc = PageDoc::new_in_memory();
        for i in 0..3000 {
            draw(&doc, (i % 60) as f64 * 40.0, (i / 60) as f64 * 40.0);
        }
        doc.layout();
        let t = std::time::Instant::now();
        let first = doc.ink_tile(0.0, 0.0, 256.0, 256.0, 2.0, vec![]);
        let cold = t.elapsed().as_secs_f64() * 1e3;
        let t = std::time::Instant::now();
        let again = doc.ink_tile(256.0, 256.0, 512.0, 512.0, 2.0, vec![]);
        let warm = t.elapsed().as_secs_f64() * 1e3;
        draw(&doc, 5.0, 5.0);
        doc.layout();
        let t = std::time::Instant::now();
        let after = doc.ink_tile(0.0, 0.0, 256.0, 256.0, 2.0, vec![]);
        let one_more = t.elapsed().as_secs_f64() * 1e3;
        eprintln!("3000 strokes: first tile (builds scene) {cold:.1} ms, next tile {warm:.2} ms, tile after one more stroke {one_more:.1} ms");
        assert!(!first.is_empty() && !again.is_empty() && after.len() == first.len() + 1);
        let budget = if cfg!(debug_assertions) { 3000.0 } else { 150.0 };
        assert!(cold < budget && one_more < budget);
    }
}
