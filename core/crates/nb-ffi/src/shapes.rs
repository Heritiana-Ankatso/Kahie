//! The shape tool: figures drawn by a drag (segments, arrows, triangles, rectangles, squares,
//! regular polygons, circles, ellipses, Bézier curves; parabolas and hyperbolas with the
//! `advanced-shapes` feature) or point by point (free polygons, polylines), then edited by
//! dragging their handles or typing a value.
//!
//! A figure is stored as a stroke whose ink is its outline and whose interpretation is the
//! figure (`Shape::Figure`), so older versions of the app show the outline as ink. Unlike
//! handwriting, a figure's ink is rewritten when it is edited (see `CrdtPage::write_update`).
//! Geometry lives in `nb_recog::figure`.

use crate::{new_id, render_stroke, GeometryKind, InkTool, PageDoc, RenderItem, State};
use nb_ink::Point;
use nb_model::{Content, Interp, Item, Op, Stroke, IDENTITY};
use nb_recog::figure::{self, Figure, Guide, HandleKind};
use nb_recog::snap::{grid_step, key_points, SnapKind, Snapper};
use nb_recog::Shape;

/// One tool of the shape picker.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct ShapeKind {
    /// `segment`, `arrow`, `triangle`, `square`, `polygon`, `free_polygon`, `circle`, …
    pub key: String,
    /// Part of the advanced shapes (conics beyond the circle and the ellipse).
    pub advanced: bool,
    /// Drawn point by point (tap each corner) rather than by one drag.
    pub by_points: bool,
}

/// The shape tools this build has, in the order of the picker. Advanced kinds are listed
/// only when this build has them (`advanced-shapes`); the app shows them when the user has
/// turned them on.
#[uniffi::export]
pub fn shape_kinds() -> Vec<ShapeKind> {
    figure::kinds()
        .into_iter()
        .map(|(key, advanced)| ShapeKind {
            key: key.to_string(),
            advanced,
            by_points: Figure::by_points(key),
        })
        .collect()
}

/// A point of a figure that can be dragged.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct FigureHandle {
    pub x: f32,
    pub y: f32,
    /// `vertex`, `centre`, `size` or `control` (how the app draws it).
    pub kind: String,
}

/// One measure of a figure, in centimetres, square centimetres, degrees or a count.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct FigureValue {
    /// `length`, `angle`, `side_a`, `radius`, `area`, … (the app names it).
    pub key: String,
    pub value: f64,
    /// `cm`, `cm2`, `deg`, `count` or empty.
    pub unit: String,
    /// Whether `set_figure_value` takes it.
    pub editable: bool,
}

