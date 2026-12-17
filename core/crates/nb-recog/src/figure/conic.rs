//! Advanced shapes (feature `advanced-shapes`): parabolas and hyperbolas drawn with the shape
//! tool, and the parameters of every conic (foci, eccentricity, equation, directrices).
//!
//! Kept apart from the basic figures so this part can become an optional module: without the
//! feature, a parabola or hyperbola saved in a notebook shows as plain ink.

use super::{at, dot, norm, num, perp, pt, sub, unit, Handle, HandleKind, Info, Unit, UNITS_PER_CM};
use nb_ink::Point;
use serde::{Deserialize, Serialize};

/// Parabola of vertex `v` and focus `f`, drawn out to `w` either side of its axis.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Parabola {
    pub v: Point,
    pub f: Point,
    pub w: f64,
}

/// Hyperbola of centre `c`, transverse semi-axis `a` along `angle`, conjugate semi-axis `b`,
/// both branches drawn out to `w` either side of the transverse axis.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Hyperbola {
    pub c: Point,
    pub a: f64,
    pub b: f64,
    pub angle: f64,
    pub w: f64,
}

impl Parabola {
    /// Vertex at `a`; the arm ends at `b` (the axis is vertical, opening towards `b`).
    pub fn from_drag(a: Point, b: Point) -> Option<Parabola> {
        let (w, h) = ((b.x - a.x).abs(), (b.y - a.y).abs());
        if w < 2.0 || h < 2.0 {
            return None;
        }
        // y = x² / (4 fl) through (w, h).
        let fl = w * w / (4.0 * h);
        Some(Parabola {
            v: a,
            f: pt(a.x, a.y + fl * (b.y - a.y).signum()),
            w,
        })
    }

    fn frame(&self) -> (f64, (f64, f64), (f64, f64)) {
        let d = sub(self.f, self.v);
        let u = unit(d).unwrap_or((0.0, 1.0));
        (norm(d).max(1e-6), u, perp(u))
    }

    fn at_t(&self, t: f64) -> Point {
        let (fl, u, n) = self.frame();
        at(at(self.v, n, t), u, t * t / (4.0 * fl))
    }

    pub fn paths(&self) -> Vec<Vec<Point>> {
        vec![(0..=80)
            .map(|i| self.at_t(-self.w + 2.0 * self.w * i as f64 / 80.0))
            .collect()]
    }

    pub fn handles(&self) -> Vec<Handle> {
        vec![
            Handle {
                p: self.v,
                kind: HandleKind::Centre,
            },
            Handle {
                p: self.f,
                kind: HandleKind::Control,
            },
            Handle {
                p: self.at_t(self.w),
                kind: HandleKind::Size,
            },
        ]
    }

    pub fn drag(&mut self, i: usize, q: Point) -> bool {
        match i {
            0 => {
                let d = sub(q, self.v);
                self.v = q;
                self.f = at(self.f, d, 1.0);
            }
            1 => self.f = q,
            2 => {
                let (_, _, n) = self.frame();
                self.w = dot(sub(q, self.v), n).abs();
            }
            _ => return false,
        }
        true
    }

    pub fn degenerate(&self) -> bool {
        norm(sub(self.f, self.v)) < 0.5 || self.w < 1.0
    }

    pub fn map(&mut self, f: &dyn Fn(Point) -> Point, scale: f64) {
        self.v = f(self.v);
        self.f = f(self.f);
        self.w *= scale;
    }

    pub fn info(&self, i: &mut Info, advanced: bool) {
        let (fl, u, n) = self.frame();
        // French convention: y² = 2px, p the distance from the focus to the directrix.
        let p = 2.0 * fl;
        i.cm("p", p, true);
        i.cm("focal", fl, false);
        i.point(self.v, "S");
        if !advanced {
            return;
        }
        i.val("eccentricity", 1.0, Unit::None, false);
        i.equation = format!("y² = {} x", num(2.0 * p / UNITS_PER_CM));
        i.point(self.f, "F");
        let d0 = at(self.v, u, -fl);
        let ext = self.w.max(2.0 * fl);
        i.line(at(d0, n, -ext), at(d0, n, ext), "D");
        i.line(d0, at(self.v, u, self.w * self.w / (4.0 * fl)), "");
    }

