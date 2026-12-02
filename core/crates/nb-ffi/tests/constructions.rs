//! Construction suite (Phase 2 exit criterion): 100 classic constructions drawn with the
//! virtual instruments (E2.10) on a `PageDoc`, the way the app drives it.
//!
//! Each construction places the ruler, compass or protractor, draws a wobbly hand stroke that
//! starts on it (so the core guides it), then reads the stroke back **from the stored ink**:
//! lines are fitted to ruler and protractor strokes, circles to compass strokes, and every
//! later step uses points found on that ink (intersections), as a student would. An
//! intersection only counts if it lies on the parts that were actually drawn.
//!
//! Expected results come from closed-form formulas (midpoint, orthogonal projection,
//! circumcentre, incentre, centroid, tangent length, law of sines…), never from the drawing.
//!
//! Ten families × ten configurations from a fixed pseudo-random generator:
//! perpendicular bisector, foot of a perpendicular, angle bisector, parallel through a point,
//! equilateral triangle, circumcentre and circumcircle, incentre, centroid (three medians),
//! tangents from an external point, triangle from a side and two angles (ruler in cm and
//! protractor).
//!
//! Run: `cargo test -p nb-ffi --test constructions -- --nocapture`.

use nb_ffi::{InkTool, InstrumentKind, InstrumentSpec, PageDoc, TidyMode};
use std::f64::consts::PI;
use std::sync::Arc;

/// Page units per centimetre (A4: 794 units for 21 cm).
const CM: f64 = 794.0 / 21.0;
/// Positions must match the formulas to this many page units (≈ 0.07 mm).
const TOL: f64 = 0.25;
/// Angles, in degrees.
const TOL_DEG: f64 = 0.02;
/// How close a stroke must start to an instrument (as in the app: 16 dp at scale 1).
const CAPTURE: f64 = 12.0;
const DEG: f64 = PI / 180.0;
/// Stored ink is rounded to 1/16 unit: what a single stroke may be off by.
const QUANT: f64 = 0.1;

type R<T> = Result<T, String>;

macro_rules! ensure {
    ($c:expr, $($m:tt)+) => {
        let ok: bool = $c;
        if !ok {
            return Err(format!($($m)+));
        }
    };
}

#[derive(Clone, Copy, Debug, PartialEq)]
struct P {
    x: f64,
    y: f64,
}

fn p(x: f64, y: f64) -> P {
    P { x, y }
}

impl std::ops::Add for P {
    type Output = P;
    fn add(self, o: P) -> P {
        p(self.x + o.x, self.y + o.y)
    }
}
impl std::ops::Sub for P {
    type Output = P;
    fn sub(self, o: P) -> P {
        p(self.x - o.x, self.y - o.y)
    }
}
impl std::ops::Mul<f64> for P {
    type Output = P;
    fn mul(self, k: f64) -> P {
        p(self.x * k, self.y * k)
    }
}

impl P {
    fn dot(self, o: P) -> f64 {
        self.x * o.x + self.y * o.y
    }
    fn cross(self, o: P) -> f64 {
        self.x * o.y - self.y * o.x
    }
    fn len(self) -> f64 {
        self.x.hypot(self.y)
    }
    fn unit(self) -> P {
        self * (1.0 / self.len())
    }
    fn dist(self, o: P) -> f64 {
        (self - o).len()
    }
    /// Page angle (y down), radians.
    fn angle(self) -> f64 {
        self.y.atan2(self.x)
    }
    /// Angle as seen on screen (counter-clockwise from the right), radians.
    fn up_angle(self) -> f64 {
        (-self.y).atan2(self.x)
    }
    /// Turned counter-clockwise on screen by `a` radians.
    fn rot(self, a: f64) -> P {
        let (s, c) = a.sin_cos();
        p(self.x * c + self.y * s, -self.x * s + self.y * c)
    }
}

/// Screen direction at angle `a` (counter-clockwise from the right).
fn dir_up(a: f64) -> P {
    p(a.cos(), -a.sin())
}

/// Angle between two directions, degrees (0–180).
fn angle_deg(u: P, v: P) -> f64 {
    u.cross(v).atan2(u.dot(v)).abs() / DEG
}

