//! Drawing aids: shape tidying modes (E2.8), snapping (E2.9) and virtual instruments (E2.10).
//!
//! Geometry lives in `nb_recog::{snap, instruments}`; this module keeps the page state (the
//! instrument lying on the page) and turns pen strokes into tidied, snapped or guided ink.
//! Raw ink is always kept (ADR-0003): a tidied shape is an interpretation shown in place of
//! the ink, and can be switched back to the original at any time.

use crate::{new_id, Current, PageDoc, State};
use nb_ink::Point;
use nb_model::{Content, Interp, Item, Op, Stroke, IDENTITY};
use nb_recog::instruments::Instrument;
use nb_recog::snap::{grid_step, key_points, Circle, Snapper};
use nb_recog::{recognize, Shape};

/// How hand-drawn shapes are tidied when the pen is lifted.
#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum TidyMode {
    /// Ink stays as drawn (holding the pen still at the end still tidies that stroke).
    Free,
    /// A recognised shape is kept as a suggestion; `set_shapes_shown` accepts it.
    Suggest,
    /// Recognised shapes replace the ink at once.
    Auto,
    /// Like `Auto`, but strokes become editable figures (segments, polygons and polylines
    /// with turns snapped to 15°, circles, ellipses, curves, points) with draggable points.
    /// Needs the `tidy-maths` feature ([`tidy_maths_available`]); without it, works as `Auto`.
    Maths,
}

/// Whether this build has the tidy maths mode (the `tidy-maths` feature).
#[uniffi::export]
pub fn tidy_maths_available() -> bool {
    cfg!(feature = "tidy-maths")
}

#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum InstrumentKind {
    Ruler,
    Compass,
    Protractor,
    /// Set square with two equal legs (45°-45°-90°); `size` is the length of a leg.
    SquareIsosceles,
    /// Set square 30°-60°-90°; `size` is the length of the long leg (the other is `size / √3`).
    SquareThirtySixty,
}

/// An instrument on the page. `x`, `y`: ruler zero / compass or protractor centre; `angle`
/// in radians (page coordinates); `size`: ruler length, compass opening or protractor radius.
#[derive(uniffi::Record, Clone, Copy, Debug, PartialEq)]
pub struct InstrumentSpec {
    pub kind: InstrumentKind,
    pub x: f64,
    pub y: f64,
    pub angle: f64,
    pub size: f64,
    /// How close (page units) a stroke must start to the instrument to follow it.
    pub capture: f64,
}

impl InstrumentSpec {
    pub(crate) fn instrument(&self) -> Instrument {
        let size = self.size.max(1.0);
        match self.kind {
            InstrumentKind::Ruler => Instrument::Ruler {
                x: self.x,
                y: self.y,
                angle: self.angle,
                length: size,
            },
            InstrumentKind::Compass => Instrument::Compass {
                cx: self.x,
                cy: self.y,
                r: size,
            },
            InstrumentKind::Protractor => Instrument::Protractor {
                cx: self.x,
                cy: self.y,
                angle: self.angle,
                r: size,
            },
            InstrumentKind::SquareIsosceles | InstrumentKind::SquareThirtySixty => Instrument::SetSquare {
                x: self.x,
                y: self.y,
                angle: self.angle,
                size,
                sixty: self.kind == InstrumentKind::SquareThirtySixty,
            },
        }
    }
}

/// Tidied shapes on shown layers, for snapping (E2.9, E2.11: hidden objects are not targets).
fn shown_shapes(st: &State) -> impl Iterator<Item = &Shape> {
    let page = st.doc.page();
    page.items
        .iter()
        .filter(|it| !page.is_hidden(&it.id))
        .filter_map(|it| match &it.content {
            Content::Stroke(Stroke {
                interp: Some(Interp { shape, show: true }),
                ..
            }) => Some(shape),
            _ => None,
        })
}

/// Key points of the tidied shapes on the page, for snapping.
fn page_key_points(st: &State) -> Vec<Point> {
    shown_shapes(st).flat_map(key_points).collect()
}