    pub fn set_value(&mut self, key: &str, value: f64) -> bool {
        let len = value * UNITS_PER_CM;
        match key {
            "p" if len >= 1.0 => {
                let (_, u, _) = self.frame();
                self.f = at(self.v, u, len / 2.0);
                true
            }
            _ => false,
        }
    }
}

impl Hyperbola {
    /// Centre at `a`; `b` gives the transverse semi-axis (horizontal distance) and the
    /// conjugate semi-axis (vertical distance).
    pub fn from_drag(a: Point, b: Point) -> Option<Hyperbola> {
        let (ta, tb) = ((b.x - a.x).abs(), (b.y - a.y).abs());
        if ta < 2.0 || tb < 2.0 {
            return None;
        }
        Some(Hyperbola {
            c: a,
            a: ta,
            b: tb,
            angle: 0.0,
            w: 2.5 * ta.max(tb),
        })
    }

    fn axes(&self) -> ((f64, f64), (f64, f64)) {
        let u = (self.angle.cos(), self.angle.sin());
        (u, perp(u))
    }

    fn branch_point(&self, side: f64, s: f64) -> Point {
        let (u, n) = self.axes();
        at(at(self.c, u, side * self.a * s.cosh()), n, self.b * s.sinh())
    }

    fn s_max(&self) -> f64 {
        (self.w / self.b).asinh()
    }

    pub fn paths(&self) -> Vec<Vec<Point>> {
        let m = self.s_max();
        [1.0, -1.0]
            .iter()
            .map(|side| {
                (0..=64)
                    .map(|i| self.branch_point(*side, -m + 2.0 * m * i as f64 / 64.0))
                    .collect()
            })
            .collect()
    }

    pub fn handles(&self) -> Vec<Handle> {
        let (u, n) = self.axes();
        vec![
            Handle {
                p: self.c,
                kind: HandleKind::Centre,
            },
            Handle {
                p: at(self.c, u, self.a),
                kind: HandleKind::Vertex,
            },
            Handle {
                p: at(self.c, n, self.b),
                kind: HandleKind::Size,
            },
            Handle {
                p: self.branch_point(1.0, self.s_max()),
                kind: HandleKind::Size,
            },
        ]
    }

    pub fn drag(&mut self, i: usize, q: Point) -> bool {
        let (_, n) = self.axes();
        let d = sub(q, self.c);
        match i {
            0 => self.c = q,
            1 => {
                self.a = norm(d);
                self.angle = d.1.atan2(d.0);
            }
            2 => self.b = dot(d, n).abs(),
            3 => self.w = dot(d, n).abs(),
            _ => return false,
        }
        true
    }

    pub fn degenerate(&self) -> bool {
        self.a < 1.0 || self.b < 1.0 || self.w < 1.0
    }

    pub fn map(&mut self, f: &dyn Fn(Point) -> Point, scale: f64, angle: f64) {
        self.c = f(self.c);
        self.a *= scale;
        self.b *= scale;
        self.w *= scale;
        self.angle += angle;
    }

    pub fn info(&self, i: &mut Info, advanced: bool) {
        i.cm("axis_a", self.a, true);
        i.cm("axis_b", self.b, true);
        i.point(self.c, "O");
        if !advanced {
            return;
        }
        let (u, n) = self.axes();
        let c = self.a.hypot(self.b);
        i.cm("focal", c, false);
        i.val("eccentricity", c / self.a, Unit::None, false);
        i.equation = format!(
            "x²/{}² − y²/{}² = 1",
            num(self.a / UNITS_PER_CM),
            num(self.b / UNITS_PER_CM)
        );
        i.point(at(self.c, u, c), "F");
        i.point(at(self.c, u, -c), "F′");
        // Asymptotes y = ±(b/a) x, as far as the branches go.
        let k = self.w / self.b;
        for s in [1.0, -1.0] {
            let dir = (self.a * u.0 + s * self.b * n.0, self.a * u.1 + s * self.b * n.1);
            i.line(at(self.c, dir, -k), at(self.c, dir, k), "");
        }
        // Directrices x = ±a²/c.
        let dx = self.a * self.a / c;
        for (s, label) in [(1.0, "D"), (-1.0, "D′")] {
            let p0 = at(self.c, u, s * dx);
            i.line(at(p0, n, -self.w), at(p0, n, self.w), label);
        }
    }