fn near(got: P, want: P, what: &str) -> R<()> {
    ensure!(
        got.dist(want) <= TOL,
        "{what}: got ({:.3}, {:.3}), expected ({:.3}, {:.3}), off by {:.3}",
        got.x,
        got.y,
        want.x,
        want.y,
        got.dist(want)
    );
    Ok(())
}

fn close(got: f64, want: f64, tol: f64, what: &str) -> R<()> {
    ensure!((got - want).abs() <= tol, "{what}: got {got:.4}, expected {want:.4}");
    Ok(())
}

/// A straight stroke read back from the ink: a point, its direction, and the drawn range.
#[derive(Clone, Copy, Debug)]
struct Line {
    o: P,
    u: P,
    t0: f64,
    t1: f64,
}

impl Line {
    fn at(&self, t: f64) -> P {
        self.o + self.u * t
    }
    fn param(&self, q: P) -> f64 {
        (q - self.o).dot(self.u)
    }
    fn drawn(&self, q: P) -> bool {
        let t = self.param(q);
        t >= self.t0 - 1.0 && t <= self.t1 + 1.0
    }
    fn dist(&self, q: P) -> f64 {
        (q - self.o).cross(self.u).abs()
    }
}

/// A compass stroke read back from the ink: circle and the drawn angular range.
#[derive(Clone, Copy, Debug)]
struct Arc_ {
    c: P,
    r: f64,
    /// Page angles: start and signed sweep.
    a0: f64,
    sweep: f64,
}

impl Arc_ {
    fn drawn(&self, q: P) -> bool {
        if self.sweep.abs() >= 2.0 * PI - 1e-6 {
            return true;
        }
        let d = (q - self.c).angle() - self.a0;
        let slack = 1.0 * DEG;
        let d = if self.sweep >= 0.0 {
            d.rem_euclid(2.0 * PI)
        } else {
            -(-d).rem_euclid(2.0 * PI)
        };
        if self.sweep >= 0.0 {
            d <= self.sweep + slack || d >= 2.0 * PI - slack
        } else {
            d >= self.sweep - slack || d <= -2.0 * PI + slack
        }
    }
}

/// Total least squares line through points.
fn fit_line(pts: &[P]) -> Line {
    let n = pts.len() as f64;
    let m = pts.iter().fold(p(0.0, 0.0), |s, q| s + *q) * (1.0 / n);
    let (mut sxx, mut sxy, mut syy) = (0.0, 0.0, 0.0);
    for q in pts {
        let d = *q - m;
        sxx += d.x * d.x;
        sxy += d.x * d.y;
        syy += d.y * d.y;
    }
    let th = 0.5 * (2.0 * sxy).atan2(sxx - syy);
    let mut u = p(th.cos(), th.sin());
    // Oriented as drawn.
    if (pts[pts.len() - 1] - pts[0]).dot(u) < 0.0 {
        u = u * -1.0;
    }
    let ts: Vec<f64> = pts.iter().map(|q| (*q - m).dot(u)).collect();
    Line {
        o: m,
        u,
        t0: ts.iter().cloned().fold(f64::INFINITY, f64::min),
        t1: ts.iter().cloned().fold(f64::NEG_INFINITY, f64::max),
    }
}

/// A compass stroke on the circle (c, r): its drawn angular range, from the ink.
fn arc_of(pts: &[P], c: P, r: f64) -> Arc_ {
    // Sweep: unwrap the angles along the stroke.
    let a0 = (pts[0] - c).angle();
    let (mut prev, mut acc, mut lo, mut hi) = (a0, 0.0f64, 0.0f64, 0.0f64);
    for q in &pts[1..] {
        let a = (*q - c).angle();
        let mut d = a - prev;
        if d > PI {
            d -= 2.0 * PI;
        } else if d < -PI {
            d += 2.0 * PI;
        }
        acc += d;
        lo = lo.min(acc);
        hi = hi.max(acc);
        prev = a;
    }
    let sweep = if acc >= 0.0 { hi } else { lo };
    Arc_ { c, r, a0, sweep }
}

fn line_line(a: &Line, b: &Line) -> R<P> {
    let d = a.u.cross(b.u);
    ensure!(d.abs() > 1e-9, "parallel lines");
    let t = (b.o - a.o).cross(b.u) / d;
    let q = a.at(t);
    ensure!(
        a.drawn(q) && b.drawn(q),
        "lines meet at ({:.1}, {:.1}), off the drawn strokes",
        q.x,
        q.y
    );
    Ok(q)
}

