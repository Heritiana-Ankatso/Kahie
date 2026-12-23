//! Shape recognition: turns a hand-drawn stroke into a clean geometric
//! interpretation. Raw ink is never modified (ADR-0003). Port of `app/web/src/shapes.js`.

pub mod align;
pub mod curve;
pub mod figure;
pub mod formula;
pub mod glyph;
pub mod hwr;
pub mod instruments;
pub mod layout;
pub mod segment;
pub mod snap;
pub mod structure;
pub mod textdoc;
#[cfg(feature = "tidy-maths")]
pub mod tidy;

use nb_ink::{dist, dist_to_segment, path_length, simplify, Point};
use serde::{Deserialize, Serialize};
use std::f64::consts::PI;

const DEG: f64 = PI / 180.0;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum ShapeLabel {
    Circle,
    Rectangle,
    Triangle,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub enum Shape {
    Line {
        a: Point,
        b: Point,
    },
    Polygon {
        points: Vec<Point>,
        closed: bool,
        label: Option<ShapeLabel>,
    },
    Ellipse {
        cx: f64,
        cy: f64,
        rx: f64,
        ry: f64,
        angle: f64,
        label: Option<ShapeLabel>,
    },
    /// A smooth hand-drawn curve, fitted with cubic Béziers and stored as a dense polyline
    /// (see [`curve`]); real corners stay sharp. `closed` repeats the first point at the end.
    Curve {
        points: Vec<Point>,
        closed: bool,
    },
    /// A shape drawn with the shape tool (exact, with draggable points), see [`figure`].
    Figure(figure::Figure),
}

impl Shape {
    pub fn label(&self) -> Option<ShapeLabel> {
        match self {
            Shape::Line { .. } | Shape::Figure(_) => None,
            Shape::Polygon { label, .. } | Shape::Ellipse { label, .. } => *label,
            Shape::Curve { .. } => None,
        }
    }

    /// The outline as polylines: one for recognised shapes, possibly several for a figure
    /// (arrowheads, hyperbola branches). Closed outlines repeat their first point.
    pub fn paths(&self) -> Vec<Vec<Point>> {
        match self {
            Shape::Figure(f) => f.paths(),
            _ => vec![self.points()],
        }
    }

    /// The pieces of [`Shape::paths`] one after the other, separated by a NaN point (pen up),
    /// as the renderers draw them.
    pub fn outline(&self) -> Vec<Point> {
        let mut out = Vec::new();
        for p in self.paths().into_iter().filter(|p| !p.is_empty()) {
            if !out.is_empty() {
                out.push(Point::xy(f64::NAN, f64::NAN));
            }
            out.extend(p);
        }
        out
    }

    /// Whether the outline closes on itself (figures close their paths explicitly).
    pub fn closed(&self) -> bool {
        !matches!(
            self,
            Shape::Line { .. }
                | Shape::Polygon { closed: false, .. }
                | Shape::Curve { closed: false, .. }
                | Shape::Figure(_)
        )
    }

    /// The figure, if this shape was drawn with the shape tool.
    pub fn figure(&self) -> Option<&figure::Figure> {
        match self {
            Shape::Figure(f) => Some(f),
            _ => None,
        }
    }

    /// Points describing the shape (closed polygons repeat their first point; the pieces of
    /// a figure follow one another).
    pub fn points(&self) -> Vec<Point> {
        match self {
            Shape::Figure(f) => f.paths().concat(),
            Shape::Line { a, b } => vec![*a, *b],
            Shape::Curve { points, .. } => points.clone(),
            Shape::Polygon { points, closed, .. } => {
                let mut v = points.clone();
                if *closed {
                    if let Some(f) = points.first() {
                        v.push(*f);
                    }
                }
                v
            }
            Shape::Ellipse {
                cx, cy, rx, ry, angle, ..
            } => (0..=64)
                .map(|i| {
                    let t = (i as f64 / 64.0) * 2.0 * PI;
                    let (c, s) = (angle.cos(), angle.sin());
                    let (ex, ey) = (rx * t.cos(), ry * t.sin());
                    Point::xy(cx + ex * c - ey * s, cy + ex * s + ey * c)
                })
                .collect(),
        }
    }

    pub fn translate(&mut self, dx: f64, dy: f64) {
        let m = |p: &mut Point| {
            p.x += dx;
            p.y += dy;
        };
        match self {
            Shape::Line { a, b } => {
                m(a);
                m(b);
            }
            Shape::Polygon { points, .. } | Shape::Curve { points, .. } => points.iter_mut().for_each(m),
            Shape::Ellipse { cx, cy, .. } => {
                *cx += dx;
                *cy += dy;
            }
            Shape::Figure(f) => f.translate(dx, dy),
        }
    }
}

pub fn recognize(points: &[Point]) -> Option<Shape> {
    let pts: Vec<Point> = points.iter().map(|p| Point::xy(p.x, p.y)).collect();
    if pts.len() < 2 {
        return None;
    }
    let l = path_length(&pts);
    if l < 12.0 {
        return None;
    }
    let (first, last) = (pts[0], pts[pts.len() - 1]);
    let d = dist(first, last);

    // Straight line: endpoints far apart and every point close to the chord.
    if d / l > 0.85 {
        let dev = pts.iter().map(|p| dist_to_segment(*p, first, last)).fold(0.0, f64::max);
        if dev < (0.06 * l).max(4.0) {
            return Some(snap_line(first, last));
        }
    }

    let closed = d < (0.2 * l).max(18.0);
    if !closed {
        let poly = corners(&pts, l);
        if (3..=4).contains(&poly.len()) && fits_polyline(&pts, &poly, l) && straight_sides(&pts, &poly) {
            return Some(Shape::Polygon {
                points: poly,
                closed: false,
                label: None,
            });
        }
        // No clear corners: a curve. Smooth Béziers, not segments joined end to end.
        return smooth_curve(&pts, l, false);
    }

    let mut ring = pts.clone();
    *ring.last_mut().unwrap() = ring[0];
    let mut poly = corners(&ring, l);
    poly.pop();
    let mut loop_poly = poly.clone();
    if let Some(f) = poly.first() {
        loop_poly.push(*f);
    }
    let poly_ok = (3..=6).contains(&poly.len()) && fits_polyline(&ring, &loop_poly, l);
    let ellipse = fit_ellipse(&pts);
    // Few sharp corners beat a mediocre ellipse; a smooth 5–6 "corner" loop is an ellipse.
    match ellipse {
        Some((_, err)) if poly_ok && poly.len() <= 4 && err > 0.05 => Some(tidy_polygon(poly)),
        None if poly_ok => Some(tidy_polygon(poly)),
        Some((e, _)) => Some(e),
        None => smooth_curve(&pts, l, true),
    }
}

/// A stroke that is one smooth curve (with at most a few sharp corners): its Bézier fit.
/// Handwriting-like tangles (crossings, many turns) are left as ink.
fn smooth_curve(pts: &[Point], l: f64, closed: bool) -> Option<Shape> {
    if l < 40.0 || curve::self_intersects(pts) {
        return None;
    }
    let turning = curve::total_turning(pts);
    // An open curve that keeps moving one way and turns smoothly (the graph of a function
    // with several maxima and minima, a wave) may turn a lot; a tangle that doubles back or
    // a jagged scribble may not.
    let limit = match closed {
        true => 450.0,
        false if graph_like(pts) && curve::sharpest_turn(pts, 6.0) <= 50.0 => 1440.0,
        false => 220.0,
    };
    if turning > limit {
        return None;
    }
    let points = curve::fit(pts, closed)?;
    Some(Shape::Curve { points, closed })
}

/// Whether an open stroke keeps moving one way (along its chord, across or down the page),
/// never going back by more than 6 % of the way: a graph, not a scribble.
pub(crate) fn graph_like(pts: &[Point]) -> bool {
    let (a, b) = (pts[0], pts[pts.len() - 1]);
    let l = path_length(pts);
    let chord = dist(a, b);
    let mut dirs = vec![(1.0, 0.0), (0.0, 1.0)];
    if chord > 1e-9 {
        dirs.push(((b.x - a.x) / chord, (b.y - a.y) / chord));
    }
    dirs.into_iter().any(|(ux, uy)| {
        let s: Vec<f64> = pts.iter().map(|p| (p.x - a.x) * ux + (p.y - a.y) * uy).collect();
        let sign = if s[s.len() - 1] >= 0.0 { 1.0 } else { -1.0 };
        let range = (s[s.len() - 1] * sign).max(0.0);
        if range < 0.2 * l {
            return false;
        }
        let mut best = f64::MIN;
        s.iter().all(|v| {
            let v = v * sign;
            best = best.max(v);
            best - v <= 0.06 * range
        })
    })
}

/// Each side of a polyline fitted to [`pts`] is itself straight (a gentle arc cut in two by
/// the simplifier is a curve, not a corner).
pub(crate) fn straight_sides(pts: &[Point], poly: &[Point]) -> bool {
    let mut from = 0;
    for w in poly.windows(2) {
        let Some(to) = (from..pts.len()).find(|&i| pts[i].x == w[1].x && pts[i].y == w[1].y) else {
            return false;
        };
        let seg = dist(w[0], w[1]);
        let dev = pts[from..=to]
            .iter()
            .map(|p| dist_to_segment(*p, w[0], w[1]))
            .fold(0.0, f64::max);
        if dev > (0.03 * seg).max(3.0) {
            return false;
        }
        from = to;
    }
    true
}

pub(crate) fn corners(pts: &[Point], l: f64) -> Vec<Point> {
    let simp = simplify(pts, (0.045 * l).max(4.0));
    let mut out = vec![simp[0]];
    for p in &simp[1..] {
        if dist(*p, *out.last().unwrap()) > 0.08 * l {
            out.push(*p);
        }
    }
    let end = *simp.last().unwrap();
    if out.len() > 1 && dist(*out.last().unwrap(), end) > 1e-9 {
        *out.last_mut().unwrap() = end;
    }
    out
}

pub(crate) fn fits_polyline(pts: &[Point], poly: &[Point], l: f64) -> bool {
    let total: f64 = pts
        .iter()
        .map(|p| {
            poly.windows(2)
                .map(|w| dist_to_segment(*p, w[0], w[1]))
                .fold(f64::INFINITY, f64::min)
        })
        .sum();
    total / (pts.len() as f64) < (0.025 * l).max(3.0)
}

/// The straight line from `a` to `b`, turned to a multiple of 45° when within 5° of one.
pub fn straight_line(a: Point, b: Point) -> Shape {
    snap_line(a, b)
}

fn snap_line(a: Point, b: Point) -> Shape {
    let (dx, dy) = (b.x - a.x, b.y - a.y);
    let ang = dy.atan2(dx);
    let len = dx.hypot(dy);
    for k in -4..=4 {
        let target = k as f64 * 45.0 * DEG;
        if (ang - target).abs() < 5.0 * DEG {
            let (mx, my) = ((a.x + b.x) / 2.0, (a.y + b.y) / 2.0);
            let (hx, hy) = (target.cos() * len / 2.0, target.sin() * len / 2.0);
            return Shape::Line {
                a: Point::xy(mx - hx, my - hy),
                b: Point::xy(mx + hx, my + hy),
            };
        }
    }
    Shape::Line { a, b }
}

fn angle_at(a: Point, b: Point, c: Point) -> f64 {
    let (v1, v2) = ((a.x - b.x, a.y - b.y), (c.x - b.x, c.y - b.y));
    let n = v1.0.hypot(v1.1) * v2.0.hypot(v2.1);
    let cos = (v1.0 * v2.0 + v1.1 * v2.1) / if n > 0.0 { n } else { 1.0 };
    cos.clamp(-1.0, 1.0).acos() / DEG
}

fn tidy_polygon(poly: Vec<Point>) -> Shape {
    if poly.len() == 4 && (0..4).all(|i| (angle_at(poly[(i + 3) % 4], poly[i], poly[(i + 1) % 4]) - 90.0).abs() < 18.0)
    {
        return Shape::Polygon {
            points: best_rect(&poly),
            closed: true,
            label: Some(ShapeLabel::Rectangle),
        };
    }
    let label = (poly.len() == 3).then_some(ShapeLabel::Triangle);
    Shape::Polygon {
        points: poly,
        closed: true,
        label,
    }
}

/// Rectangle through the corners' centroid, oriented by the first edge,
/// snapped axis-aligned within 6°.
fn best_rect(poly: &[Point]) -> Vec<Point> {
    let cx = poly.iter().map(|p| p.x).sum::<f64>() / 4.0;
    let cy = poly.iter().map(|p| p.y).sum::<f64>() / 4.0;
    let mut ang = (poly[1].y - poly[0].y).atan2(poly[1].x - poly[0].x);
    let q = (ang / (90.0 * DEG)).round() * 90.0 * DEG;
    if (ang - q).abs() < 6.0 * DEG {
        ang = q;
    }
    let (ux, uy) = ((ang.cos(), ang.sin()), (-ang.sin(), ang.cos()));
    let (mut hw, mut hh) = (0.0, 0.0);
    for p in poly {
        let (dx, dy) = (p.x - cx, p.y - cy);
        hw += (dx * ux.0 + dy * ux.1).abs();
        hh += (dx * uy.0 + dy * uy.1).abs();
    }
    hw /= 4.0;
    hh /= 4.0;
    let pt = |sx: f64, sy: f64| {
        Point::xy(
            cx + ux.0 * hw * sx + uy.0 * hh * sy,
            cy + ux.1 * hw * sx + uy.1 * hh * sy,
        )
    };
    vec![pt(-1.0, -1.0), pt(1.0, -1.0), pt(1.0, 1.0), pt(-1.0, 1.0)]
}

/// Ellipse from second moments (circle when axes are within 15 %); returns the fit error too.
fn fit_ellipse(pts: &[Point]) -> Option<(Shape, f64)> {
    let n = pts.len() as f64;
    let cx = pts.iter().map(|p| p.x).sum::<f64>() / n;
    let cy = pts.iter().map(|p| p.y).sum::<f64>() / n;
    let (mut sxx, mut syy, mut sxy) = (0.0, 0.0, 0.0);
    for p in pts {
        let (dx, dy) = (p.x - cx, p.y - cy);
        sxx += dx * dx;
        syy += dy * dy;
        sxy += dx * dy;
    }
    sxx /= n;
    syy /= n;
    sxy /= n;
    let (tr, det) = (sxx + syy, sxx * syy - sxy * sxy);
    let disc = (tr * tr / 4.0 - det).max(0.0).sqrt();
    let (l1, l2) = (tr / 2.0 + disc, tr / 2.0 - disc);
    let (rx, ry) = ((2.0 * l1).sqrt(), (2.0 * l2.max(0.0)).sqrt());
    let mut angle = 0.5 * (2.0 * sxy).atan2(sxx - syy);
    if ry < 3.0 {
        return None;
    }
    let (c, s) = ((-angle).cos(), (-angle).sin());
    let err = pts
        .iter()
        .map(|p| {
            let (dx, dy) = (p.x - cx, p.y - cy);
            let (u, v) = (dx * c - dy * s, dx * s + dy * c);
            ((u / rx).hypot(v / ry) - 1.0).abs()
        })
        .sum::<f64>()
        / n;
    if err > 0.16 {
        return None;
    }
    if rx / ry < 1.15 {
        let r = (rx + ry) / 2.0;
        return Some((
            Shape::Ellipse {
                cx,
                cy,
                rx: r,
                ry: r,
                angle: 0.0,
                label: Some(ShapeLabel::Circle),
            },
            err,
        ));
    }
    let q = (angle / (90.0 * DEG)).round() * 90.0 * DEG;
    if (angle - q).abs() < 8.0 * DEG {
        angle = q;
    }
    Some((
        Shape::Ellipse {
            cx,
            cy,
            rx,
            ry,
            angle,
            label: None,
        },
        err,
    ))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn jitter(points: &[(f64, f64)], amp: f64) -> Vec<Point> {
        let mut s: u64 = 1;
        let mut rnd = || {
            s = (s * 16807) % 2147483647;
            (s as f64 / 2147483647.0 - 0.5) * 2.0 * amp
        };
        points.iter().map(|&(x, y)| Point::xy(x + rnd(), y + rnd())).collect()
    }

    fn along(path: &[(f64, f64)]) -> Vec<(f64, f64)> {
        let mut out = vec![];
        for w in path.windows(2) {
            for k in 0..20 {
                let t = k as f64 / 20.0;
                out.push((w[0].0 + (w[1].0 - w[0].0) * t, w[0].1 + (w[1].1 - w[0].1) * t));
            }
        }
        out.push(*path.last().unwrap());
        out
    }

    fn ring(rx: f64, ry: f64) -> Vec<(f64, f64)> {
        (0..80)
            .map(|i| {
                let a = i as f64 / 79.0 * 2.0 * PI;
                (100.0 + rx * a.cos(), 100.0 + ry * a.sin())
            })
            .collect()
    }

    #[test]
    fn line_snaps_horizontal() {
        match recognize(&jitter(&along(&[(0.0, 0.0), (200.0, 4.0)]), 1.5)) {
            Some(Shape::Line { a, b }) => assert!((a.y - b.y).abs() < 1e-9),
            other => panic!("expected line, got {other:?}"),
        }
    }

    #[test]
    fn circle_and_ellipse() {
        let c = recognize(&jitter(&ring(60.0, 60.0), 1.5)).unwrap();
        assert_eq!(c.label(), Some(ShapeLabel::Circle));
        match recognize(&jitter(&ring(100.0, 40.0), 1.5)).unwrap() {
            Shape::Ellipse {
                rx, ry, label: None, ..
            } => assert!((rx - 100.0).abs() < 12.0 && (ry - 40.0).abs() < 8.0),
            other => panic!("expected ellipse, got {other:?}"),
        }
    }

    #[test]
    fn rectangle_and_triangle() {
        let r = recognize(&jitter(
            &along(&[(0.0, 0.0), (200.0, 2.0), (198.0, 120.0), (-2.0, 118.0), (0.0, 3.0)]),
            1.5,
        ))
        .unwrap();
        assert_eq!(r.label(), Some(ShapeLabel::Rectangle));
        if let Shape::Polygon { points, .. } = &r {
            assert!((points[0].y - points[1].y).abs() < 1e-6);
        }
        assert_eq!(r.points().len(), 5, "closed polygon repeats first point");
        let t = recognize(&jitter(
            &along(&[(0.0, 0.0), (150.0, 0.0), (75.0, 120.0), (1.0, 2.0)]),
            1.5,
        ))
        .unwrap();
        assert_eq!(t.label(), Some(ShapeLabel::Triangle));
    }

    #[test]
    fn scribble_is_not_a_shape() {
        let pts: Vec<Point> = (0..120)
            .map(|i| Point::xy(i as f64 * 3.0, 40.0 * (i as f64 / 3.0).sin() + (i % 7) as f64 * 5.0))
            .collect();
        assert_eq!(recognize(&pts), None);
    }

    fn arc_pts(r: f64, to: f64) -> Vec<(f64, f64)> {
        (0..=60)
            .map(|i| {
                let a = i as f64 / 60.0 * to;
                (100.0 + r * a.cos(), 100.0 + r * a.sin())
            })
            .collect()
    }

    #[test]
    fn open_arc_tidies_to_a_smooth_curve() {
        for to in [1.2, 2.0, 2.8] {
            let s = recognize(&jitter(&arc_pts(100.0, to), 1.0)).expect("a shape");
            let Shape::Curve { points, closed } = s else {
                panic!("{to}: not a curve: {s:?}")
            };
            assert!(!closed);
            assert!(points.len() > 20);
            for p in &points {
                assert!(((p.x - 100.0).hypot(p.y - 100.0) - 100.0).abs() < 4.0);
            }
        }
    }

    #[test]
    fn wavy_stroke_is_a_curve_too() {
        let pts: Vec<(f64, f64)> = (0..=80)
            .map(|i| (i as f64 * 3.0, 30.0 * (i as f64 / 80.0 * 2.0 * PI).sin()))
            .collect();
        assert!(matches!(recognize(&jitter(&pts, 0.8)), Some(Shape::Curve { .. })));
    }

    #[test]
    fn corners_still_make_polylines() {
        let z = along(&[(0.0, 0.0), (100.0, 0.0), (0.0, 80.0), (100.0, 80.0)]);
        assert!(matches!(
            recognize(&jitter(&z, 0.6)),
            Some(Shape::Polygon { closed: false, .. })
        ));
        let v = along(&[(0.0, 0.0), (60.0, 90.0), (120.0, 0.0)]);
        assert!(matches!(
            recognize(&jitter(&v, 0.6)),
            Some(Shape::Polygon { closed: false, .. })
        ));
    }

    #[test]
    fn freeform_loop_is_a_closed_curve() {
        // A kidney shape: neither an ellipse nor a polygon.
        let pts: Vec<(f64, f64)> = (0..=100)
            .map(|i| {
                let a = i as f64 / 100.0 * 2.0 * PI;
                let r = 80.0 * (1.0 + 0.3 * a.cos() + 0.2 * (2.0 * a).sin());
                (200.0 + r * a.cos(), 200.0 + r * a.sin())
            })
            .collect();
        match recognize(&jitter(&pts, 0.5)) {
            Some(Shape::Curve { closed: true, points }) => assert_eq!(points.first(), points.last()),
            Some(Shape::Ellipse { .. }) => {} // close enough to an ellipse is fine too
            other => panic!("{other:?}"),
        }
    }
}
