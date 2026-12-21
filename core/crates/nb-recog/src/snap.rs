//! Snapping and alignment (E2.9): grid, key points of other shapes and angles.
//!
//! Applied to recognised shapes when they are tidied: a vertex or line end close to a key
//! point (line ends and midpoints, polygon corners, ellipse centres) moves onto it, else onto
//! the nearest grid node; a line whose ends did not snap to points is turned to the nearest
//! multiple of the angle step when it is close to one. Tangents: a line that nearly touches a
//! circle is moved to touch it exactly, a line drawn from a snapped point is turned to the
//! tangent from that point, and a circle that nearly touches a line is resized to touch it.
//! Raw ink is never changed (ADR-0003): only the shape interpretation moves.

use crate::Shape;
use nb_ink::{dist, Point};
use std::f64::consts::PI;

const DEG: f64 = PI / 180.0;

/// Grid spacing (page units) of a paper template, if it has a grid to snap to.
pub fn grid_step(template: &str) -> Option<f64> {
    match template {
        "grid" | "dots" | "axes" => Some(24.0),
        // Millimetre paper: snap to half centimetres.
        "graph" | "graph_red" | "graph_grey" | "squares5" => Some(794.0 / 210.0 * 5.0),
        // Seyès: the 8 mm squares.
        "seyes" => Some(794.0 / 210.0 * 8.0),
        _ => None,
    }
}

/// What a point snapped to.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SnapKind {
    None,
    Point,
    Grid,
}

/// Snapping settings and the key points of the page.
#[derive(Clone, Debug)]
pub struct Snapper {
    /// Grid spacing, if the page has a grid.
    pub grid: Option<f64>,
    /// Key points of the other shapes on the page.
    pub points: Vec<Point>,
    /// Capture radius in page units (larger when zoomed out).
    pub radius: f64,
    /// Angle step for lines, in degrees (0 = no angle snapping).
    pub angle_step: f64,
    /// How close (degrees) a line must be to a multiple of the step to turn.
    pub angle_tolerance: f64,
    /// Circles of the other tidied shapes, for tangents.
    pub circles: Vec<Circle>,
    /// Segments of the other tidied lines, for circles that touch them.
    pub lines: Vec<(Point, Point)>,
}

/// A circle (an ellipse whose radii are nearly equal) that lines can be tangent to.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Circle {
    pub cx: f64,
    pub cy: f64,
    pub r: f64,
}

impl Circle {
    /// The circle of an ellipse shape, if its radii differ by less than 10 %.
    pub fn of(shape: &Shape) -> Option<Circle> {
        match shape {
            Shape::Ellipse { cx, cy, rx, ry, .. } if (rx - ry).abs() <= 0.1 * rx.max(*ry) && rx.min(*ry) > 1.0 => {
                Some(Circle {
                    cx: *cx,
                    cy: *cy,
                    r: (rx + ry) / 2.0,
                })
            }
            Shape::Figure(f) => f.as_circle().map(|(c, r)| Circle { cx: c.x, cy: c.y, r }),
            _ => None,
        }
    }
}

/// Distance of `c` from the infinite line a–b, signed (positive on the left of a→b in
/// screen coordinates), and the position of its foot along the segment (0 at a, 1 at b).
fn line_offset(a: Point, b: Point, c: (f64, f64)) -> Option<(f64, f64)> {
    let (ux, uy) = (b.x - a.x, b.y - a.y);
    let len = ux.hypot(uy);
    if len < 1e-9 {
        return None;
    }
    let (px, py) = (c.0 - a.x, c.1 - a.y);
    Some(((px * -uy + py * ux) / len, (px * ux + py * uy) / (len * len)))
}

/// Angle between two directions in degrees, 0–180.
fn angle_between(a: f64, b: f64) -> f64 {
    let d = (a - b).rem_euclid(2.0 * PI);
    d.min(2.0 * PI - d) / DEG
}