/// The page's tidied circles and line segments, for tangent snapping.
fn page_tangent_targets(st: &State) -> (Vec<Circle>, Vec<(Point, Point)>) {
    let circles = shown_shapes(st).filter_map(Circle::of).collect();
    let lines = shown_shapes(st)
        .filter_map(|s| match s {
            Shape::Line { a, b } => Some((*a, *b)),
            _ => None,
        })
        .collect();
    (circles, lines)
}

impl State {
    /// Guide for a stroke starting at `p`, if it starts on the instrument.
    pub(crate) fn guide_for(&self, p: Point) -> Option<nb_recog::instruments::Guide> {
        let spec = self.instrument?;
        let inst = spec.instrument();
        inst.captures(p, spec.capture.max(1.0)).then(|| inst.guide(p))
    }
}

/// Move an instrument so that it is on the page again: if it lies (almost) outside the
/// visible area `x`, `y`, `w`, `h` (page units), put its centre in the middle of that area.
/// Otherwise it is returned as it is. For showing the instrument where the user left it when
/// they turn to a page of another size.
#[uniffi::export]
pub fn keep_instrument_in_view(spec: InstrumentSpec, x: f64, y: f64, w: f64, h: f64) -> InstrumentSpec {
    let (x0, y0, x1, y1) = spec.instrument().bounds();
    // At least a fifth of the instrument (or 60 units) must be in view to count as there.
    let ox = (x1.min(x + w) - x0.max(x)).max(0.0);
    let oy = (y1.min(y + h) - y0.max(y)).max(0.0);
    let need_x = ((x1 - x0) / 5.0).min(60.0);
    let need_y = ((y1 - y0) / 5.0).min(60.0);
    if w <= 0.0 || h <= 0.0 || (ox >= need_x && oy >= need_y) {
        return spec;
    }
    let (dx, dy) = (x + w / 2.0 - (x0 + x1) / 2.0, y + h / 2.0 - (y0 + y1) / 2.0);
    InstrumentSpec {
        x: spec.x + dx,
        y: spec.y + dy,
        ..spec
    }
}

#[uniffi::export]
impl PageDoc {
    /// Put an instrument on the page (replacing any other), or take it away with `None`.
    /// Not saved: instruments belong to this view.
    pub fn set_instrument(&self, spec: Option<InstrumentSpec>) {
        self.state.lock().unwrap().instrument = spec;
    }

    pub fn instrument(&self) -> Option<InstrumentSpec> {
        self.state.lock().unwrap().instrument
    }

    /// The instrument's reading for the pen at (x, y): cm along the ruler, compass angle or
    /// protractor angle in degrees. 0 without an instrument.
    pub fn instrument_reading(&self, x: f64, y: f64) -> f64 {
        self.state
            .lock()
            .unwrap()
            .instrument
            .map(|s| s.instrument().reading(Point::xy(x, y)))
            .unwrap_or(0.0)
    }

    /// Whether the stroke being drawn follows the instrument.
    pub fn stroke_guided(&self) -> bool {
        self.state
            .lock()
            .unwrap()
            .current
            .as_ref()
            .is_some_and(|c| c.guide.is_some())
    }

    /// First point of the stroke being drawn (x, y), after any instrument moved it.
    pub fn stroke_start(&self) -> Vec<f32> {
        let st = self.state.lock().unwrap();
        st.current
            .as_ref()
            .and_then(|c| c.points.first())
            .map(|p| vec![p.x as f32, p.y as f32])
            .unwrap_or_default()
    }

