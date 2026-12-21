//! Tidy maths mode: a hand-drawn stroke becomes an exact, editable figure (see [`figure`]).
//!
//! [`crate::recognize`] reads lines, polygons and ellipses from ink and the page snaps them
//! ([`crate::snap::Snapper`]); this module turns such a shape into a [`Figure`] with handles:
//! a segment, a triangle, a rectangle or square, a regular polygon when the sides are nearly
//! equal, any other polygon or polyline (with its turns snapped to 15° steps), a circle or an
//! ellipse. A smooth open stroke that is none of those becomes a quadratic curve or, when that
//! does not fit, a cubic Bézier curve. A dot becomes a marked point. A smooth stroke that
//! needs several Bézier pieces keeps the tidied curve recognition gave it.
//!
//! Behind the `tidy-maths` feature, so the mode can ship as an optional module.

use crate::figure::{Figure, Heads, UNITS_PER_CM};
use crate::snap::snap_angle;
use crate::{corners, fits_polyline, Shape, ShapeLabel};
use nb_ink::{dist, path_length, Point};

/// Strokes shorter than this (page units, about 8 mm) stay ink, so handwriting next to a
/// figure is not turned into segments and curves.
const MIN_LENGTH: f64 = 0.8 * UNITS_PER_CM;
/// A curve is only fitted to strokes at least this long (about 1.5 cm).
const MIN_CURVE: f64 = 1.5 * UNITS_PER_CM;
/// Angle step and tolerance (degrees) for the turns of a polyline or polygon.
const STEP: f64 = 15.0;
const TOLERANCE: f64 = 6.0;

/// The figure for a stroke: `shape` is what recognition (and snapping) made of it, if
/// anything; `width` is the pen's width, which sets how small a dot is. None leaves the
/// stroke as plain ink.
pub fn figure_for(points: &[Point], shape: Option<&Shape>, width: f64) -> Option<Figure> {
    let pts: Vec<Point> = points
        .iter()
        .filter(|p| p.x.is_finite() && p.y.is_finite())
        .map(|p| Point::xy(p.x, p.y))
        .collect();
    if pts.is_empty() {
        return None;
    }
    if let Some(p) = dot(&pts, width) {
        return Some(Figure::Point { p });
    }
    let l = path_length(&pts);
    if l < MIN_LENGTH {
        return None;
    }
    match shape {
        // An open polyline and a curve can both fit a stroke: the closer one wins.
        Some(Shape::Polygon {
            points, closed: false, ..
        }) => closer(&pts, curve(&pts, l), from_shape(shape?).map(|f| (f, points.clone()))),
        Some(s) => from_shape(s).or_else(|| curve(&pts, l)),
        None => closer(&pts, curve(&pts, l), polyline(&pts, l)),
    }
}

/// The curve or the polyline (given with its corners as drawn), whichever follows the
/// stroke more closely.
fn closer(pts: &[Point], curve: Option<Figure>, poly: Option<(Figure, Vec<Point>)>) -> Option<Figure> {
    match (curve, poly) {
        (Some(c), Some((p, corners))) => {
            let dc = max_dev_path(pts, &c.paths()[0]);
            let dp = max_dev_path(pts, &corners);
            Some(if dc <= dp { c } else { p })
        }
        (c, p) => c.or(p.map(|p| p.0)),
    }
}

/// A dot: every point within a small disc. Returns its centre.
fn dot(pts: &[Point], width: f64) -> Option<Point> {
    let (x0, x1, y0, y1) = pts.iter().fold((f64::MAX, f64::MIN, f64::MAX, f64::MIN), |b, p| {
        (b.0.min(p.x), b.1.max(p.x), b.2.min(p.y), b.3.max(p.y))
    });
    let size = (x1 - x0).max(y1 - y0);
    (size <= (2.5 * width).max(5.0)).then(|| Point::xy((x0 + x1) / 2.0, (y0 + y1) / 2.0))
}

/// The figure for a recognised shape.
pub fn from_shape(shape: &Shape) -> Option<Figure> {
    match shape {
        Shape::Figure(f) => Some(f.clone()),
        // A chain of Bézier pieces has no single figure: the stroke is fitted again as one
        // curve ([`figure_for`]), or keeps its tidied curve.
        Shape::Curve { .. } => None,
        Shape::Line { a, b } => Some(Figure::Segment {
            a: *a,
            b: *b,
            heads: Heads::None,
        }),
        Shape::Ellipse {
            cx, cy, rx, ry, angle, ..
        } => {
            let c = Point::xy(*cx, *cy);
            if (rx - ry).abs() <= 0.1 * rx.max(*ry) {
                // A circle, through the point on its first axis (the radius handle).
                let r = (rx + ry) / 2.0;
                Some(Figure::Circle {
                    c,
                    rim: Point::xy(c.x + r * angle.cos(), c.y + r * angle.sin()),
                })
            } else {
                Some(Figure::Ellipse {
                    c,
                    rx: *rx,
                    ry: *ry,
                    angle: *angle,
                })
            }
        }
        Shape::Polygon { points, closed, label } => {
            if !*closed {
                return Some(Figure::Polygon {
                    points: snap_turns(points),
                    closed: false,
                });
            }
            Some(closed_figure(points, *label))
        }
    }
}