    pub fn set_value(&mut self, key: &str, value: f64) -> bool {
        let len = value * UNITS_PER_CM;
        if len < 1.0 {
            return false;
        }
        match key {
            "axis_a" => self.a = len,
            "axis_b" => self.b = len,
            _ => return false,
        }
        true
    }
}

/// Foci, eccentricity, equation and directrices of an ellipse.
pub fn ellipse_extras(i: &mut Info, c: Point, rx: f64, ry: f64, angle: f64) {
    let u0 = (angle.cos(), angle.sin());
    // Major axis first.
    let (a, b, u) = if rx >= ry { (rx, ry, u0) } else { (ry, rx, perp(u0)) };
    let f = (a * a - b * b).max(0.0).sqrt();
    i.cm("focal", f, false);
    i.val("eccentricity", f / a, Unit::None, false);
    i.equation = format!("x²/{}² + y²/{}² = 1", num(a / UNITS_PER_CM), num(b / UNITS_PER_CM));
    if f > 1e-6 {
        i.point(at(c, u, f), "F");
        i.point(at(c, u, -f), "F′");
        let n = perp(u);
        let d = a * a / f;
        for (s, label) in [(1.0, "D"), (-1.0, "D′")] {
            let p0 = at(c, u, s * d);
            i.line(at(p0, n, -b), at(p0, n, b), label);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::super::{Figure, UNITS_PER_CM};
    use super::*;

    #[test]
    fn parabola_through_the_drag_end() {
        let p = Parabola::from_drag(pt(0.0, 0.0), pt(40.0, 80.0)).unwrap();
        let end = [p.at_t(40.0), p.at_t(-40.0)].into_iter().find(|q| q.x > 0.0).unwrap();
        assert!((end.x - 40.0).abs() < 1e-9 && (end.y - 80.0).abs() < 1e-9);
        let mut f = Figure::Parabola(p);
        assert!(f.set_value("p", 2.0));
        let i = f.info(true);
        let p = i.values.iter().find(|v| v.key == "p").unwrap().value;
        assert!((p - 2.0).abs() < 1e-9);
        assert_eq!(i.equation, "y² = 4 x");
        assert!(i
            .guides
            .iter()
            .any(|g| matches!(g, super::super::Guide::Point { label, .. } if label == "F")));
    }

    #[test]
    fn hyperbola_values_and_branches() {
        let h = Hyperbola::from_drag(pt(0.0, 0.0), pt(3.0 * UNITS_PER_CM, 4.0 * UNITS_PER_CM)).unwrap();
        let f = Figure::Hyperbola(h);
        assert_eq!(f.paths().len(), 2);
        let i = f.info(true);
        let e = i.values.iter().find(|v| v.key == "eccentricity").unwrap().value;
        assert!((e - 5.0 / 3.0).abs() < 1e-9);
        let c = i.values.iter().find(|v| v.key == "focal").unwrap().value;
        assert!((c - 5.0).abs() < 1e-9);
        assert_eq!(i.equation, "x²/3² − y²/4² = 1");
        // Every point is on x²/a² − y²/b² = 1.
        for path in f.paths() {
            for q in path {
                let (x, y) = (q.x / UNITS_PER_CM, q.y / UNITS_PER_CM);
                assert!((x * x / 9.0 - y * y / 16.0 - 1.0).abs() < 1e-6);
            }
        }
        // Basic info has no foci.
        assert!(f.info(false).values.iter().all(|v| v.key != "eccentricity"));
    }

    #[test]
    fn ellipse_foci() {
        let e = Figure::from_drag("ellipse", pt(0.0, 0.0), pt(10.0 * UNITS_PER_CM, 6.0 * UNITS_PER_CM), 0).unwrap();
        let i = e.info(true);
        let c = i.values.iter().find(|v| v.key == "focal").unwrap().value;
        assert!((c - 4.0).abs() < 1e-9);
        let ecc = i.values.iter().find(|v| v.key == "eccentricity").unwrap().value;
        assert!((ecc - 0.8).abs() < 1e-9);
    }
}