    /// Commit the current stroke, tidied according to `mode`. With `snap`, a tidied shape's
    /// corners, ends and centre snap to other shapes' key points and to the page grid within
    /// `snap_radius`, and lines turn to multiples of 15° when close. Strokes drawn along an
    /// instrument are never reinterpreted. Returns the stroke's id when it holds a suggestion
    /// (mode `Suggest`), for the UI to offer "Tidy".
    pub fn end_stroke_tidy(&self, view_scale: f64, mode: TidyMode, snap: bool, snap_radius: f64) -> Option<String> {
        let mut st = self.state.lock().unwrap();
        let cur: Current = st.current.take()?;
        let guided = cur.guide.is_some();
        let held = cur.snapped.clone();
        let shape: Option<Shape> = if guided {
            None
        } else {
            held.clone().or_else(|| match mode {
                TidyMode::Free => None,
                _ if cur.points.len() >= 4 => recognize(&cur.points),
                _ => None,
            })
        };
        let snapper = snap.then(|| {
            let grid = grid_step(st.doc.template());
            let (circles, lines) = page_tangent_targets(&st);
            Snapper::new(grid, page_key_points(&st), snap_radius.max(1.0)).with_tangents(circles, lines)
        });
        let shape = shape.map(|s| match &snapper {
            Some(sn) => sn.shape(&s),
            None => s,
        });
        // Tidy maths: the stroke becomes an editable figure (or stays ink).
        let shape = if mode == TidyMode::Maths && !guided {
            maths_figure(&cur.points, shape, cur.width, snapper.as_ref())
        } else {
            shape
        };
        // A shape chosen with the hold gesture is shown at once in every mode.
        let show = held.is_some() || mode == TidyMode::Auto || mode == TidyMode::Maths;
        st.seq += 1;
        let id = new_id(st.seq);
        let suggestion = shape.is_some() && !show;
        let points = if guided {
            cur.points.clone()
        } else {
            crate::finish_points(&cur.points, view_scale.max(0.05))
        };
        let item = Item {
            id: id.clone(),
            content: Content::Stroke(Stroke {
                tool: cur.tool.model(),
                color: cur.color,
                width: cur.width,
                dash: cur.dash,
                dash_scale: cur.dash_scale,
                points,
                interp: shape.map(|shape| Interp { shape, show }),
                frame: IDENTITY,
            }),
        };
        let pen = matches!(
            cur.tool,
            crate::InkTool::Pen | crate::InkTool::Pencil | crate::InkTool::Brush
        );
        let op = Op::add(st.doc.page(), vec![item]);
        let ok = st.commit(op);
        if ok && pen {
            st.fresh.push(id.clone());
        }
        (ok && suggestion).then_some(id)
    }

    /// Ids of pen strokes drawn since the last `clear_fresh` that are still on the page, in
    /// drawing order.
    pub fn fresh_strokes(&self) -> Vec<String> {
        let st = self.state.lock().unwrap();
        st.fresh
            .iter()
            .filter(|id| st.doc.page().items.iter().any(|it| &it.id == *id))
            .cloned()
            .collect()
    }

    /// Forget the fresh strokes (after converting them, or when they should be left as ink).
    pub fn clear_fresh(&self) {
        self.state.lock().unwrap().fresh.clear();
    }

    /// Show the tidied shape (`true`) or the original ink (`false`) of these strokes, as one
    /// undo step. Strokes without a recognised shape are left alone; returns whether any
    /// changed.
    pub fn set_shapes_shown(&self, ids: Vec<String>, show: bool) -> bool {
        let mut st = self.state.lock().unwrap();
        let changed: Vec<Item> = st
            .doc
            .page()
            .items
            .iter()
            .filter(|it| ids.contains(&it.id))
            .filter_map(|it| match &it.content {
                Content::Stroke(s) if s.interp.as_ref().is_some_and(|i| i.show != show) => {
                    let mut s = s.clone();
                    if let Some(i) = s.interp.as_mut() {
                        i.show = show;
                    }
                    Some(Item {
                        id: it.id.clone(),
                        content: Content::Stroke(s),
                    })
                }
                _ => None,
            })
            .collect();
        if changed.is_empty() {
            return false;
        }
        let op = Op::update(st.doc.page(), changed);
        st.commit(op)
    }

    /// For the selection menu: `Some(true)` if some of these strokes show a tidied shape,
    /// `Some(false)` if some have one that is hidden (and none shown), `None` if none has one.
    pub fn shapes_shown(&self, ids: Vec<String>) -> Option<bool> {
        let st = self.state.lock().unwrap();
        let mut any = None;
        for it in st.doc.page().items.iter().filter(|it| ids.contains(&it.id)) {
            if let Content::Stroke(Stroke { interp: Some(i), .. }) = &it.content {
                if i.show {
                    return Some(true);
                }
                any = Some(false);
            }
        }
        any
    }
}