/// A closed polygon: rectangle or square, regular polygon, triangle or any polygon.
fn closed_figure(points: &[Point], label: Option<ShapeLabel>) -> Figure {
    let n = points.len();
    if n == 4 && label == Some(ShapeLabel::Rectangle) {
        let (a, b, d) = (points[0], points[1], points[3]);
        let (ux, uy) = (b.x - a.x, b.y - a.y);
        let len = ux.hypot(uy);
        if len > 1e-9 {
            // Corners a, b, b + n·h, a + n·h with n the unit normal of a→b (turned +90°).
            let (nx, ny) = (-uy / len, ux / len);
            let h = (d.x - a.x) * nx + (d.y - a.y) * ny;
            let square = (h.abs() - len).abs() <= 0.08 * len.max(h.abs());
            let h = if square { len * h.signum() } else { h };
            return Figure::Rectangle { a, b, h, square };
        }
    }
    if let Some(f) = regular(points) {
        return f;
    }
    if n == 3 {
        return Figure::Triangle {
            a: points[0],
            b: points[1],
            c: points[2],
        };
    }
    Figure::Polygon {
        points: points.to_vec(),
        closed: true,
    }
}

/// A regular polygon when the sides and the distances to the centre are nearly equal
/// (within 7 % for a triangle, 12 % for five or more corners).
fn regular(points: &[Point]) -> Option<Figure> {
    let n = points.len();
    if !(3..=12).contains(&n) || n == 4 {
        return None;
    }
    let tol = if n == 3 { 0.07 } else { 0.12 };
    let c = Point::xy(
        points.iter().map(|p| p.x).sum::<f64>() / n as f64,
        points.iter().map(|p| p.y).sum::<f64>() / n as f64,
    );
    let even = |v: &[f64]| {
        let (lo, hi) = v.iter().fold((f64::MAX, f64::MIN), |b, x| (b.0.min(*x), b.1.max(*x)));
        hi > 1e-9 && (hi - lo) <= tol * hi
    };
    let sides: Vec<f64> = (0..n).map(|i| dist(points[i], points[(i + 1) % n])).collect();
    let radii: Vec<f64> = points.iter().map(|p| dist(*p, c)).collect();
    (even(&sides) && even(&radii)).then(|| {
        // Keep the first corner's direction, at the mean distance from the centre.
        let r = radii.iter().sum::<f64>() / n as f64;
        let (dx, dy) = (points[0].x - c.x, points[0].y - c.y);
        let k = r / dx.hypot(dy);
        Figure::RegularPolygon {
            c,
            v: Point::xy(c.x + dx * k, c.y + dy * k),
            n: n as u32,
        }
    })
}

/// Snap each turn of a polyline to a multiple of 15° from the side before it, and the first
/// side to a multiple of 15°, when close. Lengths are kept.
fn snap_turns(points: &[Point]) -> Vec<Point> {
    let mut out: Vec<Point> = Vec::with_capacity(points.len());
    for (i, p) in points.iter().enumerate() {
        let q = match i {
            0 => *p,
            1 => snap_angle(out[0], *p, STEP, TOLERANCE),
            _ => {
                let (a, b) = (out[i - 2], out[i - 1]);
                let before = (b.y - a.y).atan2(b.x - a.x);
                // The side as drawn, hung from the (possibly moved) corner before it.
                let (dx, dy) = (p.x - points[i - 1].x, p.y - points[i - 1].y);
                let len = dx.hypot(dy);
                let turn = (dy.atan2(dx) - before).to_degrees();
                let turn = (turn + 540.0).rem_euclid(360.0) - 180.0;
                let target = (turn / STEP).round() * STEP;
                if len > 1e-9 && (turn - target).abs() <= TOLERANCE {
                    let t = before + target.to_radians();
                    Point::xy(b.x + len * t.cos(), b.y + len * t.sin())
                } else {
                    Point::xy(b.x + dx, b.y + dy)
                }
            }
        };
        out.push(q);
    }
    out
}