fn line_circle(l: &Line, c: &Arc_) -> R<[P; 2]> {
    let t = l.param(c.c);
    let h = l.dist(c.c);
    ensure!(h < c.r, "line misses the circle");
    let s = (c.r * c.r - h * h).sqrt();
    Ok([l.at(t - s), l.at(t + s)])
}

fn circle_circle(a: &Arc_, b: &Arc_) -> R<[P; 2]> {
    let d = a.c.dist(b.c);
    ensure!(d < a.r + b.r && d > (a.r - b.r).abs(), "circles do not meet");
    let x = (d * d + a.r * a.r - b.r * b.r) / (2.0 * d);
    let h = (a.r * a.r - x * x).sqrt();
    let u = (b.c - a.c).unit();
    let n = p(-u.y, u.x);
    let m = a.c + u * x;
    Ok([m + n * h, m - n * h])
}

/// The candidate closest to `hint`, which must lie on what was drawn of both curves.
fn pick(cands: [P; 2], hint: P, on: &[&dyn Fn(P) -> bool]) -> R<P> {
    let q = if cands[0].dist(hint) <= cands[1].dist(hint) {
        cands[0]
    } else {
        cands[1]
    };
    ensure!(
        on.iter().all(|f| f(q)),
        "intersection ({:.1}, {:.1}) is off the drawn strokes",
        q.x,
        q.y
    );
    Ok(q)
}

/// The desk: a page, the instruments and a slightly shaky hand.
struct Desk {
    doc: Arc<PageDoc>,
    strokes: usize,
    rng: Rng,
}

impl Desk {
    fn new(seed: u64) -> Self {
        Desk {
            doc: PageDoc::new_in_memory(),
            strokes: 0,
            rng: Rng(seed ^ 0x9e37_79b9_7f4a_7c15),
        }
    }

    fn place(&self, kind: InstrumentKind, at: P, angle: f64, size: f64) {
        self.doc.set_instrument(Some(InstrumentSpec {
            kind,
            x: at.x,
            y: at.y,
            angle,
            size,
            capture: CAPTURE,
        }));
    }

    /// Draws the hand points; the stroke must follow the instrument. Returns the stored ink.
    fn stroke(&mut self, hand: &[P]) -> R<Vec<P>> {
        let d = &self.doc;
        d.begin_stroke_tilt(InkTool::Pen, 0xFF00_0000, 1.5, hand[0].x, hand[0].y, 0.5, 0.0);
        let xypt: Vec<f64> = hand[1..].iter().flat_map(|q| [q.x, q.y, 0.5, 0.0]).collect();
        d.add_points_tilt(xypt);
        ensure!(
            d.stroke_guided(),
            "stroke {} was not guided by the instrument",
            self.strokes + 1
        );
        d.end_stroke_tidy(1.0, TidyMode::Free, false, 10.0);
        self.strokes += 1;
        let id = d.fresh_strokes().pop().ok_or("no stroke stored")?;
        d.clear_fresh();
        let ink = d.selection_strokes(vec![id]).pop().ok_or("stroke not found")?;
        Ok(ink.into_iter().map(|h| p(h.x, h.y)).collect())
    }

    /// A ruler laid through a and b; the pen goes from `before` units before a to `after`
    /// units past b.
    fn ruler(&mut self, a: P, b: P, before: f64, after: f64) -> R<Line> {
        let u = (b - a).unit();
        let n = p(-u.y, u.x);
        let len = a.dist(b);
        let zero = a - u * (before + 30.0);
        self.place(InstrumentKind::Ruler, zero, u.angle(), len + before + after + 60.0);
        let k = 40;
        let hand: Vec<P> = (0..=k)
            .map(|i| {
                let t = -before + (len + before + after) * i as f64 / k as f64;
                a + u * t + n * (5.0 * (i as f64 * 0.7 + self.rng.f()).sin())
            })
            .collect();
        let ink = self.stroke(&hand)?;
        let l = fit_line(&ink);
        ensure!(ink.iter().all(|q| l.dist(*q) < QUANT), "ruler stroke is not straight");
        Ok(l)
    }