/// A construction point or dashed line shown while a figure is edited: vertex names, foci,
/// directrices, asymptotes. `line` false: a point at (x0, y0).
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct FigureGuide {
    pub line: bool,
    pub x0: f32,
    pub y0: f32,
    pub x1: f32,
    pub y1: f32,
    pub label: String,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct FigureInfo {
    /// The tool kind that draws it (one of `shape_kinds`).
    pub kind: String,
    pub values: Vec<FigureValue>,
    /// Equation in the figure's own axes, or empty.
    pub equation: String,
    pub guides: Vec<FigureGuide>,
}

/// A figure as the app shows it while it is drawn or edited.
#[derive(uniffi::Record, Clone, Debug)]
pub struct FigureView {
    pub item: RenderItem,
    pub handles: Vec<FigureHandle>,
    pub info: FigureInfo,
}

fn info_of(f: &Figure, advanced: bool) -> FigureInfo {
    let i = f.info(advanced);
    FigureInfo {
        kind: f.kind().to_string(),
        values: i
            .values
            .into_iter()
            .map(|v| FigureValue {
                key: v.key.to_string(),
                value: v.value,
                unit: v.unit.name().to_string(),
                editable: v.editable,
            })
            .collect(),
        equation: i.equation,
        guides: i
            .guides
            .into_iter()
            .map(|g| match g {
                Guide::Point { p, label } => FigureGuide {
                    line: false,
                    x0: p.x as f32,
                    y0: p.y as f32,
                    x1: p.x as f32,
                    y1: p.y as f32,
                    label,
                },
                Guide::Line { a, b, label } => FigureGuide {
                    line: true,
                    x0: a.x as f32,
                    y0: a.y as f32,
                    x1: b.x as f32,
                    y1: b.y as f32,
                    label,
                },
            })
            .collect(),
    }
}

pub(crate) fn stroke_of(
    f: Figure,
    tool: nb_model::Tool,
    color: u32,
    width: f64,
    dash: nb_model::Dash,
    dash_scale: nb_model::DashScale,
) -> Stroke {
    let shape = Shape::Figure(f);
    Stroke {
        tool,
        color,
        width,
        dash,
        dash_scale,
        // The ink is the outline (pieces one after the other), for versions that only know ink.
        points: shape.points(),
        interp: Some(Interp { shape, show: true }),
        frame: IDENTITY,
    }
}

pub(crate) fn view_of(key: &str, s: &Stroke, advanced: bool) -> Option<FigureView> {
    let f = s.interp.as_ref()?.shape.figure()?;
    let mut item = render_stroke(key.to_string(), s);
    item.kind = GeometryKind::Line;
    Some(FigureView {
        item,
        handles: f
            .handles()
            .into_iter()
            .map(|h| FigureHandle {
                x: h.p.x as f32,
                y: h.p.y as f32,
                kind: h.kind.name().to_string(),
            })
            .collect(),
        info: info_of(f, advanced),
    })
}

/// The figure of a stroke on the page, with the stroke.
pub(crate) fn figure_item<'a>(st: &'a State, id: &str) -> Option<(usize, &'a Stroke, &'a Figure)> {
    let page = st.doc.page();
    let i = page.items.iter().position(|it| it.id == id)?;
    match &page.items[i].content {
        Content::Stroke(s) => {
            let f = s.interp.as_ref().filter(|i| i.show)?.shape.figure()?;
            Some((i, s, f))
        }
        _ => None,
    }
}

/// Snapping for the shape tool: other shapes' key points (not those of `skip`), the page
/// grid, and 15° steps for sides.
pub(crate) fn snapper(st: &State, skip: Option<&str>, radius: f64) -> Snapper {
    let page = st.doc.page();
    let points = page
        .items
        .iter()
        .filter(|it| !page.is_hidden(&it.id) && Some(it.id.as_str()) != skip)
        .filter_map(|it| match &it.content {
            Content::Stroke(Stroke {
                interp: Some(Interp { shape, show: true }),
                ..
            }) => Some(key_points(shape)),
            _ => None,
        })
        .flatten()
        .collect();
    Snapper::new(grid_step(st.doc.template()), points, radius.max(1.0))
}

/// `p` snapped to a key point or the grid, else turned around `from` onto a 15° step.
fn snap_point(sn: &Snapper, p: Point, from: Option<Point>) -> Point {
    match sn.point(p) {
        (q, SnapKind::Point | SnapKind::Grid) => q,
        (_, SnapKind::None) => from.map_or(p, |a| sn.angle(a, p)),
    }
}

/// Kinds whose drag end turns onto 15° steps around its start (a side or a radius).
fn angled(kind: &str) -> bool {
    matches!(
        kind,
        "segment" | "arrow" | "double_arrow" | "polygon" | "circle" | "bezier" | "quadratic"
    )
}

/// The drag a→b of the shape tool, snapped.
fn snapped_drag(st: &State, kind: &str, a: Point, b: Point, snap: bool, radius: f64) -> (Point, Point) {
    if !snap {
        return (a, b);
    }
    let sn = snapper(st, None, radius);
    let a = snap_point(&sn, a, None);
    let b = snap_point(&sn, b, angled(kind).then_some(a));
    (a, b)
}

/// Points of a free polygon or polyline (x0, y0, x1, y1, …), each snapped, sides on 15° steps.
fn snapped_points(st: &State, xy: &[f64], snap: bool, radius: f64) -> Vec<Point> {
    let sn = snap.then(|| snapper(st, None, radius));
    let mut out: Vec<Point> = vec![];
    for c in xy.chunks_exact(2) {
        let p = Point::xy(c[0], c[1]);
        let p = match &sn {
            Some(sn) => snap_point(sn, p, out.last().copied()),
            None => p,
        };
        out.push(p);
    }
    out
}