/// Turn the line from `from` to `to` about `from` onto the tangent to a circle, if its
/// direction is within `tolerance` degrees of one of the two tangents from `from`.
pub fn tangent_from_point(from: Point, to: Point, circles: &[Circle], tolerance: f64) -> Option<Point> {
    let len = (to.x - from.x).hypot(to.y - from.y);
    if len < 1e-9 {
        return None;
    }
    let phi = (to.y - from.y).atan2(to.x - from.x);
    let mut best: Option<(f64, f64)> = None; // (difference, direction)
    for c in circles {
        let d = (c.cx - from.x).hypot(c.cy - from.y);
        if d <= c.r * 1.02 {
            continue; // on or inside the circle: no tangent from here
        }
        let (theta, alpha) = ((c.cy - from.y).atan2(c.cx - from.x), (c.r / d).asin());
        for dir in [theta - alpha, theta + alpha] {
            let diff = angle_between(phi, dir);
            if diff <= tolerance && best.is_none_or(|(b, _)| diff < b) {
                best = Some((diff, dir));
            }
        }
    }
    best.map(|(_, dir)| Point::xy(from.x + len * dir.cos(), from.y + len * dir.sin()))
}

/// Move the line a–b sideways so that it touches a circle it nearly touches (within `radius`
/// page units, with the contact point on or just beyond the segment).
pub fn tangent_by_shift(a: Point, b: Point, circles: &[Circle], radius: f64) -> Option<(Point, Point)> {
    let mut best: Option<(f64, f64)> = None; // (gap, shift along the normal)
    let len = (b.x - a.x).hypot(b.y - a.y);
    for c in circles {
        let (d, t) = line_offset(a, b, (c.cx, c.cy))?;
        let gap = (d.abs() - c.r).abs();
        if gap <= radius && (-0.15..=1.15).contains(&t) && best.is_none_or(|(g, _)| gap < g) {
            best = Some((gap, d - d.signum() * c.r));
        }
    }
    let (_, shift) = best?;
    // Unit normal pointing to the side where the centre is (positive offset).
    let (nx, ny) = (-(b.y - a.y) / len, (b.x - a.x) / len);
    Some((
        Point::xy(a.x + nx * shift, a.y + ny * shift),
        Point::xy(b.x + nx * shift, b.y + ny * shift),
    ))
}

impl Snapper {
    pub fn new(grid: Option<f64>, points: Vec<Point>, radius: f64) -> Self {
        Self {
            grid,
            points,
            radius,
            angle_step: 15.0,
            angle_tolerance: 6.0,
            circles: vec![],
            lines: vec![],
        }
    }

    /// The same snapper that also makes lines and circles tangent to the given circles and
    /// line segments.
    pub fn with_tangents(mut self, circles: Vec<Circle>, lines: Vec<(Point, Point)>) -> Self {
        self.circles = circles;
        self.lines = lines;
        self
    }

    /// A line that nearly touches a circle is made tangent: turned about an end that snapped
    /// to a point or the grid, else moved sideways.
    fn tangent(&self, a: Point, b: Point, ka: SnapKind, kb: SnapKind) -> (Point, Point) {
        if self.circles.is_empty() || (ka == SnapKind::Point && kb == SnapKind::Point) {
            return (a, b);
        }
        let tol = self.angle_tolerance;
        if ka != SnapKind::None {
            if let Some(b2) = tangent_from_point(a, b, &self.circles, tol) {
                return (a, b2);
            }
        }
        if kb != SnapKind::None {
            if let Some(a2) = tangent_from_point(b, a, &self.circles, tol) {
                return (a2, b);
            }
        }
        if ka == SnapKind::None && kb == SnapKind::None {
            if let Some(moved) = tangent_by_shift(a, b, &self.circles, self.radius) {
                return moved;
            }
        }
        (a, b)
    }

    /// A circle that nearly touches a line segment is resized to touch it.
    fn touch_lines(&self, cx: f64, cy: f64, r: f64) -> f64 {
        let mut best: Option<(f64, f64)> = None; // (gap, new radius)
        for (a, b) in &self.lines {
            let Some((d, t)) = line_offset(*a, *b, (cx, cy)) else {
                continue;
            };
            let gap = (d.abs() - r).abs();
            if gap <= self.radius && (-0.15..=1.15).contains(&t) && best.is_none_or(|(g, _)| gap < g) {
                best = Some((gap, d.abs()));
            }
        }
        best.map_or(r, |(_, r)| r)
    }

    /// Snap one point: the nearest key point within the radius, else the nearest grid node
    /// within the radius.
    pub fn point(&self, p: Point) -> (Point, SnapKind) {
        let best = self
            .points
            .iter()
            .map(|k| (dist(*k, p), *k))
            .filter(|(d, _)| *d <= self.radius)
            .min_by(|a, b| a.0.total_cmp(&b.0));
        if let Some((_, k)) = best {
            return (Point::xy(k.x, k.y), SnapKind::Point);
        }
        if let Some(g) = self.grid.filter(|g| *g > 0.0) {
            let q = Point::xy((p.x / g).round() * g, (p.y / g).round() * g);
            if dist(q, p) <= self.radius {
                return (q, SnapKind::Grid);
            }
        }
        (p, SnapKind::None)
    }