/// An open stroke with sharp corners (up to 8 sides) read as a polyline.
fn polyline(pts: &[Point], l: f64) -> Option<(Figure, Vec<Point>)> {
    let closed = dist(pts[0], pts[pts.len() - 1]) < (0.2 * l).max(18.0);
    if closed {
        return None;
    }
    let poly = corners(pts, l);
    // Recognition's own fit, and no point further than 4 % of the length from the sides.
    let close = max_dev_path(pts, &poly) <= (0.04 * l).max(4.0);
    ((3..=9).contains(&poly.len()) && fits_polyline(pts, &poly, l) && close).then(|| {
        (
            Figure::Polygon {
                points: snap_turns(&poly),
                closed: false,
            },
            poly,
        )
    })
}

/// A smooth open stroke as a quadratic curve, or a cubic Bézier curve when the quadratic
/// does not follow it; None when neither fits within 3.5 % of the length.
fn curve(pts: &[Point], l: f64) -> Option<Figure> {
    let (p0, p1) = (pts[0], pts[pts.len() - 1]);
    if l < MIN_CURVE || dist(p0, p1) < 0.2 * l {
        return None;
    }
    let tol = (0.035 * l).max(3.0);
    let mut ts = chord_params(pts);
    let mut c = fit_quadratic(pts, &ts, p0, p1)?;
    for _ in 0..3 {
        ts = reparam(pts, &ts, |t| quad(p0, c, p1, t));
        c = fit_quadratic(pts, &ts, p0, p1)?;
    }
    if max_dev(pts, |t| quad(p0, c, p1, t)) <= tol {
        return Some(Figure::Quadratic { p0, c, p1 });
    }
    let mut ts = chord_params(pts);
    let (mut c0, mut c1) = fit_cubic(pts, &ts, p0, p1)?;
    for _ in 0..4 {
        ts = reparam(pts, &ts, |t| cubic(p0, c0, c1, p1, t));
        (c0, c1) = fit_cubic(pts, &ts, p0, p1)?;
    }
    (max_dev(pts, |t| cubic(p0, c0, c1, p1, t)) <= tol).then_some(Figure::Bezier {
        p0,
        c0,
        c1,
        p1,
        heads: Heads::None,
    })
}

fn quad(p0: Point, c: Point, p1: Point, t: f64) -> Point {
    let u = 1.0 - t;
    Point::xy(
        u * u * p0.x + 2.0 * u * t * c.x + t * t * p1.x,
        u * u * p0.y + 2.0 * u * t * c.y + t * t * p1.y,
    )
}

fn cubic(p0: Point, c0: Point, c1: Point, p1: Point, t: f64) -> Point {
    let u = 1.0 - t;
    let (a, b, c, d) = (u * u * u, 3.0 * u * u * t, 3.0 * u * t * t, t * t * t);
    Point::xy(
        a * p0.x + b * c0.x + c * c1.x + d * p1.x,
        a * p0.y + b * c0.y + c * c1.y + d * p1.y,
    )
}

/// Parameters by length along the stroke, from 0 to 1.
fn chord_params(pts: &[Point]) -> Vec<f64> {
    let mut acc = vec![0.0];
    for w in pts.windows(2) {
        acc.push(acc.last().unwrap() + dist(w[0], w[1]));
    }
    let total = acc.last().copied().unwrap_or(0.0).max(1e-9);
    acc.into_iter().map(|d| d / total).collect()
}

/// Each point's parameter moved to the nearest place on the curve (searched near the old one).
fn reparam(pts: &[Point], ts: &[f64], f: impl Fn(f64) -> Point) -> Vec<f64> {
    pts.iter()
        .zip(ts)
        .enumerate()
        .map(|(i, (p, t))| {
            if i == 0 || i == pts.len() - 1 {
                return *t;
            }
            let mut best = (*t, dist(f(*t), *p));
            for k in -20..=20 {
                let u = (t + k as f64 * 0.005).clamp(0.0, 1.0);
                let d = dist(f(u), *p);
                if d < best.1 {
                    best = (u, d);
                }
            }
            best.0
        })
        .collect()
}

/// Least-squares control point of a quadratic curve with fixed ends.
fn fit_quadratic(pts: &[Point], ts: &[f64], p0: Point, p1: Point) -> Option<Point> {
    let (mut sw, mut sx, mut sy) = (0.0, 0.0, 0.0);
    for (p, t) in pts.iter().zip(ts) {
        let u = 1.0 - t;
        let w = 2.0 * u * t;
        let rx = p.x - u * u * p0.x - t * t * p1.x;
        let ry = p.y - u * u * p0.y - t * t * p1.y;
        sw += w * w;
        sx += w * rx;
        sy += w * ry;
    }
    (sw > 1e-12).then(|| Point::xy(sx / sw, sy / sw))
}