/// Which handle the dragged one turns around when it snaps to an angle: the other end of a
/// segment, the previous corner of a polygon.
fn pivot(f: &Figure, i: usize) -> Option<Point> {
    if matches!(f, Figure::Graph(_)) {
        return None;
    }
    let hs = f.handles();
    if hs.get(i)?.kind != HandleKind::Vertex {
        return None;
    }
    let vs: Vec<usize> = (0..hs.len()).filter(|&k| hs[k].kind == HandleKind::Vertex).collect();
    let at = vs.iter().position(|&k| k == i)?;
    if vs.len() < 2 {
        return None;
    }
    let prev = if at == 0 { vs[vs.len() - 1] } else { vs[at - 1] };
    Some(hs[prev].p)
}

/// The figure `f` with handle `i` dragged to (x, y), snapped; None when it would collapse.
fn dragged(st: &State, id: &str, f: &Figure, i: usize, q: Point, snap: Option<f64>) -> Option<Figure> {
    let mut q = q;
    // A graph's edge handles bend the edge: they do not snap.
    let graph_edge = matches!(f, Figure::Graph(g) if i >= g.vertices.len());
    if let (Some(radius), false) = (snap, graph_edge) {
        let sn = snapper(st, Some(id), radius);
        q = snap_point(&sn, q, pivot(f, i));
    }
    let mut g = f.clone();
    g.drag(i, q).then_some(g)
}

#[uniffi::export]
impl PageDoc {
    /// The figure the shape tool `kind` draws for a drag from (ax, ay) to (bx, by), not yet
    /// added: for drawing it under the pen with its measures. `sides` is used by `polygon`.
    /// With `snap`, the ends snap to other shapes' corners and the grid within `snap_radius`,
    /// and sides turn to multiples of 15°. `advanced` adds the conics' foci and equations.
    #[allow(clippy::too_many_arguments)]
    pub fn shape_preview(
        &self,
        kind: String,
        ax: f64,
        ay: f64,
        bx: f64,
        by: f64,
        sides: u32,
        snap: bool,
        snap_radius: f64,
        advanced: bool,
        color: u32,
        width: f64,
    ) -> Option<FigureView> {
        let st = self.state.lock().unwrap();
        let (a, b) = snapped_drag(&st, &kind, Point::xy(ax, ay), Point::xy(bx, by), snap, snap_radius);
        let f = Figure::from_drag(&kind, a, b, sides)?;
        view_of(
            "shape-preview",
            &stroke_of(f, nb_model::Tool::Pen, color, width, st.line_style, st.line_scale),
            advanced,
        )
    }

    /// Add the figure of `shape_preview` to the page (one undo step); returns its id.
    #[allow(clippy::too_many_arguments)]
    pub fn add_shape(
        &self,
        kind: String,
        ax: f64,
        ay: f64,
        bx: f64,
        by: f64,
        sides: u32,
        snap: bool,
        snap_radius: f64,
        tool: InkTool,
        color: u32,
        width: f64,
    ) -> Option<String> {
        let mut st = self.state.lock().unwrap();
        let (a, b) = snapped_drag(&st, &kind, Point::xy(ax, ay), Point::xy(bx, by), snap, snap_radius);
        let f = Figure::from_drag(&kind, a, b, sides)?;
        add(&mut st, f, tool, color, width)
    }

    /// The free polygon or polyline (`kind` `free_polygon` or `polyline`) through the points
    /// placed so far, `xy` = x0, y0, x1, y1, … (the last one may follow the pen), not yet
    /// added. Snapping as in `shape_preview`, each side turning around the point before it.
    /// A polygon of two points shows as its first side.
    #[allow(clippy::too_many_arguments)]
    pub fn shape_preview_points(
        &self,
        kind: String,
        xy: Vec<f64>,
        snap: bool,
        snap_radius: f64,
        advanced: bool,
        color: u32,
        width: f64,
    ) -> Option<FigureView> {
        let st = self.state.lock().unwrap();
        let pts = snapped_points(&st, &xy, snap, snap_radius);
        let f = Figure::from_points(&kind, &pts).or_else(|| Figure::from_points("polyline", &pts))?;
        view_of(
            "shape-preview",
            &stroke_of(f, nb_model::Tool::Pen, color, width, st.line_style, st.line_scale),
            advanced,
        )
    }