    fn segment(&mut self, a: P, b: P) -> R<Line> {
        self.ruler(a, b, 15.0, 15.0)
    }

    /// The compass with its point at `c`, opened to `r`, drawn around the direction of
    /// `toward` over ± `half` degrees (180: the whole circle).
    fn compass(&mut self, c: P, r: f64, toward: P, half: f64) -> R<Arc_> {
        self.place(InstrumentKind::Compass, c, 0.0, r);
        let a = (toward - c).angle();
        let k = 48;
        let hand: Vec<P> = (0..=k)
            .map(|i| {
                let t = a + (-half + 2.0 * half * i as f64 / k as f64) * DEG;
                let w = 6.0 * (i as f64 * 0.9 + self.rng.f()).sin();
                c + p(t.cos(), t.sin()) * (r + w)
            })
            .collect();
        let ink = self.stroke(&hand)?;
        // Every stored point on the circle the compass was set to (ink is rounded to 1/16 unit).
        let worst = ink.iter().map(|q| (q.dist(c) - r).abs()).fold(0.0, f64::max);
        ensure!(worst < QUANT, "compass stroke is off its circle by {worst:.4}");
        let arc = arc_of(&ink, c, r);
        ensure!(
            arc.sweep.abs() >= (2.0 * half - 2.0).min(359.0) * DEG,
            "compass arc shorter than drawn"
        );
        Ok(arc)
    }

    /// The protractor centred at `v`, baseline towards `base`; a ray at `deg` (whole degrees,
    /// counter-clockwise on screen from the baseline), `len` units long.
    fn protractor(&mut self, v: P, base: P, deg: f64, len: f64) -> R<Line> {
        self.place(InstrumentKind::Protractor, v, (base - v).angle(), 150.0);
        // Aim 0.3° off: the protractor rounds to the whole degree.
        let phi = (base - v).up_angle() + (deg + 0.3) * DEG;
        let d = dir_up(phi);
        let n = p(-d.y, d.x);
        let k = 40;
        let mut hand = vec![v + p(3.0, -2.0)];
        hand.extend((1..=k).map(|i| {
            let t = len * i as f64 / k as f64;
            // Steady near the centre while the direction is chosen, then shaky.
            let w = if t > 60.0 {
                4.0 * (i as f64 + self.rng.f()).sin()
            } else {
                0.0
            };
            v + d * t + n * w
        }));
        let ink = self.stroke(&hand)?;
        // The first point stays where the pen landed; the ray starts at the centre.
        let ray: Vec<P> = ink.iter().copied().filter(|q| *q != ink[0]).collect();
        ensure!(ray.len() >= 2, "protractor stroke has no ray");
        let l = fit_line(&ray);
        ensure!(l.dist(v) < QUANT, "ray does not start at the protractor's centre");
        let got = angle_deg(base - v, l.u);
        close(got, deg, TOL_DEG, "protractor ray angle")?;
        Ok(l)
    }

    /// Perpendicular bisector of ab (two pairs of arcs, then the ruler), extended `ext` units
    /// past the arcs' crossings.
    fn bisector(&mut self, a: P, b: P, ext: f64) -> R<Line> {
        let d = a.dist(b);
        let r = 0.7 * d;
        let m = (a + b) * 0.5;
        let n = p(-(b - a).y, (b - a).x).unit();
        let h = (r * r - d * d / 4.0).sqrt();
        let mut cross = Vec::new();
        for s in [1.0, -1.0] {
            let aim = m + n * (s * h);
            let ca = self.compass(a, r, aim, 30.0)?;
            let cb = self.compass(b, r, aim, 30.0)?;
            cross.push(pick(
                circle_circle(&ca, &cb)?,
                aim,
                &[&|q| ca.drawn(q), &|q| cb.drawn(q)],
            )?);
        }
        self.ruler(cross[0], cross[1], ext, ext)
    }

    /// Midpoint of ab: draws ab and its perpendicular bisector.
    fn midpoint(&mut self, a: P, b: P) -> R<P> {
        let side = self.segment(a, b)?;
        let bis = self.bisector(a, b, 20.0)?;
        line_line(&side, &bis)
    }