    /// Turn `b` around `a` onto the nearest multiple of the angle step, if close to one.
    pub fn angle(&self, a: Point, b: Point) -> Point {
        snap_angle(a, b, self.angle_step, self.angle_tolerance)
    }

    /// The shape with its vertices, ends or centre snapped.
    pub fn shape(&self, shape: &Shape) -> Shape {
        match shape {
            Shape::Line { a, b } => {
                let (a2, ka) = self.point(*a);
                let (b2, kb) = self.point(*b);
                // Two key points: the line joins them exactly.
                if ka == SnapKind::Point && kb == SnapKind::Point {
                    return Shape::Line { a: a2, b: b2 };
                }
                let line = |a: Point, b: Point| {
                    let (a, b) = self.tangent(a, b, ka, kb);
                    Shape::Line { a, b }
                };
                // Otherwise keep the anchored end and turn the other to a round angle,
                // unless it snapped to a point itself.
                match (ka, kb) {
                    (_, SnapKind::Point) => {
                        let a3 = self.angle(b2, a2);
                        // A tangent from the snapped end wins over a round angle.
                        match tangent_from_point(b2, a2, &self.circles, self.angle_tolerance) {
                            Some(t) => line(t, b2),
                            None => line(a3, b2),
                        }
                    }
                    _ => {
                        let turned = self.angle(a2, *b);
                        let b3 = if turned == *b { b2 } else { turned };
                        match (ka != SnapKind::None)
                            .then(|| tangent_from_point(a2, *b, &self.circles, self.angle_tolerance))
                            .flatten()
                        {
                            Some(t) => line(a2, t),
                            None => line(a2, b3),
                        }
                    }
                }
            }
            Shape::Polygon { points, closed, label } => Shape::Polygon {
                points: points.iter().map(|p| self.point(*p).0).collect(),
                closed: *closed,
                label: *label,
            },
            Shape::Ellipse {
                cx,
                cy,
                rx,
                ry,
                angle,
                label,
            } => {
                let (c, _) = self.point(Point::xy(*cx, *cy));
                // A circle that nearly touches a line is resized to be tangent to it.
                let tangent_r = Circle::of(shape).map(|k| self.touch_lines(c.x, c.y, k.r));
                let (rx, ry) = match (tangent_r, Circle::of(shape)) {
                    (Some(r), Some(k)) if (r - k.r).abs() > 1e-9 => (r, r),
                    _ => (*rx, *ry),
                };
                Shape::Ellipse {
                    cx: c.x,
                    cy: c.y,
                    rx,
                    ry,
                    angle: *angle,
                    label: *label,
                }
            }
            // Drawn figures are exact already; their points snap while they are drawn.
            Shape::Curve { .. } | Shape::Figure(_) => shape.clone(),
        }
    }
}

/// Turn `b` around `a` onto the nearest multiple of `step` degrees if within `tolerance`.
pub fn snap_angle(a: Point, b: Point, step: f64, tolerance: f64) -> Point {
    if step <= 0.0 {
        return b;
    }
    let (dx, dy) = (b.x - a.x, b.y - a.y);
    let len = dx.hypot(dy);
    if len < 1e-9 {
        return b;
    }
    let ang = dy.atan2(dx) / DEG;
    let target = (ang / step).round() * step;
    if (ang - target).abs() > tolerance {
        return b;
    }
    let t = target * DEG;
    Point::xy(a.x + len * t.cos(), a.y + len * t.sin())
}

