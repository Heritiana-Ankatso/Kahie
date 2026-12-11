//! Virtual instruments (E2.10): ruler, compass, protractor and set squares.
//!
//! An instrument lies on the page; a stroke that starts close to its drawing edge is guided:
//! each point is moved onto the edge (ruler, and each of the three sides of a set square), the
//! circle (compass) or a ray at a whole number of degrees from the centre (protractor). Readings (length in cm, angle in degrees) are
//! computed here so that every client shows the same values.
//!
//! Page units: A4 is 794 units wide for 210 mm, so 1 cm = 794 / 21 ≈ 37.8 units.

use nb_ink::Point;
use std::f64::consts::PI;

/// Page units per centimetre.
pub const UNITS_PER_CM: f64 = 794.0 / 21.0;
const DEG: f64 = PI / 180.0;

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Instrument {
    /// A straight edge from (x, y), `length` long, turned by `angle` (radians); the drawing
    /// edge is the segment itself.
    Ruler { x: f64, y: f64, angle: f64, length: f64 },
    /// A compass: centre and opening.
    Compass { cx: f64, cy: f64, r: f64 },
    /// A half-disc protractor: centre of its baseline, baseline direction (radians), radius.
    Protractor { cx: f64, cy: f64, angle: f64, r: f64 },
    /// A set square (équerre): the right angle is at (x, y); one leg, `size` long, points along
    /// `angle`, the other leg is perpendicular to it on the side the ruler's body is
    /// (clockwise on screen). `sixty`: the 30°-60°-90° square, whose other leg is `size / √3`;
    /// else the 45° square with two legs of `size`.
    SetSquare {
        x: f64,
        y: f64,
        angle: f64,
        size: f64,
        sixty: bool,
    },
}

/// Width of the ruler's body, from its drawing edge (page units); only used to know where the
/// ruler is on the page.
pub const RULER_WIDTH: f64 = 64.0;

/// Distance from `p` to the segment a–b and the position of its foot along it, in page units
/// from `a`, clamped to the segment.
fn segment_distance(a: Point, b: Point, p: Point) -> (f64, f64) {
    let (ux, uy) = (b.x - a.x, b.y - a.y);
    let len = ux.hypot(uy).max(1e-9);
    let t = (((p.x - a.x) * ux + (p.y - a.y) * uy) / len).clamp(0.0, len);
    let (fx, fy) = (a.x + t * ux / len, a.y + t * uy / len);
    ((p.x - fx).hypot(p.y - fy), t)
}

impl Instrument {
    /// Whether a stroke starting at `p` should follow the instrument (`tol` in page units).
    pub fn captures(&self, p: Point, tol: f64) -> bool {
        match *self {
            Instrument::Ruler { .. } => {
                let (q, t) = self.ruler_project(p);
                let len = self.ruler_len();
                (-tol..=len + tol).contains(&t) && (q.x - p.x).hypot(q.y - p.y) <= tol
            }
            Instrument::Compass { cx, cy, r } => ((p.x - cx).hypot(p.y - cy) - r).abs() <= tol,
            Instrument::Protractor { cx, cy, .. } => (p.x - cx).hypot(p.y - cy) <= tol,
            Instrument::SetSquare { .. } => self.nearest_edge(p).is_some_and(|(_, d, _)| d <= tol),
        }
    }

    /// The three sides of a set square as segments: the leg along `angle`, the other leg and
    /// the hypotenuse; empty for the other instruments.
    pub fn edges(&self) -> Vec<(Point, Point)> {
        let Instrument::SetSquare {
            x,
            y,
            angle,
            size,
            sixty,
        } = *self
        else {
            return vec![];
        };
        let leg2 = if sixty { size / 3f64.sqrt() } else { size };
        let (c, s) = (angle.cos(), angle.sin());
        let v0 = Point::xy(x, y);
        let v1 = Point::xy(x + size * c, y + size * s);
        let v2 = Point::xy(x - leg2 * s, y + leg2 * c);
        vec![(v0, v1), (v0, v2), (v1, v2)]
    }

    /// The set square's side nearest to `p`: its index in [`Instrument::edges`], the distance
    /// and the position along it (page units from its first end).
    fn nearest_edge(&self, p: Point) -> Option<(usize, f64, f64)> {
        self.edges()
            .iter()
            .enumerate()
            .map(|(i, (a, b))| {
                let (d, t) = segment_distance(*a, *b, p);
                (i, d, t)
            })
            .min_by(|a, b| a.1.total_cmp(&b.1))
    }

