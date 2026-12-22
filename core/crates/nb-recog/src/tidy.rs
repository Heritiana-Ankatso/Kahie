//! Tidy maths mode: a hand-drawn stroke becomes an exact, editable figure (see [`figure`]).
//!
//! [`crate::recognize`] reads lines, polygons and ellipses from ink and the page snaps them
//! ([`crate::snap::Snapper`]); this module turns such a shape into a [`Figure`] with handles:
//! a segment, a triangle, a rectangle or square, a regular polygon when the sides are nearly
//! equal, any other polygon or polyline (with its turns snapped to 15° steps), a circle or an
//! ellipse. A smooth open stroke that is none of those becomes a quadratic curve or, when that
//! does not fit, a cubic Bézier curve, and a curve with more bends (the graph of a function
//! with several maxima and minima, a wave) a smooth spline through a few points. A dot
//! becomes a marked point, and a straight line ending in a drawn head an arrow. A smooth stroke that
//! needs several Bézier pieces keeps the tidied curve recognition gave it.
//!
//! Behind the `tidy-maths` feature, so the mode can ship as an optional module.

use crate::figure::{spline_path, Figure, Heads, UNITS_PER_CM};
use crate::snap::snap_angle;
use crate::{corners, fits_polyline, straight_sides, Shape, ShapeLabel};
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
    if let Some(f) = arrow(&pts, l) {
        return Some(f);
    }
    match shape {
        // An open polyline and a curve can both fit a stroke: the closer one wins.
        Some(Shape::Polygon {
            points, closed: false, ..
        }) => closer(&pts, curve(&pts, l), from_shape(shape?).map(|f| (f, points.clone()))),
        // Straight sides between sharp corners (a zigzag) are a polyline, even where a
        // curve through the corners would also fit; anything rounder is a curve.
        Some(Shape::Curve { closed: false, .. }) | None => polyline(&pts, l).map(|p| p.0).or_else(|| curve(&pts, l)),
        Some(s) => from_shape(s).or_else(|| curve(&pts, l)),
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
    // Sharp corners only: a wave the simplifier cut into pieces is a curve, not a polyline.
    let sharp = straight_sides(pts, &poly);
    ((3..=9).contains(&poly.len()) && fits_polyline(pts, &poly, l) && close && sharp).then(|| {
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
    if max_dev(pts, |t| cubic(p0, c0, c1, p1, t)) <= tol {
        return Some(Figure::Bezier {
            p0,
            c0,
            c1,
            p1,
            heads: Heads::None,
        });
    }
    spline(pts, tol)
}

/// Most points a spline from a stroke gets (a graph with about six bends).
const MAX_KNOTS: usize = 14;

/// A smooth spline through as few points of the stroke as follow it within `tol`: points
/// are added where the stroke is furthest from the spline, then dropped where they are not
/// needed. None for a stroke that needs more than [`MAX_KNOTS`] (a scribble).
fn spline(pts: &[Point], tol: f64) -> Option<Figure> {
    let n = pts.len();
    if n < 4 {
        return None;
    }
    let dev_of = |idx: &[usize]| -> (usize, f64) {
        let knots: Vec<Point> = idx.iter().map(|&i| pts[i]).collect();
        let path = spline_path(&knots);
        pts.iter()
            .enumerate()
            .map(|(i, p)| (i, dist_to_path(p, &path)))
            .fold((0, 0.0), |b, x| if x.1 > b.1 { x } else { b })
    };
    let mut idx = vec![0, n - 1];
    loop {
        let (worst, d) = dev_of(&idx);
        if d <= tol {
            break;
        }
        if idx.len() >= MAX_KNOTS || idx.contains(&worst) {
            return None;
        }
        let at = idx.partition_point(|&i| i < worst);
        idx.insert(at, worst);
    }
    // Fewer points are easier to drag: drop each one the curve does not need.
    let mut k = 1;
    while k + 1 < idx.len() {
        let mut fewer = idx.clone();
        fewer.remove(k);
        if dev_of(&fewer).1 <= tol {
            idx = fewer;
        } else {
            k += 1;
        }
    }
    Some(Figure::Spline {
        points: idx.iter().map(|&i| pts[i]).collect(),
    })
}

/// Distance from `p` to the polyline `path`.
fn dist_to_path(p: &Point, path: &[Point]) -> f64 {
    path.windows(2)
        .map(|w| nb_ink::dist_to_segment(*p, w[0], w[1]))
        .fold(f64::MAX, f64::min)
}

/// A straight line drawn with its head in the same stroke: the shaft, then one wing (a hook)
/// or both (back to the tip between them), each short and turned back 15° to 75° from the
/// shaft. The arrow keeps the shaft, its direction snapped to 15° steps.
fn arrow(pts: &[Point], l: f64) -> Option<Figure> {
    let poly = corners(pts, l);
    if !(3..=5).contains(&poly.len()) {
        return None;
    }
    let (tail, tip) = (poly[0], poly[1]);
    let shaft = dist(tail, tip);
    if shaft < 0.55 * l || shaft < MIN_LENGTH {
        return None;
    }
    // The shaft is straight up to the tip.
    let k = pts.iter().position(|p| p.x == tip.x && p.y == tip.y)?;
    let bent = pts[..=k]
        .iter()
        .map(|p| nb_ink::dist_to_segment(*p, tail, tip))
        .fold(0.0, f64::max);
    if bent > (0.04 * shaft).max(4.0) {
        return None;
    }
    let back = (tail.x - tip.x, tail.y - tip.y);
    let angle_from_back = |w: Point| {
        let d = (w.x - tip.x, w.y - tip.y);
        let c = (back.0 * d.0 + back.1 * d.1) / (back.0.hypot(back.1) * d.0.hypot(d.1)).max(1e-9);
        c.clamp(-1.0, 1.0).acos().to_degrees()
    };
    let head = &poly[2..];
    // Every point after the tip stays near it (the head), and the wings point back.
    if pts[k..].iter().any(|p| dist(*p, tip) > 0.4 * shaft) {
        return None;
    }
    let wings: Vec<Point> = head.iter().copied().filter(|w| dist(*w, tip) > 0.08 * shaft).collect();
    let near_tip = head.iter().filter(|w| dist(**w, tip) <= 0.08 * shaft).count();
    let ok = matches!((wings.len(), near_tip), (1, 0) | (2, 1))
        && wings.iter().all(|w| (15.0..=75.0).contains(&angle_from_back(*w)));
    if !ok {
        return None;
    }
    Some(Figure::Segment {
        a: tail,
        b: snap_angle(tail, tip, STEP, TOLERANCE),
        heads: Heads::End,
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
        // A scribble (going back and forth over itself) fits nothing and stays ink.
        let scribble = sample(
            |t| {
                (
                    100.0 + 150.0 * (t * 23.0).sin() + 40.0 * t,
                    300.0 + 40.0 * (t * 31.0).sin(),
                )
            },
            300,
        );
        assert_eq!(figure_for(&scribble, None, 2.0), None);
    }

    /// A hand-drawn stroke: `f` sampled, with a small wobble like a hand's.
    fn hand(f: impl Fn(f64) -> (f64, f64), n: usize) -> Vec<Point> {
        sample(
            |t| {
                let (x, y) = f(t);
                (x + 0.8 * (t * 37.0).sin(), y + 0.8 * (t * 53.0).cos())
            },
            n,
        )
    }

    #[test]
    fn curves_with_many_bends_become_one_smooth_spline() {
        use std::f64::consts::TAU;
        // Up-down-up-down and beyond (two and three periods of a wave), and the graph of a
        // function with two extrema (x³ − x), each with recognition first as the app does.
        let waves = [
            hand(|t| (100.0 + 400.0 * t, 300.0 - 60.0 * (t * 2.0 * TAU).sin()), 160),
            hand(|t| (100.0 + 450.0 * t, 300.0 - 50.0 * (t * 3.0 * TAU).sin()), 220),
            hand(
                |t| {
                    let x = -1.5 + 3.0 * t;
                    (300.0 + 120.0 * x, 300.0 - 60.0 * (x * x * x - x))
                },
                150,
            ),
        ];
        for (i, w) in waves.iter().enumerate() {
            let shape = recognize(w);
            assert!(
                matches!(shape, Some(Shape::Curve { closed: false, .. })),
                "wave {i}: tidied as one smooth curve, got {shape:?}"
            );
            let f = figure_for(w, shape.as_ref(), 2.0);
            let Some(fig) = f else { panic!("wave {i}: a figure") };
            assert!(
                matches!(
                    fig,
                    Figure::Spline { .. } | Figure::Bezier { .. } | Figure::Quadratic { .. }
                ),
                "wave {i}: a smooth curve, not joined segments: {fig:?}"
            );
            // It follows the stroke closely and keeps few handles.
            let path = fig.paths().concat();
            let l = path_length(w);
            assert!(
                max_dev_path(w, &path) <= 0.035 * l + 1e-6,
                "wave {i} follows the stroke"
            );
            assert!(fig.handles().len() <= 12, "wave {i}: {} handles", fig.handles().len());
        }
    }

    #[test]
    fn asymptote_curves_brackets_and_s_curves_are_smooth() {
        // A branch of 1/x, a bracket "(", and an S curve.
        let hyper = hand(
            |t| {
                let x = 0.25 + 3.75 * t;
                (100.0 + 80.0 * x, 100.0 + 300.0 - 80.0 / x)
            },
            120,
        );
        let bracket = hand(
            |t| (200.0 - 40.0 * (t * std::f64::consts::PI).sin(), 100.0 + 160.0 * t),
            60,
        );
        let s = hand(
            |t| (100.0 + 300.0 * t, 300.0 + 80.0 * (t * std::f64::consts::TAU).sin()),
            100,
        );
        for (name, w) in [("1/x", hyper), ("bracket", bracket), ("S", s)] {
            let f = figure_for(&w, recognize(&w).as_ref(), 2.0);
            assert!(
                matches!(
                    f,
                    Some(Figure::Quadratic { .. } | Figure::Bezier { .. } | Figure::Spline { .. })
                ),
                "{name}: {f:?}"
            );
        }
    }

    #[test]
    fn arrows_axes_and_zigzags() {
        // An arrow in one stroke: the shaft, then a hook back, or both wings.
        let line =
            |a: (f64, f64), b: (f64, f64), n: usize| sample(move |t| (a.0 + (b.0 - a.0) * t, a.1 + (b.1 - a.1) * t), n);
        let mut hook = line((100.0, 300.0), (400.0, 302.0), 60);
        hook.extend(line((400.0, 302.0), (370.0, 285.0), 10));
        assert!(
            matches!(tidy(&hook), Some(Figure::Segment { heads: Heads::End, .. })),
            "{:?}",
            tidy(&hook)
        );
        let mut both = line((100.0, 300.0), (400.0, 300.0), 60);
        both.extend(line((400.0, 300.0), (372.0, 282.0), 10));
        both.extend(line((372.0, 282.0), (400.0, 300.0), 10));
        both.extend(line((400.0, 300.0), (372.0, 318.0), 10));
        let Some(Figure::Segment {
            a,
            b,
            heads: Heads::End,
        }) = tidy(&both)
        else {
            panic!("arrow with two wings: {:?}", tidy(&both))
        };
        assert!(dist(a, Point::xy(100.0, 300.0)) < 1.0 && (b.y - a.y).abs() < 1e-9);
        // Axes drawn as an L: a polyline with a right angle.
        let mut axes = line((100.0, 100.0), (101.0, 400.0), 60);
        axes.extend(line((101.0, 400.0), (420.0, 398.0), 60));
        let Some(Figure::Polygon { points, closed: false }) = tidy(&axes) else {
            panic!("axes: {:?}", tidy(&axes))
        };
        let (p, q, r) = (points[0], points[1], points[2]);
        let dotp = (p.x - q.x) * (r.x - q.x) + (p.y - q.y) * (r.y - q.y);
        assert!(dotp.abs() < 1e-6, "a right angle");
        // A sharp zigzag stays a polyline: its corners are real.
        let mut zig = line((100.0, 300.0), (180.0, 150.0), 30);
        zig.extend(line((180.0, 150.0), (260.0, 300.0), 30));
        zig.extend(line((260.0, 300.0), (340.0, 150.0), 30));
        zig.extend(line((340.0, 150.0), (420.0, 300.0), 30));
        assert!(
            matches!(tidy(&zig), Some(Figure::Polygon { closed: false, .. })),
            "{:?}",
            tidy(&zig)
        );
        // A tick mark (a few millimetres) stays ink.
        let tick = line((200.0, 300.0), (200.0, 310.0), 6);
        assert_eq!(tidy(&tick), None);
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