/// The figure the tidy maths mode makes of a stroke, its free ends and points snapped like
/// the rest; None leaves the stroke as ink.
#[cfg(feature = "tidy-maths")]
fn maths_figure(points: &[Point], shape: Option<Shape>, width: f64, snapper: Option<&Snapper>) -> Option<Shape> {
    use nb_recog::figure::Figure;
    let Some(mut f) = nb_recog::tidy::figure_for(points, shape.as_ref(), width) else {
        // A curve of several pieces stays a tidied (not editable) curve; anything else, ink.
        return shape.filter(|s| matches!(s, Shape::Curve { .. }));
    };
    if let Some(sn) = snapper {
        let snap = |p: &mut Point| *p = sn.point(*p).0;
        match &mut f {
            Figure::Point { p } => snap(p),
            Figure::Quadratic { p0, p1, .. } | Figure::Bezier { p0, p1, .. } => {
                snap(p0);
                snap(p1);
            }
            // A polyline read here (not by recognition, already snapped): its two ends.
            Figure::Polygon { points, closed: false } if shape.is_none() => {
                if let Some(p) = points.first_mut() {
                    snap(p);
                }
                if let Some(p) = points.last_mut() {
                    snap(p);
                }
            }
            _ => {}
        }
    }
    Some(Shape::Figure(f))
}