    /// Add the free polygon or polyline through `xy` (see `shape_preview_points`); returns
    /// its id, or nothing with too few distinct points.
    #[allow(clippy::too_many_arguments)]
    pub fn add_shape_points(
        &self,
        kind: String,
        xy: Vec<f64>,
        snap: bool,
        snap_radius: f64,
        tool: InkTool,
        color: u32,
        width: f64,
    ) -> Option<String> {
        let mut st = self.state.lock().unwrap();
        let pts = snapped_points(&st, &xy, snap, snap_radius);
        let f = Figure::from_points(&kind, &pts)?;
        add(&mut st, f, tool, color, width)
    }

    /// The point (x, y) where the next corner of a free polygon or polyline goes, snapped as
    /// the corner would be after `xy` (the corners placed so far).
    pub fn shape_snap_point(&self, xy: Vec<f64>, x: f64, y: f64, snap_radius: f64) -> Vec<f32> {
        let st = self.state.lock().unwrap();
        let mut all = xy;
        all.extend([x, y]);
        let pts = snapped_points(&st, &all, true, snap_radius);
        pts.last().map(|p| vec![p.x as f32, p.y as f32]).unwrap_or_default()
    }

    /// The topmost drawn figure whose outline passes within `radius` of (x, y), on a shown,
    /// unlocked layer.
    pub fn figure_at(&self, x: f64, y: f64, radius: f64) -> Option<String> {
        let st = self.state.lock().unwrap();
        let page = st.doc.page();
        let p = Point::xy(x, y);
        page.drawing_order().into_iter().rev().find_map(|it| match &it.content {
            Content::Stroke(s) if page.is_editable(&it.id) => {
                let shape = &s.interp.as_ref().filter(|i| i.show)?.shape;
                shape.figure()?;
                nb_ink::hit_polyline(&shape.outline(), p, radius.max(0.0) + s.width / 2.0).then(|| it.id.clone())
            }
            _ => None,
        })
    }

    /// The figure `id` with its handles and measures, or nothing when it is not a drawn figure.
    pub fn figure_view(&self, id: String, advanced: bool) -> Option<FigureView> {
        let st = self.state.lock().unwrap();
        let (i, s, _) = figure_item(&st, &id)?;
        view_of(&crate::item_key(&st.doc.page().items[i]), s, advanced)
    }

    /// While handle `handle` of figure `id` is dragged to (x, y): the figure as it would be,
    /// not yet changed on the page. Snapping as in `shape_preview` (the figure's own corners
    /// are not targets). Nothing when the figure would collapse.
    #[allow(clippy::too_many_arguments)]
    pub fn figure_drag(
        &self,
        id: String,
        handle: u32,
        x: f64,
        y: f64,
        snap: bool,
        snap_radius: f64,
        advanced: bool,
    ) -> Option<FigureView> {
        let st = self.state.lock().unwrap();
        let (_, s, f) = figure_item(&st, &id)?;
        let g = dragged(
            &st,
            &id,
            f,
            handle as usize,
            Point::xy(x, y),
            snap.then_some(snap_radius),
        )?;
        view_of(
            "shape-preview",
            &stroke_of(g, s.tool, s.color, s.width, s.dash, s.dash_scale),
            advanced,
        )
    }

    /// Drop handle `handle` of figure `id` at (x, y): the figure changes (one undo step).
    /// Returns false when it would collapse.
    #[allow(clippy::too_many_arguments)]
    pub fn figure_drop(&self, id: String, handle: u32, x: f64, y: f64, snap: bool, snap_radius: f64) -> bool {
        let mut st = self.state.lock().unwrap();
        let Some((_, s, f)) = figure_item(&st, &id) else {
            return false;
        };
        let Some(g) = dragged(
            &st,
            &id,
            f,
            handle as usize,
            Point::xy(x, y),
            snap.then_some(snap_radius),
        ) else {
            return false;
        };
        let s = stroke_of(g, s.tool, s.color, s.width, s.dash, s.dash_scale);
        replace(&mut st, &id, s)
    }