/// Least-squares control points of a cubic Bézier curve with fixed ends.
fn fit_cubic(pts: &[Point], ts: &[f64], p0: Point, p1: Point) -> Option<(Point, Point)> {
    let (mut a11, mut a12, mut a22) = (0.0, 0.0, 0.0);
    let (mut bx1, mut by1, mut bx2, mut by2) = (0.0, 0.0, 0.0, 0.0);
    for (p, t) in pts.iter().zip(ts) {
        let u = 1.0 - t;
        let (b0, b1, b2, b3) = (u * u * u, 3.0 * u * u * t, 3.0 * u * t * t, t * t * t);
        let rx = p.x - b0 * p0.x - b3 * p1.x;
        let ry = p.y - b0 * p0.y - b3 * p1.y;
        a11 += b1 * b1;
        a12 += b1 * b2;
        a22 += b2 * b2;
        bx1 += b1 * rx;
        by1 += b1 * ry;
        bx2 += b2 * rx;
        by2 += b2 * ry;
    }
    let det = a11 * a22 - a12 * a12;
    if det.abs() < 1e-12 {
        return None;
    }
    let c0 = Point::xy((bx1 * a22 - bx2 * a12) / det, (by1 * a22 - by2 * a12) / det);
    let c1 = Point::xy((a11 * bx2 - a12 * bx1) / det, (a11 * by2 - a12 * by1) / det);
    Some((c0, c1))
}

/// The largest distance from a stroke point to the curve (sampled finely).
fn max_dev(pts: &[Point], f: impl Fn(f64) -> Point) -> f64 {
    let samples: Vec<Point> = (0..=200).map(|i| f(i as f64 / 200.0)).collect();
    max_dev_path(pts, &samples)
}