/// Without the `tidy-maths` feature the mode works as `Auto`.
#[cfg(not(feature = "tidy-maths"))]
fn maths_figure(_: &[Point], shape: Option<Shape>, _: f64, _: Option<&Snapper>) -> Option<Shape> {
    shape
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::InkTool;

    fn draw(doc: &PageDoc, pts: &[(f64, f64)]) {
        doc.begin_stroke_tilt(InkTool::Pen, 0, 2.0, pts[0].0, pts[0].1, 0.5, 0.0);
        let xypt: Vec<f64> = pts[1..].iter().flat_map(|(x, y)| [*x, *y, 0.5, 0.0]).collect();
        doc.add_points_tilt(xypt);
    }

    fn line(x0: f64, y0: f64, x1: f64, y1: f64) -> Vec<(f64, f64)> {
        (0..=40)
            .map(|k| {
                let t = k as f64 / 40.0;
                (x0 + (x1 - x0) * t, y0 + (y1 - y0) * t + (t * 9.0).sin() * 0.8)
            })
            .collect()
    }

    fn shape_of(doc: &PageDoc, id: &str) -> Option<Interp> {
        let st = doc.state.lock().unwrap();
        st.doc
            .page()
            .items
            .iter()
            .find(|i| i.id == id)
            .and_then(|i| match &i.content {
                Content::Stroke(s) => s.interp.clone(),
                _ => None,
            })
    }

    fn last_id(doc: &PageDoc) -> String {
        doc.state.lock().unwrap().doc.page().items.last().unwrap().id.clone()
    }

    #[test]
    fn fresh_strokes_track_new_pen_ink_only() {
        let doc = PageDoc::new_in_memory();
        draw(&doc, &line(0.0, 0.0, 30.0, 5.0));
        doc.end_stroke(1.0, false);
        let a = last_id(&doc);
        // A highlighter stroke is not handwriting.
        doc.begin_stroke_tilt(InkTool::Highlighter, 0, 8.0, 0.0, 40.0, 0.5, 0.0);
        doc.add_points_tilt(vec![30.0, 40.0, 0.5, 0.0]);
        doc.end_stroke(1.0, false);
        draw(&doc, &line(0.0, 60.0, 30.0, 65.0));
        doc.end_stroke(1.0, false);
        let b = last_id(&doc);
        assert_eq!(doc.fresh_strokes(), vec![a.clone(), b.clone()]);
        assert!(doc.delete_items(vec![a]));
        assert_eq!(doc.fresh_strokes(), vec![b], "erased strokes drop out");
        doc.clear_fresh();
        assert!(doc.fresh_strokes().is_empty());
    }

    #[test]
    #[cfg(feature = "tidy-maths")]
    fn maths_tidies_strokes_into_editable_figures() {
        use nb_recog::figure::Figure;
        assert!(tidy_maths_available());
        let doc = PageDoc::new_in_memory();
        let figure = |doc: &PageDoc| shape_of(doc, &last_id(doc)).and_then(|i| i.shape.figure().cloned());
        // A line becomes a segment with two handles, shown at once; the ink is kept.
        draw(&doc, &line(10.0, 10.0, 300.0, 14.0));
        assert_eq!(doc.end_stroke_tidy(1.0, TidyMode::Maths, false, 8.0), None);
        assert!(matches!(figure(&doc), Some(Figure::Segment { .. })));
        let id = last_id(&doc);
        assert!(
            doc.figure_view(id.clone(), false).is_some(),
            "editable like a drawn shape"
        );
        assert!(
            doc.figure_drop(id.clone(), 1, 300.0, 120.0, false, 8.0),
            "its end can be dragged"
        );
        // A parabola-like arc becomes a curve with one control point.
        let arc: Vec<(f64, f64)> = (0..=60)
            .map(|k| {
                let t = k as f64 / 60.0;
                (100.0 + 300.0 * t, 500.0 - 400.0 * t * (1.0 - t))
            })
            .collect();
        draw(&doc, &arc);
        doc.end_stroke_tidy(1.0, TidyMode::Maths, false, 8.0);
        assert!(matches!(figure(&doc), Some(Figure::Quadratic { .. })));
        // A dot becomes a point, snapped to the end of the segment nearby.
        draw(&doc, &[(302.0, 122.0), (303.0, 123.0), (302.5, 121.5), (303.0, 122.0)]);
        doc.end_stroke_tidy(1.0, TidyMode::Maths, true, 8.0);
        let Some(Figure::Point { p }) = figure(&doc) else {
            panic!("a point")
        };
        assert!((p.x - 300.0).abs() < 1e-6 && (p.y - 120.0).abs() < 1e-6, "{p:?}");
        // A wave with several bends (up-down-up-down) is one smooth curve whose points can
        // be dragged, not segments joined end to end.
        let wave: Vec<(f64, f64)> = (0..=160)
            .map(|k| {
                let t = k as f64 / 160.0;
                (100.0 + 400.0 * t, 700.0 - 60.0 * (t * 4.0 * std::f64::consts::PI).sin())
            })
            .collect();
        draw(&doc, &wave);
        doc.end_stroke_tidy(1.0, TidyMode::Maths, false, 8.0);
        let Some(Figure::Spline { points }) = figure(&doc) else {
            panic!("a spline: {:?}", figure(&doc))
        };
        assert!((4..=10).contains(&points.len()), "{} points", points.len());
        let id = last_id(&doc);
        assert!(doc.figure_drop(id, 2, points[2].x, points[2].y - 30.0, false, 8.0));
        // In Auto mode the same wave is one tidied curve too.
        draw(&doc, &wave);
        doc.end_stroke_tidy(1.0, TidyMode::Auto, false, 8.0);
        assert!(matches!(
            shape_of(&doc, &last_id(&doc)).map(|i| i.shape),
            Some(Shape::Curve { closed: false, .. })
        ));
        // A short stroke (handwriting) stays ink.
        draw(&doc, &line(400.0, 400.0, 418.0, 402.0));
        doc.end_stroke_tidy(1.0, TidyMode::Maths, false, 8.0);
        assert!(shape_of(&doc, &last_id(&doc)).is_none());
    }

    #[test]
    fn tidy_modes_keep_the_ink_and_suggestions_can_be_accepted_or_undone() {
        let doc = PageDoc::new_in_memory();
        draw(&doc, &line(10.0, 10.0, 300.0, 14.0));
        assert_eq!(doc.end_stroke_tidy(1.0, TidyMode::Free, false, 8.0), None);
        assert!(shape_of(&doc, &last_id(&doc)).is_none(), "free: plain ink");

        draw(&doc, &line(10.0, 100.0, 300.0, 104.0));
        let id = doc
            .end_stroke_tidy(1.0, TidyMode::Suggest, false, 8.0)
            .expect("a suggestion");
        assert!(!shape_of(&doc, &id).unwrap().show, "suggested, not shown");
        assert_eq!(doc.shapes_shown(vec![id.clone()]), Some(false));
        assert!(doc.set_shapes_shown(vec![id.clone()], true), "accept");
        assert!(shape_of(&doc, &id).unwrap().show);
        assert!(
            doc.set_shapes_shown(vec![id.clone()], false),
            "back to the original ink"
        );
        assert!(doc.undo());
        assert!(shape_of(&doc, &id).unwrap().show, "one undo step each");

        draw(&doc, &line(10.0, 200.0, 300.0, 204.0));
        assert_eq!(doc.end_stroke_tidy(1.0, TidyMode::Auto, false, 8.0), None);
        let i = shape_of(&doc, &last_id(&doc)).unwrap();
        assert!(i.show);
        let st = doc.state.lock().unwrap();
        let Content::Stroke(s) = &st.doc.page().items.last().unwrap().content else {
            unreachable!()
        };
        assert!(s.points.len() > 2, "raw ink kept under the shape");
    }

    #[test]
    fn snapping_joins_shapes_and_uses_the_grid() {
        let doc = PageDoc::new_in_memory();
        doc.set_template("grid".into());
        // A line ending near (300, 100) …
        draw(&doc, &line(97.0, 101.0, 299.0, 97.0));
        doc.end_stroke_tidy(1.0, TidyMode::Auto, true, 10.0);
        let Some(Interp {
            shape: Shape::Line { a, b },
            ..
        }) = shape_of(&doc, &last_id(&doc))
        else {
            panic!("a line")
        };
        assert_eq!((a.x, a.y), (96.0, 96.0), "start on a grid node");
        assert!((b.y - 96.0).abs() < 1e-9, "turned horizontal");
        // … and a second line starting close to its end starts exactly there.
        draw(&doc, &line(b.x + 4.0, b.y - 3.0, 340.0, 300.0));
        doc.end_stroke_tidy(1.0, TidyMode::Auto, true, 10.0);
        let Some(Interp {
            shape: Shape::Line { a: a2, .. },
            ..
        }) = shape_of(&doc, &last_id(&doc))
        else {
            panic!("a line")
        };
        assert_eq!((a2.x, a2.y), (b.x, b.y), "joined to the first line's end");
    }

    #[test]
    fn instruments_guide_strokes_that_start_on_them() {
        let doc = PageDoc::new_in_memory();
        doc.set_instrument(Some(InstrumentSpec {
            kind: InstrumentKind::Ruler,
            x: 100.0,
            y: 100.0,
            angle: 0.0,
            size: 500.0,
            capture: 12.0,
        }));
        draw(&doc, &[(150.0, 106.0), (200.0, 120.0), (260.0, 90.0), (320.0, 111.0)]);
        assert!(doc.stroke_guided());
        assert_eq!(doc.stroke_start(), vec![150.0, 100.0], "start moved onto the edge");
        doc.end_stroke_tidy(1.0, TidyMode::Auto, true, 10.0);
        {
            let st = doc.state.lock().unwrap();
            let Content::Stroke(s) = &st.doc.page().items[0].content else {
                unreachable!()
            };
            assert!(s.points.iter().all(|p| p.y == 100.0), "on the ruler's edge");
            assert!(s.interp.is_none(), "guided ink is not reinterpreted");
        }
        assert!((doc.instrument_reading(100.0 + 3.0 * nb_recog::instruments::UNITS_PER_CM, 140.0) - 3.0).abs() < 1e-9);

        // A stroke far from the ruler is free.
        draw(&doc, &[(150.0, 300.0), (200.0, 320.0)]);
        assert!(!doc.stroke_guided());
        doc.cancel_stroke();

        doc.set_instrument(Some(InstrumentSpec {
            kind: InstrumentKind::Compass,
            x: 400.0,
            y: 400.0,
            angle: 0.0,
            size: 100.0,
            capture: 12.0,
        }));
        draw(&doc, &[(503.0, 400.0), (480.0, 330.0), (400.0, 290.0), (330.0, 340.0)]);
        doc.end_stroke_tidy(1.0, TidyMode::Free, false, 10.0);
        let st = doc.state.lock().unwrap();
        let Content::Stroke(s) = &st.doc.page().items.last().unwrap().content else {
            unreachable!()
        };
        assert!(
            s.points
                .iter()
                .all(|p| ((p.x - 400.0).hypot(p.y - 400.0) - 100.0).abs() < 0.1),
            "on the circle (ink is stored to 1/16 unit): {:?}",
            s.points
        );
        drop(st);
        doc.set_instrument(None);
        assert_eq!(doc.instrument_reading(1.0, 1.0), 0.0);
    }

    fn circle(cx: f64, cy: f64, r: f64) -> Vec<(f64, f64)> {
        (0..=72)
            .map(|k| {
                let a = k as f64 / 72.0 * std::f64::consts::TAU;
                (cx + r * a.cos(), cy + r * a.sin())
            })
            .collect()
    }

    #[test]
    fn a_line_drawn_near_a_circle_becomes_its_tangent() {
        let doc = PageDoc::new_in_memory();
        doc.set_template("blank".into());
        draw(&doc, &circle(300.0, 300.0, 80.0));
        doc.end_stroke_tidy(1.0, TidyMode::Auto, true, 10.0);
        let Some(Interp {
            shape: Shape::Ellipse { cx, cy, rx, .. },
            ..
        }) = shape_of(&doc, &last_id(&doc))
        else {
            panic!("a circle")
        };
        assert!((cx - 300.0).abs() < 4.0 && (cy - 300.0).abs() < 4.0);
        // A line that should touch the circle at its bottom, drawn 6 units too low.
        draw(&doc, &line(200.0, cy + rx + 6.0, 420.0, cy + rx + 6.5));
        doc.end_stroke_tidy(1.0, TidyMode::Auto, true, 10.0);
        let Some(Interp {
            shape: Shape::Line { a, b },
            ..
        }) = shape_of(&doc, &last_id(&doc))
        else {
            panic!("a line")
        };
        let d = |p: Point| ((p.y - cy) * (b.x - a.x) - (p.x - cx) * (b.y - a.y)).abs();
        let dist = d(a) / (b.x - a.x).hypot(b.y - a.y);
        assert!((dist - rx).abs() < 1e-6, "tangent: distance {dist} vs radius {rx}");
        // With snapping off nothing moves.
        draw(&doc, &line(200.0, cy + rx + 6.0, 420.0, cy + rx + 6.5));
        doc.end_stroke_tidy(1.0, TidyMode::Auto, false, 10.0);
        let Some(Interp {
            shape: Shape::Line { a: a2, .. },
            ..
        }) = shape_of(&doc, &last_id(&doc))
        else {
            panic!("a line")
        };
        assert!((a2.y - (cy + rx + 6.0)).abs() < 2.0);
    }

    #[test]
    fn a_set_square_draws_perpendiculars_and_the_30_60_hypotenuse() {
        let doc = PageDoc::new_in_memory();
        doc.set_template("blank".into());
        let at = |kind, angle: f64| InstrumentSpec {
            kind,
            x: 200.0,
            y: 200.0,
            angle,
            size: 300.0,
            capture: 12.0,
        };
        let stroke_points = |doc: &PageDoc| {
            let st = doc.state.lock().unwrap();
            let Content::Stroke(s) = &st.doc.page().items.last().unwrap().content else {
                unreachable!()
            };
            s.points.clone()
        };
        // Turned by 20°: the two legs are perpendicular whatever the turn.
        let turn = 20f64.to_radians();
        doc.set_instrument(Some(at(InstrumentKind::SquareIsosceles, turn)));
        let (c, s) = (turn.cos(), turn.sin());
        // Leg 1 starts 100 units along it; leg 2 starts 100 along the perpendicular.
        draw(
            &doc,
            &[
                (200.0 + 100.0 * c + 3.0, 200.0 + 100.0 * s - 3.0),
                (200.0 + 250.0 * c, 200.0 + 250.0 * s + 9.0),
            ],
        );
        assert!(doc.stroke_guided());
        doc.end_stroke_tidy(1.0, TidyMode::Free, false, 8.0);
        let leg1 = stroke_points(&doc);
        draw(
            &doc,
            &[
                (200.0 - 100.0 * s + 3.0, 200.0 + 100.0 * c + 2.0),
                (200.0 - 250.0 * s + 7.0, 200.0 + 250.0 * c - 5.0),
            ],
        );
        assert!(doc.stroke_guided());
        doc.end_stroke_tidy(1.0, TidyMode::Free, false, 8.0);
        let leg2 = stroke_points(&doc);
        let dir = |p: &[Point]| {
            let (a, b) = (p[0], p[p.len() - 1]);
            let l = (b.x - a.x).hypot(b.y - a.y);
            ((b.x - a.x) / l, (b.y - a.y) / l)
        };
        let (u, v) = (dir(&leg1), dir(&leg2));
        assert!(
            (u.0 * v.0 + u.1 * v.1).abs() < 1e-3,
            "perpendicular: {}",
            u.0 * v.0 + u.1 * v.1
        );
        assert!((u.1.atan2(u.0) - turn).abs() < 1e-3, "along the leg");
        // A stroke away from the sides is not guided.
        draw(&doc, &[(200.0 + 60.0, 200.0 + 60.0), (260.0, 300.0)]);
        assert!(!doc.stroke_guided(), "inside the square");
        doc.end_stroke_tidy(1.0, TidyMode::Free, false, 8.0);
        // 30-60-90: the hypotenuse makes 30° with the long leg.
        doc.set_instrument(Some(at(InstrumentKind::SquareThirtySixty, 0.0)));
        let leg2 = 300.0 / 3f64.sqrt();
        draw(
            &doc,
            &[
                (200.0 + 150.0, 200.0 + leg2 * 0.5 + 2.0),
                (200.0 + 20.0, 200.0 + leg2 * 0.93),
            ],
        );
        assert!(doc.stroke_guided(), "starts on the hypotenuse");
        doc.end_stroke_tidy(1.0, TidyMode::Free, false, 8.0);
        let h = stroke_points(&doc);
        let ang = (h[h.len() - 1].y - h[0].y)
            .atan2(h[h.len() - 1].x - h[0].x)
            .to_degrees();
        // Stored ink is rounded to 1/16 unit, hence the 0.1° tolerance.
        assert!(
            (ang.abs() - 150.0).abs() < 0.1 || (ang.abs() - 30.0).abs() < 0.1,
            "30° to the long leg: {ang}"
        );
    }

    #[test]
    fn a_wobbly_stroke_can_be_straightened_to_its_ends() {
        let doc = PageDoc::new_in_memory();
        // A scribble that goes up and back: only where it started and ends matters.
        draw(&doc, &[(100.0, 100.0), (150.0, 160.0), (180.0, 90.0), (300.0, 130.0)]);
        assert!(doc.snap_line_current().is_some());
        doc.end_stroke_tidy(1.0, TidyMode::Free, false, 8.0);
        let shown = shape_of(&doc, &last_id(&doc)).expect("a held shape is kept");
        assert!(shown.show);
        let Shape::Line { a, b } = shown.shape else {
            panic!("a line")
        };
        assert!((a.x - 100.0).abs() < 1.0 && (b.x - 300.0).abs() < 1.0);
        // A pen that has hardly moved makes no line, and a taken-back line leaves the ink as it is.
        draw(&doc, &[(50.0, 50.0), (51.0, 51.0)]);
        assert!(doc.snap_line_current().is_none());
        draw(&doc, &line(10.0, 300.0, 200.0, 305.0));
        doc.snap_line_current();
        doc.clear_snap();
        doc.end_stroke_tidy(1.0, TidyMode::Free, false, 8.0);
        assert!(shape_of(&doc, &last_id(&doc)).is_none());
    }

    #[test]
    fn the_instrument_comes_back_into_view_on_a_smaller_page() {
        let spec = InstrumentSpec {
            kind: InstrumentKind::Ruler,
            x: 1500.0,
            y: 1800.0,
            angle: 0.0,
            size: 500.0,
            capture: 0.0,
        };
        // Still on the page: untouched.
        assert_eq!(keep_instrument_in_view(spec, 0.0, 0.0, 2000.0, 2000.0), spec);
        // The page is smaller than where the ruler was left: it moves to the middle.
        let moved = keep_instrument_in_view(spec, 0.0, 0.0, 794.0, 1123.0);
        let (x0, y0, x1, y1) = moved.instrument().bounds();
        assert!(((x0 + x1) / 2.0 - 397.0).abs() < 1e-6 && ((y0 + y1) / 2.0 - 561.5).abs() < 1e-6);
        assert_eq!(
            (moved.size, moved.angle, moved.kind),
            (spec.size, spec.angle, spec.kind)
        );
    }
}