    /// Angle bisector at a of the drawn sides towards b and c; extended `ext` past the
    /// construction point.
    fn angle_bisector(&mut self, a: P, b: P, c: P, sab: &Line, sac: &Line, ext: f64) -> R<Line> {
        let rho = 0.5 * a.dist(b).min(a.dist(c));
        let (ub, uc) = ((b - a).unit(), (c - a).unit());
        let half = angle_deg(ub, uc) / 2.0 + 12.0;
        let arc = self.compass(a, rho, a + (ub + uc), half)?;
        let dpt = pick(
            line_circle(sab, &arc)?,
            a + ub * rho,
            &[&|q| sab.drawn(q), &|q| arc.drawn(q)],
        )?;
        let ept = pick(
            line_circle(sac, &arc)?,
            a + uc * rho,
            &[&|q| sac.drawn(q), &|q| arc.drawn(q)],
        )?;
        let aim = dpt + ept - a;
        let ad = self.compass(dpt, rho, aim, 30.0)?;
        let ae = self.compass(ept, rho, aim, 30.0)?;
        let f = pick(circle_circle(&ad, &ae)?, aim, &[&|q| ad.drawn(q), &|q| ae.drawn(q)])?;
        self.ruler(a, f, 10.0, ext)
    }
}

/// Small deterministic generator (SplitMix64).
struct Rng(u64);

impl Rng {
    fn next(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9e37_79b9_7f4a_7c15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xbf58_476d_1ce4_e5b9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94d0_49bb_1331_11eb);
        z ^ (z >> 31)
    }
    /// Uniform in [0, 1).
    fn f(&mut self) -> f64 {
        (self.next() >> 11) as f64 / (1u64 << 53) as f64
    }
    fn range(&mut self, lo: f64, hi: f64) -> f64 {
        lo + (hi - lo) * self.f()
    }
    fn int(&mut self, lo: i64, hi: i64) -> i64 {
        lo + (self.next() % (hi - lo + 1) as u64) as i64
    }
    fn point(&mut self) -> P {
        p(self.range(150.0, 650.0), self.range(150.0, 950.0))
    }
    /// A triangle with sides ≥ 220 units and angles in [min_deg, max_deg].
    fn triangle(&mut self, min_deg: f64, max_deg: f64) -> (P, P, P) {
        loop {
            let (a, b, c) = (self.point(), self.point(), self.point());
            let angs = [
                angle_deg(b - a, c - a),
                angle_deg(a - b, c - b),
                angle_deg(a - c, b - c),
            ];
            let sides = [a.dist(b), b.dist(c), c.dist(a)];
            if sides.iter().all(|s| *s >= 220.0) && angs.iter().all(|t| (min_deg..=max_deg).contains(t)) {
                return (a, b, c);
            }
        }
    }
}

// ---- The ten families ------------------------------------------------------------------

/// Perpendicular bisector: meets ab at its midpoint, at right angles.
fn perpendicular_bisector(k: u64) -> R<()> {
    let mut d = Desk::new(k);
    let (a, b) = loop {
        let (a, b) = (d.rng.point(), d.rng.point());
        if a.dist(b) > 250.0 {
            break (a, b);
        }
    };
    let side = d.segment(a, b)?;
    let bis = d.bisector(a, b, 20.0)?;
    let m = line_line(&side, &bis)?;
    near(m, (a + b) * 0.5, "midpoint")?;
    close(angle_deg(side.u, bis.u), 90.0, TOL_DEG, "angle with ab")
}