    /// Measures, construction guides and equation of figure `id`.
    pub fn figure_info(&self, id: String, advanced: bool) -> Option<FigureInfo> {
        let st = self.state.lock().unwrap();
        let (_, _, f) = figure_item(&st, &id)?;
        Some(info_of(f, advanced))
    }

    /// Type a measure of figure `id` (key from `figure_info`, an editable one; lengths in cm,
    /// angles in degrees). One undo step; false when the value is not accepted.
    pub fn set_figure_value(&self, id: String, key: String, value: f64) -> bool {
        let mut st = self.state.lock().unwrap();
        let Some((_, s, f)) = figure_item(&st, &id) else {
            return false;
        };
        let mut g = f.clone();
        if !value.is_finite() || !g.set_value(&key, value) {
            return false;
        }
        let s = stroke_of(g, s.tool, s.color, s.width, s.dash, s.dash_scale);
        replace(&mut st, &id, s)
    }
}

pub(crate) fn add(st: &mut State, f: Figure, tool: InkTool, color: u32, width: f64) -> Option<String> {
    st.seq += 1;
    let id = new_id(st.seq);
    let item = Item {
        id: id.clone(),
        content: Content::Stroke(stroke_of(f, tool.model(), color, width, st.line_style, st.line_scale)),
    };
    let op = Op::add(st.doc.page(), vec![item]);
    st.commit(op).then_some(id)
}