    /// The smallest box (x0, y0, x1, y1) around the instrument on the page.
    pub fn bounds(&self) -> (f64, f64, f64, f64) {
        let pts: Vec<Point> = match *self {
            Instrument::Ruler { x, y, angle, length } => {
                let (c, s) = (angle.cos(), angle.sin());
                let (nx, ny) = (-s * RULER_WIDTH, c * RULER_WIDTH);
                let end = (x + length * c, y + length * s);
                vec![
                    Point::xy(x, y),
                    Point::xy(end.0, end.1),
                    Point::xy(x + nx, y + ny),
                    Point::xy(end.0 + nx, end.1 + ny),
                ]
            }
            Instrument::Compass { cx, cy, r } => vec![Point::xy(cx - r, cy - r), Point::xy(cx + r, cy + r)],
            Instrument::Protractor { cx, cy, angle, r } => (0..=12)
                .map(|i| {
                    // The half disc is above its baseline: sample the arc in the baseline's frame.
                    let a = angle - PI * i as f64 / 12.0;
                    Point::xy(cx + r * a.cos(), cy + r * a.sin())
                })
                .collect(),
            Instrument::SetSquare { .. } => self.edges().iter().flat_map(|(a, b)| [*a, *b]).collect(),
        };
        let x0 = pts.iter().map(|p| p.x).fold(f64::INFINITY, f64::min);
        let y0 = pts.iter().map(|p| p.y).fold(f64::INFINITY, f64::min);
        let x1 = pts.iter().map(|p| p.x).fold(f64::NEG_INFINITY, f64::max);
        let y1 = pts.iter().map(|p| p.y).fold(f64::NEG_INFINITY, f64::max);
        (x0, y0, x1, y1)
    }

    fn ruler_len(&self) -> f64 {
        match *self {
            Instrument::Ruler { length, .. } => length,
            _ => 0.0,
        }
    }

    /// Projection on the ruler's edge and its position along it (unclamped).
    fn ruler_project(&self, p: Point) -> (Point, f64) {
        let Instrument::Ruler { x, y, angle, .. } = *self else {
            return (p, 0.0);
        };
        let (c, s) = (angle.cos(), angle.sin());
        let t = (p.x - x) * c + (p.y - y) * s;
        (Point::xy(x + t * c, y + t * s), t)
    }

    /// A guide for one stroke that started at `start`.
    pub fn guide(&self, start: Point) -> Guide {
        // A set square guides along the side the stroke started on, like a ruler.
        if let Some((i, ..)) = self.nearest_edge(start) {
            let (a, b) = self.edges()[i];
            return Guide {
                inst: Instrument::Ruler {
                    x: a.x,
                    y: a.y,
                    angle: (b.y - a.y).atan2(b.x - a.x),
                    length: (b.x - a.x).hypot(b.y - a.y),
                },
                start,
                ray: None,
            };
        }
        Guide {
            inst: *self,
            start,
            ray: None,
        }
    }

    /// Reading for the pen at `p`: distance from the ruler's zero in cm, the compass angle in
    /// degrees (0 to the right, counter-clockwise on screen), or the protractor angle in
    /// whole degrees from its baseline (0–180).
    pub fn reading(&self, p: Point) -> f64 {
        match *self {
            Instrument::Ruler { .. } => self.ruler_project(p).1 / UNITS_PER_CM,
            Instrument::Compass { cx, cy, .. } => {
                let a = -(p.y - cy).atan2(p.x - cx) / DEG;
                a.rem_euclid(360.0)
            }
            Instrument::Protractor { cx, cy, angle, .. } => protractor_degrees(cx, cy, angle, p),
            // Along the side nearest to the pen, from the side's first end.
            Instrument::SetSquare { .. } => self.nearest_edge(p).map_or(0.0, |(_, _, t)| t / UNITS_PER_CM),
        }
    }

    /// Length (cm) of the segment a–b, as a ruler shows it.
    pub fn length_cm(a: Point, b: Point) -> f64 {
        (b.x - a.x).hypot(b.y - a.y) / UNITS_PER_CM
    }
}

/// Angle of `p` seen from the centre, measured from the baseline (screen y points down, so
/// "up" from the baseline is positive), rounded to a whole degree and kept in 0–180.
fn protractor_degrees(cx: f64, cy: f64, base: f64, p: Point) -> f64 {
    let a = (-(p.y - cy)).atan2(p.x - cx) / DEG + base / DEG;
    let a = a.rem_euclid(360.0);
    let a = if a > 180.0 {
        if a > 270.0 {
            0.0
        } else {
            180.0
        }
    } else {
        a
    };
    a.round()
}

/// One guided stroke: moves the pen's points onto the instrument.
#[derive(Clone, Copy, Debug)]
pub struct Guide {
    inst: Instrument,
    start: Point,
    /// Protractor: the ray's screen-up angle (radians) once chosen.
    ray: Option<f64>,
}