/// Foot of the perpendicular from p to ab (arc from p cuts ab twice, bisect the chord).
fn foot_of_perpendicular(k: u64) -> R<()> {
    let mut d = Desk::new(k);
    let (a, b) = loop {
        let (a, b) = (d.rng.point(), d.rng.point());
        if a.dist(b) > 380.0 {
            break (a, b);
        }
    };
    let u = (b - a).unit();
    let n = p(-u.y, u.x) * if d.rng.f() < 0.5 { 1.0 } else { -1.0 };
    let h_len = d.rng.range(90.0, 0.22 * a.dist(b));
    let pt = a + u * (a.dist(b) * d.rng.range(0.35, 0.65)) + n * h_len;
    let line = d.segment(a, b)?;
    let rho = 1.4 * line.dist(pt);
    let arc = d.compass(pt, rho, pt - n * h_len, 60.0)?;
    let [x1, x2] = line_circle(&line, &arc)?;
    for x in [x1, x2] {
        ensure!(line.drawn(x) && arc.drawn(x), "arc from P does not cut the drawn line");
    }
    // Arcs from x1 and x2 on the far side of the line.
    let r2 = 0.8 * x1.dist(x2);
    let mid = (x1 + x2) * 0.5;
    let away = (mid - pt).unit();
    let aim = mid + away * (r2 * r2 - x1.dist(x2).powi(2) / 4.0).sqrt();
    let c1 = d.compass(x1, r2, aim, 30.0)?;
    let c2 = d.compass(x2, r2, aim, 30.0)?;
    let y = pick(circle_circle(&c1, &c2)?, aim, &[&|q| c1.drawn(q), &|q| c2.drawn(q)])?;
    let perp = d.ruler(pt, y, 10.0, 10.0)?;
    let foot = line_line(&perp, &line)?;
    near(foot, a + u * (pt - a).dot(u), "foot")?;
    close(angle_deg(perp.u, line.u), 90.0, TOL_DEG, "angle with ab")
}

/// Angle bisector: both halves equal half the angle.
fn angle_bisector(k: u64) -> R<()> {
    let mut d = Desk::new(k);
    let (a, b, c) = loop {
        let (a, b, c) = (d.rng.point(), d.rng.point(), d.rng.point());
        let t = angle_deg(b - a, c - a);
        if a.dist(b) > 250.0 && a.dist(c) > 250.0 && (30.0..=150.0).contains(&t) {
            break (a, b, c);
        }
    };
    let sab = d.segment(a, b)?;
    let sac = d.segment(a, c)?;
    let bis = d.angle_bisector(a, b, c, &sab, &sac, 20.0)?;
    let whole = angle_deg(b - a, c - a);
    close(angle_deg(b - a, bis.u), whole / 2.0, TOL_DEG, "angle (ab, bisector)")?;
    close(angle_deg(bis.u, c - a), whole / 2.0, TOL_DEG, "angle (bisector, ac)")
}

/// Parallel to ab through p (compass parallelogram abqp).
fn parallel_through_point(k: u64) -> R<()> {
    let mut d = Desk::new(k);
    let (a, b, pt) = loop {
        let (a, b, pt) = (d.rng.point(), d.rng.point(), d.rng.point());
        let u = (b - a).unit();
        let h = (pt - a).cross(u).abs();
        if a.dist(b) > 220.0 && h > 120.0 && a.dist(pt) > 150.0 {
            break (a, b, pt);
        }
    };
    let ab = d.segment(a, b)?;
    let rough = pt + (b - a);
    let c1 = d.compass(pt, a.dist(b), rough, 25.0)?;
    let c2 = d.compass(b, a.dist(pt), rough, 25.0)?;
    // Of the two crossings, the one across the diagonal pb from a.
    let [q1, q2] = circle_circle(&c1, &c2)?;
    let side = |q: P| (b - pt).cross(q - pt).signum();
    let q = if side(q1) != side(a) { q1 } else { q2 };
    ensure!(c1.drawn(q) && c2.drawn(q), "arcs do not cross where drawn");
    let pq = d.ruler(pt, q, 10.0, 10.0)?;
    near(q, pt + (b - a), "fourth vertex")?;
    close(angle_deg(pq.u, ab.u), 0.0, TOL_DEG, "angle with ab")
}

/// Equilateral triangle on ab (Euclid I.1), on the left of a→b on screen.
fn equilateral_triangle(k: u64) -> R<()> {
    let mut d = Desk::new(k);
    let (a, b) = loop {
        let (a, b) = (d.rng.point(), d.rng.point());
        if a.dist(b) > 200.0 && a.dist(b) < 450.0 {
            break (a, b);
        }
    };
    let s = a.dist(b);
    d.segment(a, b)?;
    let left = (a + b) * 0.5 + (b - a).unit().rot(PI / 2.0) * (0.8 * s);
    let ca = d.compass(a, s, left, 30.0)?;
    let cb = d.compass(b, s, left, 30.0)?;
    let c = pick(circle_circle(&ca, &cb)?, left, &[&|q| ca.drawn(q), &|q| cb.drawn(q)])?;
    d.segment(a, c)?;
    d.segment(b, c)?;
    near(c, a + (b - a).rot(PI / 3.0), "apex")?;
    close(c.dist(a), s, TOL, "|ac|")?;
    close(c.dist(b), s, TOL, "|bc|")
}