/// Key points of a shape: line ends and midpoint, polygon corners (and side midpoints),
/// ellipse centre.
pub fn key_points(shape: &Shape) -> Vec<Point> {
    let mid = |a: Point, b: Point| Point::xy((a.x + b.x) / 2.0, (a.y + b.y) / 2.0);
    match shape {
        Shape::Line { a, b } => vec![*a, *b, mid(*a, *b)],
        Shape::Polygon { points, closed, .. } => {
            let mut v = points.clone();
            let n = points.len();
            let sides = if *closed { n } else { n.saturating_sub(1) };
            for i in 0..sides {
                v.push(mid(points[i], points[(i + 1) % n]));
            }
            v
        }
        Shape::Ellipse { cx, cy, .. } => vec![Point::xy(*cx, *cy)],
        Shape::Curve { points, closed } => match (points.first(), points.last()) {
            (Some(a), Some(b)) if !closed => vec![*a, *b],
            _ => vec![],
        },
        Shape::Figure(f) => f.key_points(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn near(a: Point, x: f64, y: f64) -> bool {
        (a.x - x).abs() < 1e-6 && (a.y - y).abs() < 1e-6
    }

    #[test]
    fn points_beat_grid_and_grid_is_used_within_radius() {
        let s = Snapper::new(Some(24.0), vec![Point::xy(50.0, 50.0)], 8.0);
        assert_eq!(s.point(Point::xy(46.0, 53.0)).1, SnapKind::Point);
        assert!(near(s.point(Point::xy(46.0, 53.0)).0, 50.0, 50.0));
        let (g, k) = s.point(Point::xy(97.0, 118.0));
        assert_eq!(k, SnapKind::Grid);
        assert!(near(g, 96.0, 120.0));
        assert_eq!(s.point(Point::xy(108.0, 108.0)).1, SnapKind::None, "between nodes");
        assert_eq!(
            Snapper::new(None, vec![], 8.0).point(Point::xy(97.0, 118.0)).1,
            SnapKind::None
        );
    }

    #[test]
    fn lines_turn_to_round_angles_or_join_key_points() {
        let s = Snapper::new(None, vec![], 8.0);
        let Shape::Line { a, b } = s.shape(&Shape::Line {
            a: Point::xy(0.0, 0.0),
            b: Point::xy(100.0, 4.0),
        }) else {
            unreachable!()
        };
        assert!(near(a, 0.0, 0.0));
        assert!(
            (b.y).abs() < 1e-9 && (b.x - 100.08).abs() < 0.01,
            "horizontal, same length"
        );
        // 30° is a multiple of 15°; 37° is not close enough to 30 or 45.
        let p = snap_angle(
            Point::xy(0.0, 0.0),
            Point::xy(100.0 * (32.0 * DEG).cos(), 100.0 * (32.0 * DEG).sin()),
            15.0,
            6.0,
        );
        assert!((p.y.atan2(p.x) / DEG - 30.0).abs() < 1e-9);
        let q = Point::xy(100.0 * (37.5 * DEG).cos(), 100.0 * (37.5 * DEG).sin());
        assert_eq!(snap_angle(Point::xy(0.0, 0.0), q, 15.0, 6.0), q);

        let keys = vec![Point::xy(0.0, 0.0), Point::xy(200.0, 37.0)];
        let s = Snapper::new(None, keys, 8.0);
        let Shape::Line { a, b } = s.shape(&Shape::Line {
            a: Point::xy(3.0, -2.0),
            b: Point::xy(196.0, 40.0),
        }) else {
            unreachable!()
        };
        assert!(near(a, 0.0, 0.0) && near(b, 200.0, 37.0), "joins both points exactly");
    }

    #[test]
    fn polygons_and_circles_snap_to_corners_and_centres() {
        let tri = Shape::Polygon {
            points: vec![Point::xy(0.0, 0.0), Point::xy(100.0, 0.0), Point::xy(50.0, 80.0)],
            closed: true,
            label: None,
        };
        let keys = key_points(&tri);
        assert_eq!(keys.len(), 6, "corners and side midpoints");
        let s = Snapper::new(None, keys, 10.0);
        let Shape::Polygon { points, .. } = s.shape(&Shape::Polygon {
            points: vec![Point::xy(103.0, 4.0), Point::xy(150.0, 2.0), Point::xy(52.0, 77.0)],
            closed: true,
            label: None,
        }) else {
            unreachable!()
        };
        assert!(near(points[0], 100.0, 0.0) && near(points[2], 50.0, 80.0));
        assert!(near(points[1], 150.0, 2.0), "nothing near");
        let Shape::Ellipse { cx, cy, rx, .. } = s.shape(&Shape::Ellipse {
            cx: 48.0,
            cy: 3.0,
            rx: 30.0,
            ry: 30.0,
            angle: 0.0,
            label: None,
        }) else {
            unreachable!()
        };
        assert_eq!((cx, cy, rx), (50.0, 0.0, 30.0), "centre on the side midpoint");
        assert_eq!(grid_step("graph").map(|g| g.round()), Some(19.0));
    }

    fn circle_at(cx: f64, cy: f64, r: f64) -> Shape {
        Shape::Ellipse {
            cx,
            cy,
            rx: r,
            ry: r,
            angle: 0.0,
            label: None,
        }
    }

    #[test]
    fn a_line_that_nearly_touches_a_circle_becomes_tangent() {
        let c = Circle::of(&circle_at(200.0, 200.0, 50.0)).unwrap();
        assert!(Circle::of(&Shape::Ellipse {
            cx: 0.0,
            cy: 0.0,
            rx: 50.0,
            ry: 30.0,
            angle: 0.0,
            label: None
        })
        .is_none());
        let s = Snapper::new(None, vec![], 8.0).with_tangents(vec![c], vec![]);
        // A horizontal line 5 units below the circle's bottom (y = 250): moves up to touch it.
        let Shape::Line { a, b } = s.shape(&Shape::Line {
            a: Point::xy(120.0, 255.0),
            b: Point::xy(300.0, 255.0),
        }) else {
            unreachable!()
        };
        assert!(near(a, 120.0, 250.0) && near(b, 300.0, 250.0), "{a:?} {b:?}");
        // Too far: untouched.
        let Shape::Line { a, .. } = s.shape(&Shape::Line {
            a: Point::xy(120.0, 270.0),
            b: Point::xy(300.0, 270.0),
        }) else {
            unreachable!()
        };
        assert!(near(a, 120.0, 270.0));
        // A line that passes the circle's side, nowhere near the contact point, is left alone.
        let Shape::Line { a, .. } = s.shape(&Shape::Line {
            a: Point::xy(400.0, 255.0),
            b: Point::xy(500.0, 255.0),
        }) else {
            unreachable!()
        };
        assert!(near(a, 400.0, 255.0));
    }

    #[test]
    fn a_line_from_a_snapped_point_turns_to_the_tangent() {
        // Circle centre (200, 0), radius 100; from P = (0, 0) the tangents leave at ±30°.
        let c = Circle {
            cx: 200.0,
            cy: 0.0,
            r: 100.0,
        };
        let p = Point::xy(0.0, 0.0);
        let q = tangent_from_point(
            p,
            Point::xy(180.0 * (33.0 * DEG).cos(), 180.0 * (33.0 * DEG).sin()),
            &[c],
            6.0,
        )
        .unwrap();
        let ang = q.y.atan2(q.x) / DEG;
        assert!((ang - 30.0).abs() < 1e-9, "{ang}");
        assert!(((q.x.hypot(q.y)) - 180.0).abs() < 1e-9, "length kept");
        // The tangent really touches: distance from the centre to the line is r.
        let (d, _) = line_offset(p, q, (200.0, 0.0)).unwrap();
        assert!((d.abs() - 100.0).abs() < 1e-9);
        assert!(
            tangent_from_point(p, Point::xy(150.0, 60.0), &[c], 6.0).is_none(),
            "45° is no tangent"
        );
        // Through the shape snapper: the line's first end snaps to a key point of another shape.
        let s = Snapper::new(None, vec![p], 8.0).with_tangents(vec![c], vec![]);
        let Shape::Line { a, b } = s.shape(&Shape::Line {
            a: Point::xy(2.0, -3.0),
            b: Point::xy(180.0 * (33.0 * DEG).cos(), 180.0 * (33.0 * DEG).sin()),
        }) else {
            unreachable!()
        };
        assert!(near(a, 0.0, 0.0));
        assert!(
            (line_offset(a, b, (200.0, 0.0)).unwrap().0.abs() - 100.0).abs() < 1e-6,
            "tangent"
        );
        // Inside the circle there is no tangent.
        assert!(tangent_from_point(Point::xy(200.0, 0.0), Point::xy(300.0, 5.0), &[c], 6.0).is_none());
    }

    #[test]
    fn a_circle_that_nearly_touches_a_line_is_resized_to_touch_it() {
        let line = (Point::xy(0.0, 100.0), Point::xy(400.0, 100.0));
        let s = Snapper::new(None, vec![], 8.0).with_tangents(vec![], vec![line]);
        // Centre (200, 40), radius 54: bottom at y = 94, 6 above the line → radius 60.
        let Shape::Ellipse { rx, ry, cy, .. } = s.shape(&circle_at(200.0, 40.0, 54.0)) else {
            unreachable!()
        };
        assert_eq!((rx, ry, cy), (60.0, 60.0, 40.0));
        // Beyond the end of the line: not touched.
        let Shape::Ellipse { rx, .. } = s.shape(&circle_at(600.0, 40.0, 54.0)) else {
            unreachable!()
        };
        assert_eq!(rx, 54.0);
    }
}