impl Guide {
    /// Where the point `p` (pressure and tilt kept) goes.
    pub fn apply(&mut self, p: Point) -> Point {
        let at = |x: f64, y: f64| Point { x, y, ..p };
        match self.inst {
            Instrument::Ruler { x, y, angle, length } => {
                let t = self.inst.ruler_project(p).1.clamp(0.0, length);
                at(x + t * angle.cos(), y + t * angle.sin())
            }
            Instrument::Compass { cx, cy, r } => {
                let a = (p.y - cy).atan2(p.x - cx);
                at(cx + r * a.cos(), cy + r * a.sin())
            }
            // `guide` turns a set square into the ruler along the chosen side.
            Instrument::SetSquare { .. } => p,
            Instrument::Protractor { cx, cy, angle, .. } => {
                let d = (p.x - cx).hypot(p.y - cy);
                // The direction is chosen once the pen is clearly away from the centre, at a
                // whole number of degrees; before that the pen stays at the start.
                if self.ray.is_none() && d >= 24.0 {
                    // Screen-up angle of the ray: the reading minus the baseline's turn.
                    self.ray = Some(protractor_degrees(cx, cy, angle, p) * DEG - angle);
                }
                match self.ray {
                    Some(phi) => {
                        // Distance along the ray (never behind the centre).
                        let t = ((p.x - cx) * phi.cos() - (p.y - cy) * phi.sin()).max(0.0);
                        at(cx + t * phi.cos(), cy - t * phi.sin())
                    }
                    None => at(self.start.x, self.start.y),
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn close(a: f64, b: f64) -> bool {
        (a - b).abs() < 1e-6
    }

    #[test]
    fn ruler_keeps_strokes_on_its_edge_and_measures_cm() {
        let r = Instrument::Ruler {
            x: 100.0,
            y: 100.0,
            angle: 30.0 * DEG,
            length: 600.0,
        };
        let on = Point::xy(100.0 + 200.0 * (30.0 * DEG).cos(), 100.0 + 200.0 * (30.0 * DEG).sin());
        assert!(r.captures(Point::xy(on.x + 5.0, on.y - 6.0), 12.0));
        assert!(!r.captures(Point::xy(on.x + 30.0, on.y - 40.0), 12.0));
        let mut g = r.guide(on);
        let q = g.apply(Point::new(on.x + 3.0, on.y - 5.0, 0.7));
        // On the line through (100,100) at 30°.
        assert!(close(
            (q.y - 100.0) * (30.0 * DEG).cos() - (q.x - 100.0) * (30.0 * DEG).sin(),
            0.0
        ));
        assert_eq!(q.p, 0.7, "pressure kept");
        let end = g.apply(Point::xy(2000.0, 900.0));
        assert!(close(end.x, 100.0 + 600.0 * (30.0 * DEG).cos()), "clamped to the ruler");
        assert!(close(r.reading(on), 200.0 / UNITS_PER_CM));
        assert!(close(
            Instrument::length_cm(Point::xy(0.0, 0.0), Point::xy(794.0, 0.0)),
            21.0
        ));
    }

    #[test]
    fn compass_draws_on_its_circle() {
        let c = Instrument::Compass {
            cx: 300.0,
            cy: 300.0,
            r: 100.0,
        };
        assert!(c.captures(Point::xy(405.0, 300.0), 10.0));
        assert!(!c.captures(Point::xy(350.0, 300.0), 10.0));
        let mut g = c.guide(Point::xy(400.0, 300.0));
        for (x, y) in [(380.0, 250.0), (300.0, 180.0), (210.0, 320.0)] {
            let q = g.apply(Point::xy(x, y));
            assert!(close((q.x - 300.0).hypot(q.y - 300.0), 100.0));
        }
        assert!(close(c.reading(Point::xy(300.0, 200.0)), 90.0), "up is 90°");
    }

    #[test]
    fn protractor_measures_and_draws_whole_degree_rays() {
        let p = Instrument::Protractor {
            cx: 200.0,
            cy: 400.0,
            angle: 0.0,
            r: 150.0,
        };
        let at = |deg: f64, d: f64| Point::xy(200.0 + d * (deg * DEG).cos(), 400.0 - d * (deg * DEG).sin());
        assert_eq!(p.reading(at(37.3, 100.0)), 37.0);
        assert_eq!(p.reading(at(120.0, 50.0)), 120.0);
        assert_eq!(p.reading(at(-5.0, 50.0)), 0.0, "below the baseline");
        assert!(p.captures(Point::xy(205.0, 398.0), 12.0));
        let mut g = p.guide(Point::xy(201.0, 399.0));
        let first = g.apply(at(52.6, 10.0));
        assert_eq!((first.x, first.y), (201.0, 399.0), "waits for a direction");
        let q = g.apply(at(52.6, 120.0));
        let deg = (-(q.y - 400.0)).atan2(q.x - 200.0) / DEG;
        assert!(close(deg, 53.0), "ray at a whole degree: {deg}");
        let q2 = g.apply(at(58.0, 160.0));
        let deg2 = (-(q2.y - 400.0)).atan2(q2.x - 200.0) / DEG;
        assert!(close(deg2, 53.0), "direction kept for the whole stroke");
        // Turned protractor: baseline at 90° (pointing down on screen) shifts readings.
        let turned = Instrument::Protractor {
            cx: 200.0,
            cy: 400.0,
            angle: 90.0 * DEG,
            r: 150.0,
        };
        assert_eq!(turned.reading(at(0.0, 80.0)), 90.0);
    }

    #[test]
    fn set_squares_guide_strokes_along_their_three_sides() {
        let sq = Instrument::SetSquare {
            x: 100.0,
            y: 100.0,
            angle: 0.0,
            size: 300.0,
            sixty: false,
        };
        let e = sq.edges();
        assert_eq!(e.len(), 3);
        // Legs from the right angle: along +x, and perpendicular (down on screen).
        assert!(close(e[0].1.x, 400.0) && close(e[0].1.y, 100.0));
        assert!(close(e[1].1.x, 100.0) && close(e[1].1.y, 400.0));
        // A stroke starting on the second leg stays on it, and is clamped to its length.
        assert!(sq.captures(Point::xy(103.0, 250.0), 8.0));
        assert!(
            !sq.captures(Point::xy(150.0, 150.0), 8.0),
            "inside the square is not an edge"
        );
        let mut g = sq.guide(Point::xy(103.0, 250.0));
        let q = g.apply(Point::xy(140.0, 340.0));
        assert!(close(q.x, 100.0) && close(q.y, 340.0), "{q:?}");
        let end = g.apply(Point::xy(90.0, 900.0));
        assert!(close(end.x, 100.0) && close(end.y, 400.0), "clamped to the leg");
        // The hypotenuse of the 45° square makes 45° with both legs.
        let mut h = sq.guide(Point::xy(250.0, 250.0 + 1.0));
        let a = h.apply(Point::xy(300.0, 200.0));
        assert!(close(a.x + a.y, 500.0), "on x + y = 500: {a:?}");
        // The two legs of any set square are perpendicular, at any angle.
        let turned = Instrument::SetSquare {
            x: 50.0,
            y: 70.0,
            angle: 37.0 * DEG,
            size: 250.0,
            sixty: true,
        };
        let t = turned.edges();
        let d = |(a, b): (Point, Point)| (b.x - a.x, b.y - a.y);
        let (u, v) = (d(t[0]), d(t[1]));
        assert!((u.0 * v.0 + u.1 * v.1).abs() < 1e-9, "right angle");
        // 30°-60°-90°: the short leg is size / √3, so the hypotenuse is 30° from the long leg.
        let w = d(t[2]);
        let cos = (u.0 * w.0 + u.1 * w.1) / (u.0.hypot(u.1) * w.0.hypot(w.1));
        assert!((cos.acos() / DEG - 150.0).abs() < 1e-6 || (cos.acos() / DEG - 30.0).abs() < 1e-6);
        assert!(close(v.0.hypot(v.1), 250.0 / 3f64.sqrt()));
        // Reading: cm along the side nearest to the pen.
        assert!(close(sq.reading(Point::xy(101.0, 100.0 + UNITS_PER_CM * 2.0)), 2.0));
    }

    #[test]
    fn instrument_bounds_cover_every_kind() {
        let near = |a: (f64, f64, f64, f64), b: (f64, f64, f64, f64)| {
            close(a.0, b.0) && close(a.1, b.1) && close(a.2, b.2) && close(a.3, b.3)
        };
        let r = Instrument::Ruler {
            x: 10.0,
            y: 20.0,
            angle: 0.0,
            length: 100.0,
        };
        assert!(near(r.bounds(), (10.0, 20.0, 110.0, 20.0 + RULER_WIDTH)));
        let c = Instrument::Compass {
            cx: 50.0,
            cy: 60.0,
            r: 10.0,
        };
        assert!(near(c.bounds(), (40.0, 50.0, 60.0, 70.0)));
        let p = Instrument::Protractor {
            cx: 200.0,
            cy: 300.0,
            angle: 0.0,
            r: 100.0,
        }
        .bounds();
        assert!(
            close(p.0, 100.0) && close(p.2, 300.0) && close(p.3, 300.0) && close(p.1, 200.0),
            "half disc above its base: {p:?}"
        );
        let sq = Instrument::SetSquare {
            x: 0.0,
            y: 0.0,
            angle: 0.0,
            size: 100.0,
            sixty: false,
        };
        assert!(near(sq.bounds(), (0.0, 0.0, 100.0, 100.0)));
    }
}