/// Circumcentre (two perpendicular bisectors), then the circumcircle through all three.
fn circumcircle(k: u64) -> R<()> {
    let mut d = Desk::new(k);
    let (a, b, c) = d.rng.triangle(35.0, 80.0);
    d.segment(a, b)?;
    d.segment(b, c)?;
    d.segment(c, a)?;
    let ext = a.dist(b).max(b.dist(c)).max(c.dist(a));
    let l1 = d.bisector(a, b, ext)?;
    let l2 = d.bisector(b, c, ext)?;
    let o = line_line(&l1, &l2)?;
    let dd = 2.0 * (a.x * (b.y - c.y) + b.x * (c.y - a.y) + c.x * (a.y - b.y));
    let (a2, b2, c2) = (a.dot(a), b.dot(b), c.dot(c));
    let want = p(
        (a2 * (b.y - c.y) + b2 * (c.y - a.y) + c2 * (a.y - b.y)) / dd,
        (a2 * (c.x - b.x) + b2 * (a.x - c.x) + c2 * (b.x - a.x)) / dd,
    );
    near(o, want, "circumcentre")?;
    let circle = d.compass(o, o.dist(a), a, 180.0)?;
    close(circle.c.dist(b), circle.r, TOL, "b on the circle")?;
    close(circle.c.dist(c), circle.r, TOL, "c on the circle")
}

/// Incentre (two angle bisectors).
fn incentre(k: u64) -> R<()> {
    let mut d = Desk::new(k);
    let (a, b, c) = d.rng.triangle(35.0, 110.0);
    let ab = d.segment(a, b)?;
    let ac = d.segment(a, c)?;
    let bc = d.segment(b, c)?;
    let ext = a.dist(b).max(b.dist(c)).max(c.dist(a));
    let ba = Line {
        o: ab.o,
        u: ab.u * -1.0,
        t0: -ab.t1,
        t1: -ab.t0,
    };
    let la = d.angle_bisector(a, b, c, &ab, &ac, ext)?;
    let lb = d.angle_bisector(b, a, c, &ba, &bc, ext)?;
    let i = line_line(&la, &lb)?;
    let (ea, eb, ec) = (b.dist(c), c.dist(a), a.dist(b));
    near(i, (a * ea + b * eb + c * ec) * (1.0 / (ea + eb + ec)), "incentre")
}

/// Centroid: two medians from constructed midpoints; the third median passes through it.
fn centroid(k: u64) -> R<()> {
    let mut d = Desk::new(k);
    let (a, b, c) = d.rng.triangle(30.0, 120.0);
    d.segment(c, a)?;
    let ma = d.midpoint(b, c)?;
    let mb = d.midpoint(c, a)?;
    let mc = d.midpoint(a, b)?;
    let m1 = d.ruler(a, ma, 10.0, 10.0)?;
    let m2 = d.ruler(b, mb, 10.0, 10.0)?;
    let m3 = d.ruler(c, mc, 10.0, 10.0)?;
    let g = line_line(&m1, &m2)?;
    near(g, (a + b + c) * (1.0 / 3.0), "centroid")?;
    ensure!(
        m3.dist(g) <= TOL && m3.drawn(g),
        "third median misses the centroid by {:.3}",
        m3.dist(g)
    );
    Ok(())
}