/// The largest distance from a stroke point to the polyline `path`.
fn max_dev_path(pts: &[Point], path: &[Point]) -> f64 {
    let near = |p: &Point| {
        path.windows(2)
            .map(|w| nb_ink::dist_to_segment(*p, w[0], w[1]))
            .fold(f64::MAX, f64::min)
    };
    pts.iter().map(near).fold(0.0, f64::max)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::recognize;

    fn sample(f: impl Fn(f64) -> (f64, f64), n: usize) -> Vec<Point> {
        (0..=n)
            .map(|i| {
                let (x, y) = f(i as f64 / n as f64);
                Point::xy(x, y)
            })
            .collect()
    }

    fn tidy(pts: &[Point]) -> Option<Figure> {
        figure_for(pts, recognize(pts).as_ref(), 2.0)
    }

    #[test]
    fn lines_triangles_and_rectangles_become_figures() {
        let line = sample(|t| (100.0 + 200.0 * t, 100.0 + 2.0 * (t * 9.0).sin()), 40);
        assert!(matches!(tidy(&line), Some(Figure::Segment { .. })));

        let tri = [(100.0, 300.0), (300.0, 310.0), (180.0, 120.0), (100.0, 300.0)];
        let pts: Vec<Point> = tri
            .windows(2)
            .flat_map(|w| sample(|t| (w[0].0 + (w[1].0 - w[0].0) * t, w[0].1 + (w[1].1 - w[0].1) * t), 20))
            .collect();
        assert!(matches!(tidy(&pts), Some(Figure::Triangle { .. })));

        let rect = Shape::Polygon {
            points: vec![
                Point::xy(0.0, 0.0),
                Point::xy(200.0, 0.0),
                Point::xy(200.0, 100.0),
                Point::xy(0.0, 100.0),
            ],
            closed: true,
            label: Some(ShapeLabel::Rectangle),
        };
        let Some(Figure::Rectangle { h, square, .. }) = from_shape(&rect) else {
            panic!("rectangle")
        };
        assert!((h - 100.0).abs() < 1e-9 && !square);
        let sq = Shape::Polygon {
            points: vec![
                Point::xy(0.0, 0.0),
                Point::xy(100.0, 0.0),
                Point::xy(100.0, 104.0),
                Point::xy(0.0, 104.0),
            ],
            closed: true,
            label: Some(ShapeLabel::Rectangle),
        };
        let Some(Figure::Rectangle { h, square, .. }) = from_shape(&sq) else {
            panic!("square")
        };
        assert!(square && (h - 100.0).abs() < 1e-9);
    }

    #[test]
    fn circles_ellipses_and_regular_polygons() {
        let circle = sample(
            |t| {
                (
                    300.0 + 80.0 * (t * std::f64::consts::TAU).cos(),
                    300.0 + 82.0 * (t * std::f64::consts::TAU).sin(),
                )
            },
            80,
        );
        let Some(Figure::Circle { c, rim }) = tidy(&circle) else {
            panic!("circle")
        };
        assert!(dist(c, Point::xy(300.0, 300.0)) < 4.0);
        assert!((dist(c, rim) - 81.0).abs() < 4.0);

        let ellipse = Shape::Ellipse {
            cx: 0.0,
            cy: 0.0,
            rx: 100.0,
            ry: 50.0,
            angle: 0.3,
            label: None,
        };
        assert!(matches!(from_shape(&ellipse), Some(Figure::Ellipse { .. })));

        let hexagon: Vec<Point> = (0..6)
            .map(|i| {
                let a = i as f64 * std::f64::consts::PI / 3.0;
                let r = if i % 2 == 0 { 100.0 } else { 96.0 };
                Point::xy(r * a.cos(), r * a.sin())
            })
            .collect();
        let shape = Shape::Polygon {
            points: hexagon,
            closed: true,
            label: None,
        };
        assert!(matches!(from_shape(&shape), Some(Figure::RegularPolygon { n: 6, .. })));
        // An uneven pentagon stays a polygon with its own corners.
        let uneven = Shape::Polygon {
            points: vec![
                Point::xy(0.0, 0.0),
                Point::xy(200.0, 0.0),
                Point::xy(220.0, 90.0),
                Point::xy(100.0, 180.0),
                Point::xy(-10.0, 60.0),
            ],
            closed: true,
            label: None,
        };
        assert!(matches!(
            from_shape(&uneven),
            Some(Figure::Polygon { closed: true, .. })
        ));
    }

    #[test]
    fn curves_are_fitted_as_quadratics_or_beziers() {
        // A parabola arc: a quadratic fits it exactly.
        let arc = sample(|t| (100.0 + 300.0 * t, 400.0 - 600.0 * t * (1.0 - t)), 60);
        let Some(Figure::Quadratic { c, .. }) = figure_for(&arc, None, 2.0) else {
            panic!("quadratic")
        };
        assert!(dist(c, Point::xy(250.0, 100.0)) < 6.0, "{c:?}");
        // An S curve needs a cubic.
        let s = sample(
            |t| (100.0 + 300.0 * t, 300.0 + 80.0 * (t * std::f64::consts::TAU).sin()),
            80,
        );
        assert!(matches!(figure_for(&s, None, 2.0), Some(Figure::Bezier { .. })));
        // A scribble fits neither and stays ink.
        let scribble = sample(|t| (100.0 + 300.0 * t, 300.0 + 40.0 * (t * 40.0).sin()), 200);
        assert_eq!(figure_for(&scribble, None, 2.0), None);
    }

    #[test]
    fn dots_become_points_and_small_strokes_stay_ink() {
        let dot = sample(|t| (50.0 + 2.0 * t, 60.0 + 1.0 * t), 5);
        let Some(Figure::Point { p }) = figure_for(&dot, None, 2.0) else {
            panic!("point")
        };
        assert!(dist(p, Point::xy(51.0, 60.5)) < 1e-9);
        // A short stroke (a letter) stays ink.
        let small = sample(|t| (50.0 + 20.0 * t, 60.0 + 3.0 * (t * 9.0).sin()), 10);
        assert_eq!(figure_for(&small, recognize(&small).as_ref(), 2.0), None);
    }

    #[test]
    fn polylines_turn_by_steps_of_fifteen_degrees() {
        // Right, then a turn of 92°, then 44°: snapped to 90° and 45°.
        let a = Point::xy(0.0, 0.0);
        let b = Point::xy(200.0, 3.0);
        let t1 = 0.015_f64.atan2(1.0) + 92f64.to_radians();
        let c = Point::xy(b.x + 150.0 * t1.cos(), b.y + 150.0 * t1.sin());
        let t2 = t1 + 44f64.to_radians();
        let d = Point::xy(c.x + 100.0 * t2.cos(), c.y + 100.0 * t2.sin());
        let out = snap_turns(&[a, b, c, d]);
        let dir = |p: Point, q: Point| (q.y - p.y).atan2(q.x - p.x).to_degrees();
        assert!(dir(out[0], out[1]).abs() < 1e-9);
        assert!((dir(out[1], out[2]) - 90.0).abs() < 1e-9);
        assert!((dir(out[2], out[3]) - 135.0).abs() < 1e-9);
        assert!((dist(out[2], out[3]) - 100.0).abs() < 1e-6);
    }
}