pub(crate) fn replace(st: &mut State, id: &str, s: Stroke) -> bool {
    let item = Item {
        id: id.to_string(),
        content: Content::Stroke(s),
    };
    let op = Op::update(st.doc.page(), vec![item]);
    st.commit(op)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn cm(v: f64) -> f64 {
        v * figure::UNITS_PER_CM
    }

    fn value(info: &FigureInfo, key: &str) -> f64 {
        info.values.iter().find(|v| v.key == key).map(|v| v.value).unwrap()
    }

    #[test]
    fn kinds_have_the_basic_shapes() {
        let keys: Vec<String> = shape_kinds().into_iter().map(|k| k.key).collect();
        for k in [
            "segment",
            "arrow",
            "triangle",
            "square",
            "polygon",
            "free_polygon",
            "polyline",
            "circle",
            "ellipse",
            "bezier",
        ] {
            assert!(keys.iter().any(|x| x == k), "{k} missing");
        }
        assert!(shape_kinds().iter().any(|k| k.key == "polyline" && k.by_points));
    }

    #[test]
    fn triangle_is_added_and_its_vertex_dragged() {
        let doc = PageDoc::new_in_memory();
        let id = doc
            .add_shape(
                "triangle".into(),
                100.0,
                300.0,
                300.0,
                100.0,
                0,
                false,
                0.0,
                InkTool::Pen,
                0,
                2.0,
            )
            .unwrap();
        let v = doc.figure_view(id.clone(), false).unwrap();
        assert_eq!(v.handles.len(), 3);
        assert_eq!(v.info.kind, "triangle");
        // Drag C (the top) to the right; the stored stroke keeps its id and follows.
        assert!(doc.figure_drop(id.clone(), 2, 300.0, 100.0, false, 0.0));
        let v = doc.figure_view(id.clone(), false).unwrap();
        assert!((v.handles[2].x - 300.0).abs() < 1e-3);
        assert!((value(&v.info, "angle_b") - 90.0).abs() < 1e-6);
        // Undo puts the vertex back.
        assert!(doc.undo());
        let v = doc.figure_view(id, false).unwrap();
        assert!((v.handles[2].x - 200.0).abs() < 1e-3);
    }

    #[test]
    fn typed_radius_changes_the_circle() {
        let doc = PageDoc::new_in_memory();
        let id = doc
            .add_shape(
                "circle".into(),
                300.0,
                300.0,
                350.0,
                300.0,
                0,
                false,
                0.0,
                InkTool::Pen,
                0,
                2.0,
            )
            .unwrap();
        assert!(doc.set_figure_value(id.clone(), "radius".into(), 3.0));
        let i = doc.figure_info(id.clone(), false).unwrap();
        assert!((value(&i, "radius") - 3.0).abs() < 1e-9);
        assert!(!doc.set_figure_value(id, "radius".into(), f64::NAN));
    }

    #[test]
    fn drags_snap_to_other_corners_and_angles() {
        let doc = PageDoc::new_in_memory();
        doc.add_shape(
            "square".into(),
            100.0,
            100.0,
            200.0,
            200.0,
            0,
            false,
            0.0,
            InkTool::Pen,
            0,
            2.0,
        )
        .unwrap();
        // A segment started near the square's corner (200, 100) starts on it.
        let v = doc
            .shape_preview("segment".into(), 203.0, 98.0, 400.0, 103.0, 0, true, 8.0, false, 0, 2.0)
            .unwrap();
        assert!((v.handles[0].x - 200.0).abs() < 1e-3 && (v.handles[0].y - 100.0).abs() < 1e-3);
        // …and its end turns to the horizontal.
        assert!((v.handles[1].y - 100.0).abs() < 1e-3, "{:?}", v.handles[1]);
    }

    #[test]
    fn polyline_point_by_point() {
        let doc = PageDoc::new_in_memory();
        let xy = vec![100.0, 100.0, 200.0, 100.0, 200.0, 200.0, 300.0, 250.0];
        let v = doc
            .shape_preview_points("free_polygon".into(), xy[..4].to_vec(), false, 0.0, false, 0, 2.0)
            .unwrap();
        assert_eq!(v.handles.len(), 2, "two points show as the first side");
        let id = doc
            .add_shape_points("polyline".into(), xy.clone(), false, 0.0, InkTool::Pen, 0, 2.0)
            .unwrap();
        let v = doc.figure_view(id.clone(), false).unwrap();
        assert_eq!(v.handles.len(), 4);
        assert!(!v.item.closed);
        assert_eq!(v.info.kind, "polyline");
        assert!(doc
            .add_shape_points(
                "free_polygon".into(),
                xy[..4].to_vec(),
                false,
                0.0,
                InkTool::Pen,
                0,
                2.0
            )
            .is_none());
        assert_eq!(doc.figure_at(150.0, 101.0, 4.0), Some(id));
    }

    #[test]
    fn figures_survive_reopening() {
        let dir = std::env::temp_dir().join(format!("kahie-shapes-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("p.kahie").to_string_lossy().to_string();
        let id = {
            let doc = PageDoc::open(path.clone()).unwrap();
            let id = doc
                .add_shape(
                    "rectangle".into(),
                    100.0,
                    100.0,
                    300.0,
                    200.0,
                    0,
                    false,
                    0.0,
                    InkTool::Pen,
                    0,
                    2.0,
                )
                .unwrap();
            assert!(doc.set_figure_value(id.clone(), "width".into(), 4.0));
            id
        };
        let doc = PageDoc::open(path).unwrap();
        let i = doc.figure_info(id, false).unwrap();
        assert!((value(&i, "width") - 4.0).abs() < 1e-6);
        assert!((value(&i, "height") - 100.0 / figure::UNITS_PER_CM).abs() < 1e-3);
        let _ = std::fs::remove_dir_all(&dir);
        let _ = cm(1.0);
    }

    #[cfg(feature = "advanced-shapes")]
    #[test]
    fn hyperbola_branches_render_apart() {
        let doc = PageDoc::new_in_memory();
        let id = doc
            .add_shape(
                "hyperbola".into(),
                400.0,
                400.0,
                460.0,
                440.0,
                0,
                false,
                0.0,
                InkTool::Pen,
                0,
                2.0,
            )
            .unwrap();
        let v = doc.figure_view(id.clone(), true).unwrap();
        assert!(v.item.coords.iter().any(|c| c.is_nan()), "pen-up between the branches");
        assert!(!v.info.equation.is_empty());
        let tile = doc.ink_tile(0.0, 0.0, 800.0, 800.0, 1.0, vec![]);
        assert!(tile.iter().any(|r| r.coords.iter().any(|c| c.is_nan())));
        assert!(doc.figure_info(id, false).unwrap().equation.is_empty());
    }
}