/// Tangents from p to the circle (o, r) through the circle on op as diameter.
fn tangents_from_point(k: u64) -> R<()> {
    let mut d = Desk::new(k);
    let o = p(d.rng.range(300.0, 500.0), d.rng.range(300.0, 800.0));
    let r = d.rng.range(80.0, 150.0);
    let pt = o + dir_up(d.rng.range(0.0, 2.0 * PI)) * (r * d.rng.range(2.0, 3.0));
    let circle = d.compass(o, r, pt, 180.0)?;
    let m = d.midpoint(o, pt)?;
    let thales = d.compass(m, m.dist(o), o, 180.0)?;
    let dist = o.dist(pt);
    let alpha = (r / dist).acos();
    let base = (pt - o).angle();
    let want: Vec<P> = [alpha, -alpha]
        .iter()
        .map(|s| o + p((base + s).cos(), (base + s).sin()) * r)
        .collect();
    for t in circle_circle(&circle, &thales)? {
        let tl = d.ruler(pt, t, 10.0, 10.0)?;
        ensure!(tl.drawn(t), "tangent stroke misses its point");
        let wm = if t.dist(want[0]) < t.dist(want[1]) {
            want[0]
        } else {
            want[1]
        };
        near(t, wm, "point of contact")?;
        close(pt.dist(t), (dist * dist - r * r).sqrt(), TOL, "tangent length")?;
        close(angle_deg(t - o, tl.u), 90.0, TOL_DEG, "radius ⟂ tangent")?;
    }
    Ok(())
}

/// Triangle from side ab = c cm and the angles α at a, β at b (ruler in cm, protractor).
fn side_and_two_angles(k: u64) -> R<()> {
    let mut d = Desk::new(k);
    let a = p(d.rng.range(200.0, 350.0), d.rng.range(500.0, 800.0));
    let theta = d.rng.range(-40.0, 40.0) * DEG + 0.123;
    let cm = d.rng.int(5, 10) as f64;
    let (alpha, beta) = loop {
        let (x, y) = (d.rng.int(25, 95) as f64, d.rng.int(25, 95) as f64);
        if (50.0..=140.0).contains(&(x + y)) {
            break (x, y);
        }
    };
    // Base: the ruler's zero on a; the pen runs past c cm, where this ruler ends.
    let u = p(theta.cos(), theta.sin());
    d.place(InstrumentKind::Ruler, a, theta, cm * CM);
    let hand: Vec<P> = (0..=30)
        .map(|i| a + u * (-8.0 + (cm * CM + 30.0) * i as f64 / 30.0) + p(0.0, 3.0))
        .collect();
    let ink = d.stroke(&hand)?;
    let (a_ink, b) = (ink[0], ink[ink.len() - 1]);
    near(a_ink, a, "base starts at a")?;
    close(
        d.doc.instrument_reading(b.x, b.y),
        cm,
        QUANT / CM,
        "ruler reading at b (cm)",
    )?;
    let reach = 1.9 * cm * CM;
    let ra = d.protractor(a, b, alpha, reach)?;
    let rb = d.protractor(b, b + (b - a), 180.0 - beta, reach)?;
    let c = line_line(&ra, &rb)?;
    let ac = cm * CM * (beta * DEG).sin() / ((alpha + beta) * DEG).sin();
    near(c, a + dir_up((b - a).up_angle() + alpha * DEG) * ac, "third vertex")?;
    close(angle_deg(a - c, b - c), 180.0 - alpha - beta, TOL_DEG, "angle at c")
}

#[test]
fn hundred_constructions_with_instruments() {
    type Family = (&'static str, fn(u64) -> R<()>);
    let families: [Family; 10] = [
        ("perpendicular bisector", perpendicular_bisector),
        ("foot of a perpendicular", foot_of_perpendicular),
        ("angle bisector", angle_bisector),
        ("parallel through a point", parallel_through_point),
        ("equilateral triangle", equilateral_triangle),
        ("circumcircle", circumcircle),
        ("incentre", incentre),
        ("centroid", centroid),
        ("tangents from a point", tangents_from_point),
        ("side and two angles", side_and_two_angles),
    ];
    let (mut total, mut failures) = (0, Vec::new());
    for (fi, (name, f)) in families.iter().enumerate() {
        let mut ok = 0;
        for k in 0..10u64 {
            total += 1;
            match f(1000 * fi as u64 + k) {
                Ok(()) => ok += 1,
                Err(e) => failures.push(format!("{name} #{k}: {e}")),
            }
        }
        eprintln!("{name}: {ok}/10");
    }
    eprintln!(
        "constructions: {}/{total} reproduced with instruments",
        total - failures.len()
    );
    assert_eq!(total, 100);
    assert!(failures.is_empty(), "failing constructions:\n{}", failures.join("\n"));
}
