//! Ink geometry: smoothing, simplification, variable-width outlines, hit testing.
//! Port of `app/web/src/ink.js`; points are in page coordinates.

use serde::{Deserialize, Serialize};

/// One sampled stylus point. `p` is pressure in 0..=1 (0.5 when unknown); `t` is the pen
/// tilt in radians, 0 (perpendicular to the screen, or unknown) to π/2 (flat), as Android
/// reports it in `MotionEvent.AXIS_TILT`.
#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq)]
pub struct Point {
    pub x: f64,
    pub y: f64,
    pub p: f64,
    #[serde(default, skip_serializing_if = "is_zero")]
    pub t: f64,
}

fn is_zero(v: &f64) -> bool {
    *v == 0.0
}

impl Point {
    pub const fn new(x: f64, y: f64, p: f64) -> Self {
        Self { x, y, p, t: 0.0 }
    }
    pub const fn with_tilt(x: f64, y: f64, p: f64, t: f64) -> Self {
        Self { x, y, p, t }
    }
    pub const fn xy(x: f64, y: f64) -> Self {
        Self { x, y, p: 0.5, t: 0.0 }
    }
    /// Linear interpolation of every channel (position, pressure, tilt).
    pub fn lerp(self, o: Point, k: f64) -> Point {
        Point {
            x: self.x + (o.x - self.x) * k,
            y: self.y + (o.y - self.y) * k,
            p: self.p + (o.p - self.p) * k,
            t: self.t + (o.t - self.t) * k,
        }
    }
}

/// How a tool turns pressure and tilt into stroke width (P1-10).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Nib {
    /// Firm, mostly pressure-driven; tilt ignored.
    Pen,
    /// Thin at light pressure, widens when tilted (shading with the side of the lead).
    Pencil,
    /// Very pressure-sensitive (thin to thick), widens with tilt.
    Brush,
    /// Constant width.
    Highlighter,
}

impl Nib {
    /// Opacity the tool is drawn with.
    pub fn alpha(self) -> f32 {
        match self {
            Nib::Pen | Nib::Brush => 1.0,
            Nib::Pencil => 0.8,
            Nib::Highlighter => 0.35,
        }
    }
}

/// Response curve of a nib: stroke radius for base `width`, pressure `p` (0 = unknown) and
/// tilt `t` (radians from perpendicular).
pub fn nib_radius(nib: Nib, width: f64, p: f64, t: f64) -> f64 {
    let pr = if p <= 0.0 { 0.5 } else { p.min(1.0) };
    let tilt = t.clamp(0.0, std::f64::consts::FRAC_PI_2).sin();
    let half = width / 2.0;
    match nib {
        Nib::Pen => half * (0.45 + 0.9 * pr),
        Nib::Pencil => half * (0.55 + 0.45 * pr) * (1.0 + 1.2 * tilt),
        Nib::Brush => half * (0.12 + 1.6 * pr.powf(1.6)) * (1.0 + 0.8 * tilt),
        Nib::Highlighter => half,
    }
}

pub fn dist(a: Point, b: Point) -> f64 {
    (a.x - b.x).hypot(a.y - b.y)
}

pub fn path_length(pts: &[Point]) -> f64 {
    pts.windows(2).map(|w| dist(w[0], w[1])).sum()
}

pub fn dist_to_segment(p: Point, a: Point, b: Point) -> f64 {
    let (dx, dy) = (b.x - a.x, b.y - a.y);
    let len2 = dx * dx + dy * dy;
    let t = if len2 > 0.0 {
        (((p.x - a.x) * dx + (p.y - a.y) * dy) / len2).clamp(0.0, 1.0)
    } else {
        0.0
    };
    (p.x - (a.x + t * dx)).hypot(p.y - (a.y + t * dy))
}

/// Ramer–Douglas–Peucker simplification; keeps pressure.
pub fn simplify(pts: &[Point], eps: f64) -> Vec<Point> {
    if pts.len() < 3 {
        return pts.to_vec();
    }
    let mut keep = vec![false; pts.len()];
    keep[0] = true;
    keep[pts.len() - 1] = true;
    let mut stack = vec![(0, pts.len() - 1)];
    while let Some((i0, i1)) = stack.pop() {
        let (mut dmax, mut idx) = (0.0, 0);
        for i in i0 + 1..i1 {
            let d = dist_to_segment(pts[i], pts[i0], pts[i1]);
            if d > dmax {
                dmax = d;
                idx = i;
            }
        }
        if dmax > eps && idx > 0 {
            keep[idx] = true;
            stack.push((i0, idx));
            stack.push((idx, i1));
        }
    }
    pts.iter().zip(keep).filter(|(_, k)| *k).map(|(p, _)| *p).collect()
}

/// Light exponential smoothing of raw input (reduces digitiser jitter).
///
/// Kept for callers that want it; strokes are prepared with [`steady`], which has no lag.
pub fn smooth(pts: &[Point], k: f64) -> Vec<Point> {
    if pts.len() < 3 {
        return pts.to_vec();
    }
    let mut out = Vec::with_capacity(pts.len());
    out.push(pts[0]);
    for i in 1..pts.len() - 1 {
        let (p, q, n) = (pts[i], out[i - 1], pts[i + 1]);
        out.push(Point::with_tilt(
            q.x + (p.x - q.x) * k + (n.x - p.x) * k * 0.25,
            q.y + (p.y - q.y) * k + (n.y - p.y) * k * 0.25,
            p.p,
            p.t,
        ));
    }
    out.push(pts[pts.len() - 1]);
    out
}

/// Digitiser jitter, in screen dp: samples this close together are mostly noise.
const JITTER_DP: f64 = 0.6;

/// Jitter smoothing that does not lag behind the pen and leaves fast strokes alone.
///
/// Each inner point moves part of the way towards the midpoint of its neighbours. The weight
/// is 0.5 when the samples are dense (slow writing, where jitter shows) and falls towards 0 as
/// they spread out (fast strokes, where the samples are the shape and must be kept). Real
/// corners ([`CORNER`]) and the end points stay where they are. Each output point depends only
/// on its two neighbours, so a growing stroke changes only at its tip: the stroke in progress
/// and the stored stroke are the same line.
pub fn steady(pts: &[Point], scale: f64) -> Vec<Point> {
    let n = pts.len();
    if n < 3 {
        return pts.to_vec();
    }
    let j = JITTER_DP / scale.max(0.05);
    let mut out = Vec::with_capacity(n);
    out.push(pts[0]);
    for i in 1..n - 1 {
        let (a, p, b) = (pts[i - 1], pts[i], pts[i + 1]);
        if turn(a, p, b) > CORNER {
            out.push(p);
            continue;
        }
        let d = dist(a, p).max(dist(p, b)) / j;
        let w = 0.5 / (1.0 + d * d);
        out.push(Point::with_tilt(
            p.x + ((a.x + b.x) / 2.0 - p.x) * w,
            p.y + ((a.y + b.y) / 2.0 - p.y) * w,
            p.p,
            p.t,
        ));
    }
    out.push(pts[n - 1]);
    out
}

/// Prepare a stroke for storage: steady, simplify, round to 0.01 px. `scale` is screen dp
/// per page unit. The stroke in progress is drawn from the same points
/// (`PageDoc::current_geometry`), so what is drawn while writing is what is kept.
pub fn finish_points(raw: &[Point], scale: f64) -> Vec<Point> {
    simplify(&steady(raw, scale), 0.35 / scale)
        .into_iter()
        .map(|p| Point::with_tilt(round2(p.x), round2(p.y), round2(p.p), round2(p.t)))
        .collect()
}

fn round2(v: f64) -> f64 {
    (v * 100.0).round() / 100.0
}

/// Stroke radius at a point given base width and pressure.
pub fn radius_at(width: f64, p: f64, pressure_sensitive: bool) -> f64 {
    if !pressure_sensitive {
        return width / 2.0;
    }
    let pr = if p == 0.0 { 0.5 } else { p };
    (width / 2.0) * (0.45 + 0.9 * pr)
}

/// Variable-width outline polygon for a stroke (closed list of points, pressure unused).
pub fn outline(pts: &[Point], width: f64, pressure_sensitive: bool) -> Vec<Point> {
    outline_with(pts, |p| radius_at(width, p.p, pressure_sensitive))
}

/// Outline of a stroke drawn with `nib` (pressure and tilt response, P1-10).
pub fn outline_nib(pts: &[Point], width: f64, nib: Nib) -> Vec<Point> {
    outline_with(pts, |p| nib_radius(nib, width, p.p, p.t))
}

/// [`outline`] for a coarser drawing: the curve may stray up to `tol` page units (at
/// least [`SPLINE_TOL`]), so fewer points are made. For levels of detail zoomed out.
pub fn outline_coarse(pts: &[Point], width: f64, pressure_sensitive: bool, tol: f64) -> Vec<Point> {
    outline_within(pts, |p| radius_at(width, p.p, pressure_sensitive), tol.max(SPLINE_TOL))
}

/// [`outline_nib`] for a coarser drawing, as [`outline_coarse`].
pub fn outline_nib_coarse(pts: &[Point], width: f64, nib: Nib, tol: f64) -> Vec<Point> {
    outline_within(pts, |p| nib_radius(nib, width, p.p, p.t), tol.max(SPLINE_TOL))
}

/// Turn angle (radians, 0 = straight on) above which a vertex is a real corner: it is kept
/// sharp when smoothing, and joined with a round arc instead of a miter.
const CORNER: f64 = 1.2;

fn unit(a: Point, b: Point) -> Option<(f64, f64)> {
    let (dx, dy) = (b.x - a.x, b.y - a.y);
    let l = dx.hypot(dy);
    (l > 1e-9).then(|| (dx / l, dy / l))
}

/// Turn angle at `v` between the segments `u -> v` and `v -> w`.
fn turn(u: Point, v: Point, w: Point) -> f64 {
    match (unit(u, v), unit(v, w)) {
        (Some(a), Some(b)) => (a.0 * b.0 + a.1 * b.1).clamp(-1.0, 1.0).acos(),
        _ => 0.0,
    }
}

/// Shortest piece of curve between two output points of [`spline`], in page units.
const SPLINE_STEP: f64 = 1.0;
/// How far (page units) the drawn pieces of [`spline`] may stray from the true curve, at
/// full size. Coarser drawings (zoomed far out) pass a larger tolerance.
pub const SPLINE_TOL: f64 = 0.06;

/// The centre line as a smooth curve through every point (centripetal Catmull–Rom).
///
/// Unlike corner cutting, the curve passes through the samples, so a fast stroke (few samples
/// far apart) keeps its size and shape instead of being shrunk inside its chords. Real corners
/// ([`CORNER`]) get a one-sided tangent, so tidied shapes and sharp turns stay sharp; at the
/// two ends the curve carries on as it bends next to them. Pressure and tilt are interpolated along each piece. The curve between two points
/// depends only on them and their neighbours, so a growing stroke changes only near its tip.
fn spline(pts: &[Point], tol: f64) -> Vec<Point> {
    let n = pts.len();
    if n < 3 {
        return pts.to_vec();
    }
    let corner: Vec<bool> = (0..n)
        .map(|i| i > 0 && i < n - 1 && turn(pts[i - 1], pts[i], pts[i + 1]) > CORNER)
        .collect();
    // How much the line bends at each point (0 at a corner: the curve does not go round it).
    let mut bends: Vec<f64> = (0..n)
        .map(|i| {
            if i == 0 || i == n - 1 || corner[i] {
                0.0
            } else {
                turn(pts[i - 1], pts[i], pts[i + 1])
            }
        })
        .collect();
    bends[0] = bends[1];
    bends[n - 1] = bends[n - 2];
    // A point before `a`, opposite `b`: the tangent at `a` runs along a–b (a corner).
    let mirror = |a: Point, b: Point| Point::with_tilt(2.0 * a.x - b.x, 2.0 * a.y - b.y, a.p, a.t);
    // A point before the end `a`, on the parabola through a, b, c: the curve keeps bending.
    let extend = |a: Point, b: Point, c: Point| {
        Point::with_tilt(3.0 * a.x - 3.0 * b.x + c.x, 3.0 * a.y - 3.0 * b.y + c.y, a.p, a.t)
    };
    let before = |i: usize| -> Point {
        if i == 0 {
            if corner[1] {
                mirror(pts[0], pts[1])
            } else {
                extend(pts[0], pts[1], pts[2])
            }
        } else if corner[i] {
            mirror(pts[i], pts[i + 1])
        } else {
            pts[i - 1]
        }
    };
    let after = |i: usize| -> Point {
        if i == n - 1 {
            if corner[n - 2] {
                mirror(pts[n - 1], pts[n - 2])
            } else {
                extend(pts[n - 1], pts[n - 2], pts[n - 3])
            }
        } else if corner[i] {
            mirror(pts[i], pts[i - 1])
        } else {
            pts[i + 1]
        }
    };
    let mut out = Vec::with_capacity(n * 3);
    out.push(pts[0]);
    for i in 0..n - 1 {
        let (p1, p2) = (pts[i], pts[i + 1]);
        // As many pieces as the bend needs to stay within `tol` of the curve: none on
        // straight runs, more where the line curves, none shorter than SPLINE_STEP. An arc
        // of length L turning by B, cut in k chords, strays by about L·B / (8k²).
        let len = dist(p1, p2);
        let bend = (bends[i] + bends[i + 1]) / 2.0;
        let need = (len * bend / (8.0 * tol.max(1e-3))).sqrt().ceil();
        let steps = (need.min((len / SPLINE_STEP).ceil()) as usize).clamp(1, 32);
        if steps > 1 {
            let (p0, p3) = (before(i), after(i + 1));
            // Knot intervals: square root of the distances (centripetal, no cusps or loops).
            let k = |a: Point, b: Point| dist(a, b).sqrt().max(1e-6);
            let (t1, t2, t3) = (k(p0, p1), k(p1, p2), k(p2, p3));
            let (t0, t1, t2, t3) = (0.0, t1, t1 + t2, t1 + t2 + t3);
            let mix = |a: (f64, f64), b: (f64, f64), ta: f64, tb: f64, t: f64| {
                let w = (t - ta) / (tb - ta);
                (a.0 + (b.0 - a.0) * w, a.1 + (b.1 - a.1) * w)
            };
            let (q0, q1, q2, q3) = ((p0.x, p0.y), (p1.x, p1.y), (p2.x, p2.y), (p3.x, p3.y));
            for s in 1..steps {
                let f = s as f64 / steps as f64;
                let t = t1 + (t2 - t1) * f;
                let a1 = mix(q0, q1, t0, t1, t);
                let a2 = mix(q1, q2, t1, t2, t);
                let a3 = mix(q2, q3, t2, t3, t);
                let b1 = mix(a1, a2, t0, t2, t);
                let b2 = mix(a2, a3, t1, t3, t);
                let c = mix(b1, b2, t1, t2, t);
                out.push(Point::with_tilt(
                    c.0,
                    c.1,
                    p1.p + (p2.p - p1.p) * f,
                    p1.t + (p2.t - p1.t) * f,
                ));
            }
        }
        out.push(p2);
    }
    out
}

/// Outline with the radius at each point given by `radius`.
///
/// The centre line is first turned into a smooth curve through its points ([`spline`]). Each vertex
/// then contributes offset points on both sides: one averaged point for a gentle bend, and for
/// a sharp turn the two offsets of its segments, with a round arc on the outside, so reversals
/// (the tip of an `f`, `y` or `t`) end in a rounded join and not in a needle.
pub fn outline_with(pts: &[Point], radius: impl Fn(&Point) -> f64) -> Vec<Point> {
    outline_within(pts, radius, SPLINE_TOL)
}

/// [`outline_with`], the centre line drawn within `tol` page units of its curve.
pub fn outline_within(pts: &[Point], radius: impl Fn(&Point) -> f64, tol: f64) -> Vec<Point> {
    // Drop repeated samples: they have no direction and pinch the outline.
    let mut c: Vec<Point> = Vec::with_capacity(pts.len());
    for p in pts {
        if c.last().is_none_or(|q| dist(*q, *p) > 0.05) {
            c.push(*p);
        }
    }
    if c.is_empty() {
        return vec![];
    }
    if c.len() == 1 || path_length(&c) < 0.5 {
        let r = radius(&c[0]).max(0.5);
        return circle_poly(c[0], r, 12);
    }
    if c.len() >= 3 {
        c = spline(&c, tol);
    }
    let n = c.len();
    let mut left: Vec<Point> = Vec::with_capacity(n + 8);
    let mut right: Vec<Point> = Vec::with_capacity(n + 8);
    for i in 0..n {
        let r = radius(&c[i]);
        let d0 = if i > 0 { unit(c[i - 1], c[i]) } else { None };
        let d1 = if i + 1 < n { unit(c[i], c[i + 1]) } else { None };
        // Left normal of direction (dx, dy) is (-dy, dx).
        let (d0, d1) = match (d0, d1) {
            (Some(a), Some(b)) => (a, b),
            (Some(a), None) | (None, Some(a)) => (a, a),
            (None, None) => continue,
        };
        let cross = d0.0 * d1.1 - d0.1 * d1.0;
        let dot = (d0.0 * d1.0 + d0.1 * d1.1).clamp(-1.0, 1.0);
        let ang = dot.acos();
        let p = c[i];
        let off = |d: (f64, f64), s: f64| Point::xy(p.x - d.1 * r * s, p.y + d.0 * r * s);
        if ang <= 0.35 {
            // Gentle bend: the averaged normal, with the miter length limited.
            let (mx, my) = (d0.0 + d1.0, d0.1 + d1.1);
            let l = mx.hypot(my).max(1e-9);
            let k = (2.0 / l).min(1.06);
            let (nx, ny) = (-my / l * k * r, mx / l * k * r);
            left.push(Point::xy(p.x + nx, p.y + ny));
            right.push(Point::xy(p.x - nx, p.y - ny));
        } else {
            // Sharp turn: the outside side gets an arc from the incoming to the outgoing normal.
            let arc = |s: f64| -> Vec<Point> {
                let (n0x, n0y) = (-d0.1 * s, d0.0 * s);
                let start = n0y.atan2(n0x);
                // Normals turn with the direction: counter-clockwise for cross > 0.
                let sweep = if cross >= 0.0 { ang } else { -ang };
                let steps = ((ang / 0.3).ceil() as usize).max(2);
                (0..=steps)
                    .map(|k| {
                        let t = start + sweep * (k as f64 / steps as f64);
                        Point::xy(p.x + t.cos() * r, p.y + t.sin() * r)
                    })
                    .collect()
            };
            if cross >= 0.0 {
                // Turning left: the right side is outside.
                left.push(off(d0, 1.0));
                left.push(off(d1, 1.0));
                right.extend(arc(-1.0));
            } else {
                right.push(off(d0, -1.0));
                right.push(off(d1, -1.0));
                left.extend(arc(1.0));
            }
        }
    }
    let cap_end = cap(c[n - 1], c[n - 2], radius(&c[n - 1]));
    let cap_start = cap(c[0], c[1], radius(&c[0]));
    right.reverse();
    let mut out = left;
    out.extend(cap_end);
    out.extend(right);
    out.extend(cap_start);
    out
}

fn cap(p: Point, prev: Point, r: f64) -> Vec<Point> {
    let ang = (p.y - prev.y).atan2(p.x - prev.x);
    (1..8)
        .map(|i| {
            let t = ang + std::f64::consts::FRAC_PI_2 - (i as f64 / 8.0) * std::f64::consts::PI;
            Point::xy(p.x + t.cos() * r, p.y + t.sin() * r)
        })
        .collect()
}

fn circle_poly(c: Point, r: f64, n: usize) -> Vec<Point> {
    (0..n)
        .map(|i| {
            let t = (i as f64 / n as f64) * std::f64::consts::TAU;
            Point::xy(c.x + t.cos() * r, c.y + t.sin() * r)
        })
        .collect()
}

/// True when `p` is within `r` of the polyline.
pub fn hit_polyline(pts: &[Point], p: Point, r: f64) -> bool {
    match pts.len() {
        0 => false,
        1 => dist(pts[0], p) <= r,
        _ => pts.windows(2).any(|w| dist_to_segment(p, w[0], w[1]) <= r),
    }
}

/// True when segment a–b passes within `r` of the polyline (used by the eraser).
pub fn segment_hits_polyline(pts: &[Point], a: Point, b: Point, r: f64) -> bool {
    let steps = (dist(a, b) / r.max(1.0)).ceil().max(1.0) as usize;
    (0..=steps).any(|i| {
        let t = i as f64 / steps as f64;
        hit_polyline(pts, Point::xy(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t), r)
    })
}

/// Partial eraser (P1-11): the pieces of polyline `pts` that lie outside every eraser
/// capsule (segment `a`–`b`, radius `r`), in drawing order, or `None` when no capsule
/// touches it. The input is not modified (ADR-0003): pieces are new point lists made of the
/// original points plus interpolated cut points. Pieces shorter than `min_len` are dropped.
pub fn erase_pieces(pts: &[Point], capsules: &[(Point, Point)], r: f64, min_len: f64) -> Option<Vec<Vec<Point>>> {
    if pts.is_empty() {
        return None;
    }
    // Only capsules near the stroke matter.
    let (mut x0, mut y0, mut x1, mut y1) = (f64::INFINITY, f64::INFINITY, f64::NEG_INFINITY, f64::NEG_INFINITY);
    for p in pts {
        x0 = x0.min(p.x);
        y0 = y0.min(p.y);
        x1 = x1.max(p.x);
        y1 = y1.max(p.y);
    }
    let near: Vec<(Point, Point)> = capsules
        .iter()
        .filter(|(a, b)| {
            a.x.min(b.x) - r <= x1 && a.x.max(b.x) + r >= x0 && a.y.min(b.y) - r <= y1 && a.y.max(b.y) + r >= y0
        })
        .copied()
        .collect();
    if near.is_empty() {
        return None;
    }
    let inside = |p: Point| near.iter().any(|(a, b)| dist_to_segment(p, *a, *b) <= r);
    if pts.len() == 1 {
        return inside(pts[0]).then(Vec::new);
    }
    let mut touched = false;
    let mut pieces: Vec<Vec<Point>> = vec![];
    let mut cur: Vec<Point> = vec![];
    let mut prev_in = inside(pts[0]);
    if prev_in {
        touched = true;
    } else {
        cur.push(pts[0]);
    }
    let step = (r / 4.0).max(0.25);
    for w in pts.windows(2) {
        let (a, b) = (w[0], w[1]);
        let steps = (dist(a, b) / step).ceil().max(1.0) as usize;
        let mut t_prev = 0.0;
        for k in 1..=steps {
            let t = k as f64 / steps as f64;
            let now_in = inside(a.lerp(b, t));
            if now_in != prev_in {
                touched = true;
                // Bisect for the boundary between the two samples.
                let (mut lo, mut hi) = (t_prev, t);
                for _ in 0..16 {
                    let mid = (lo + hi) / 2.0;
                    if inside(a.lerp(b, mid)) == prev_in {
                        lo = mid;
                    } else {
                        hi = mid;
                    }
                }
                // Leaving the eraser starts a new piece; entering it ends the current one.
                cur.push(a.lerp(b, if prev_in { hi } else { lo }));
                if !prev_in {
                    pieces.push(std::mem::take(&mut cur));
                }
            }
            prev_in = now_in;
            t_prev = t;
        }
        if !prev_in {
            cur.push(b);
        }
    }
    if !touched {
        return None;
    }
    if !cur.is_empty() {
        pieces.push(cur);
    }
    pieces.retain(|p| p.len() >= 2 && path_length(p) >= min_len);
    Some(pieces)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn wave() -> Vec<Point> {
        (0..50)
            .map(|i| Point::xy(i as f64 * 2.0, (i as f64 / 5.0).sin() * 10.0))
            .collect()
    }

    #[test]
    fn outline_surrounds_stroke() {
        let pts = wave();
        assert!(outline(&pts, 4.0, true).len() > pts.len() * 2);
        assert_eq!(outline(&pts[..1], 4.0, true).len(), 12);
    }

    #[test]
    fn simplify_keeps_endpoints_and_reduces() {
        let pts = wave();
        let s = simplify(&pts, 0.5);
        assert_eq!(s[0], pts[0]);
        assert_eq!(*s.last().unwrap(), *pts.last().unwrap());
        assert!(s.len() < pts.len());
        assert!(finish_points(&pts, 1.0).len() <= pts.len());
    }

    #[test]
    fn hit_tests() {
        let pts = wave();
        assert!(hit_polyline(&pts, Point::xy(20.0, 2f64.sin() * 10.0 + 1.0), 2.0));
        assert!(!hit_polyline(&pts, Point::xy(20.0, 50.0), 2.0));
        assert!(segment_hits_polyline(
            &pts,
            Point::xy(20.0, -30.0),
            Point::xy(20.0, 30.0),
            1.0
        ));
        assert!(!segment_hits_polyline(
            &pts,
            Point::xy(-30.0, -30.0),
            Point::xy(-20.0, 30.0),
            1.0
        ));
    }

    #[test]
    fn nib_curves() {
        // Pen matches the historical curve; tilt only matters for pencil and brush.
        assert_eq!(nib_radius(Nib::Pen, 4.0, 0.7, 1.0), radius_at(4.0, 0.7, true));
        assert!(nib_radius(Nib::Pencil, 4.0, 0.5, 1.2) > nib_radius(Nib::Pencil, 4.0, 0.5, 0.0) * 1.8);
        assert!(nib_radius(Nib::Brush, 4.0, 1.0, 0.0) > nib_radius(Nib::Brush, 4.0, 0.1, 0.0) * 5.0);
        assert_eq!(nib_radius(Nib::Highlighter, 20.0, 0.1, 1.0), 10.0);
        assert_eq!(
            nib_radius(Nib::Brush, 4.0, 0.0, 0.0),
            nib_radius(Nib::Brush, 4.0, 0.5, 0.0)
        );
        let pts: Vec<Point> = (0..20).map(|i| Point::with_tilt(i as f64, 0.0, 0.5, 1.0)).collect();
        assert!(outline_nib(&pts, 4.0, Nib::Pencil).len() > 20);
    }

    #[test]
    fn partial_erase_splits_and_keeps_original_points() {
        let pts: Vec<Point> = (0..=100).map(|i| Point::new(i as f64, 0.0, 0.6)).collect();
        let cut = [(Point::xy(50.0, -20.0), Point::xy(50.0, 20.0))];
        let pieces = erase_pieces(&pts, &cut, 5.0, 0.5).unwrap();
        assert_eq!(pieces.len(), 2);
        let (l, r) = (&pieces[0], &pieces[1]);
        assert_eq!(l[0], pts[0]);
        assert!((l.last().unwrap().x - 45.0).abs() < 0.01, "{:?}", l.last());
        assert!((r[0].x - 55.0).abs() < 0.01);
        assert_eq!(*r.last().unwrap(), pts[100]);
        assert!(
            l[..l.len() - 1].iter().all(|p| pts.contains(p)),
            "original points reused as they were"
        );
        assert_eq!(
            erase_pieces(&pts, &[(Point::xy(0.0, 50.0), Point::xy(100.0, 50.0))], 5.0, 0.5),
            None
        );
        let all = [(Point::xy(-10.0, 0.0), Point::xy(110.0, 0.0))];
        assert_eq!(erase_pieces(&pts, &all, 5.0, 0.5), Some(vec![]));
        // Erasing the start only leaves one piece.
        let start = [(Point::xy(0.0, 0.0), Point::xy(0.0, 0.0))];
        let p = erase_pieces(&pts, &start, 10.0, 0.5).unwrap();
        assert_eq!(p.len(), 1);
        assert!((p[0][0].x - 10.0).abs() < 0.01);
    }

    #[test]
    fn pressure_changes_radius() {
        assert!(radius_at(4.0, 1.0, true) > radius_at(4.0, 0.1, true));
        assert_eq!(radius_at(4.0, 1.0, false), 2.0);
        assert_eq!(radius_at(4.0, 0.0, true), radius_at(4.0, 0.5, true));
    }
}

#[cfg(test)]
mod outline_smooth_tests {
    use super::*;

    fn area(poly: &[Point]) -> f64 {
        let n = poly.len();
        (0..n)
            .map(|i| poly[i].x * poly[(i + 1) % n].y - poly[(i + 1) % n].x * poly[i].y)
            .sum::<f64>()
            / 2.0
    }

    /// Farthest any outline point lies from the centre line.
    fn max_reach(poly: &[Point], line: &[Point]) -> f64 {
        poly.iter()
            .map(|p| {
                line.windows(2)
                    .map(|w| dist_to_segment(*p, w[0], w[1]))
                    .fold(f64::MAX, f64::min)
            })
            .fold(0.0, f64::max)
    }

    #[test]
    fn reversal_ends_round_not_in_a_needle() {
        // Up the stem of an `f`, then straight back down: a 180° turn.
        let line = vec![Point::xy(0.0, 0.0), Point::xy(0.0, -20.0), Point::xy(0.5, 0.0)];
        let o = outline(&line, 3.0, false);
        assert!(max_reach(&o, &line) < 1.5 * 1.2, "spike: {}", max_reach(&o, &line));
        assert!(area(&o).abs() > 0.0);
    }

    #[test]
    fn right_angle_keeps_its_corner_and_is_round_outside() {
        let line = vec![Point::xy(0.0, 0.0), Point::xy(20.0, 0.0), Point::xy(20.0, 20.0)];
        let o = outline(&line, 2.0, false);
        assert!(max_reach(&o, &line) < 1.0 + 1e-6);
        // The corner is not cut: the inner offset of the second segment starts at the vertex.
        assert!(o.iter().any(|p| (p.x - 19.0).abs() < 0.05 && p.y.abs() < 0.05));
    }

    #[test]
    fn repeated_points_and_sharp_zigzag_stay_bounded() {
        let mut line = vec![Point::xy(0.0, 0.0); 3];
        line.extend([
            Point::xy(10.0, 0.0),
            Point::xy(0.5, 1.0),
            Point::xy(10.0, 2.0),
            Point::xy(10.0, 2.0),
        ]);
        let o = outline(&line, 2.0, false);
        assert!(o.iter().all(|p| p.x.is_finite() && p.y.is_finite()));
        assert!(max_reach(&o, &line) < 1.0 + 1e-6, "{}", max_reach(&o, &line));
    }

    #[test]
    fn a_curve_drawn_from_few_points_is_smoothed() {
        // Four points of a quarter circle: the outline has many more points than the input
        // and no vertex of the centre line sticks out of the stroke.
        let line: Vec<Point> = (0..4)
            .map(|i| {
                let t = i as f64 / 3.0 * std::f64::consts::FRAC_PI_2;
                Point::xy(30.0 * t.cos(), 30.0 * t.sin())
            })
            .collect();
        let o = outline(&line, 2.0, false);
        assert!(o.len() > 30);
        assert!(max_reach(&o, &line) < 2.0);
    }
}

#[cfg(test)]
mod steady_tests {
    use super::*;

    /// Distance of every outline point from (0, 0), as (nearest, farthest).
    fn reach(poly: &[Point]) -> (f64, f64) {
        poly.iter()
            .map(|p| p.x.hypot(p.y))
            .fold((f64::MAX, 0.0), |(lo, hi), d| (lo.min(d), hi.max(d)))
    }

    #[test]
    fn a_fast_curve_keeps_its_size() {
        // A circle of radius 30 written fast: only 8 samples on it (one every 45°). The
        // outline follows the circle, not the octagon's chords (corner cutting shrank it).
        let line: Vec<Point> = (0..=7)
            .map(|i| {
                let t = i as f64 / 8.0 * std::f64::consts::TAU;
                Point::xy(30.0 * t.cos(), 30.0 * t.sin())
            })
            .collect();
        let o = outline(&line, 2.0, false);
        let (lo, hi) = reach(&o);
        assert!(hi < 31.0 + 0.4, "bulges out to {hi}");
        assert!(lo > 29.0 - 0.6, "cut inside to {lo}");
        // Between two samples the line stays near the circle; the chords are 2.3 inside it.
        let mid = spline(&line, SPLINE_TOL);
        let worst = mid.iter().map(|p| (p.x.hypot(p.y) - 30.0).abs()).fold(0.0, f64::max);
        assert!(worst < 0.7, "off the circle by {worst}");
    }

    #[test]
    fn spline_passes_through_every_sample_and_keeps_corners() {
        let line = vec![
            Point::xy(0.0, 0.0),
            Point::xy(10.0, 3.0),
            Point::xy(20.0, 0.0), // a sharp turn: a real corner
            Point::xy(20.0, 20.0),
            Point::xy(30.0, 25.0),
        ];
        let s = spline(&line, SPLINE_TOL);
        for p in &line {
            assert!(s.contains(p), "{p:?} missing");
        }
        // At the corner the curve arrives and leaves along the straight segments.
        let i = s.iter().position(|p| *p == line[2]).unwrap();
        let dir = |a: Point, b: Point| (b.y - a.y).atan2(b.x - a.x);
        assert!((dir(line[2], s[i + 1]) - std::f64::consts::FRAC_PI_2).abs() < 0.12);
        assert!((dir(s[i - 1], line[2]) - dir(line[1], line[2])).abs() < 0.12);
        // Curved pieces are cut finely, straight ones are left whole.
        assert!(s.len() > line.len() + 6);
        let straight = spline(
            &[
                Point::xy(0.0, 0.0),
                Point::xy(10.0, 0.0),
                Point::xy(20.0, 0.0),
                Point::xy(30.0, 0.0),
            ],
            SPLINE_TOL,
        );
        assert_eq!(straight.len(), 4);
    }

    #[test]
    fn steady_does_not_lag_or_move_fast_samples() {
        // Evenly spaced samples on a straight line (any speed): nothing moves.
        let line: Vec<Point> = (0..30).map(|i| Point::xy(i as f64 * 3.0, i as f64 * 1.5)).collect();
        for (a, b) in steady(&line, 1.0).iter().zip(&line) {
            assert!(dist(*a, *b) < 1e-9);
        }
        // A fast zigzag (samples 20 dp apart): the samples are the shape and stay put.
        let zig: Vec<Point> = (0..10)
            .map(|i| Point::xy(i as f64 * 20.0, if i % 2 == 0 { 0.0 } else { 15.0 }))
            .collect();
        for (a, b) in steady(&zig, 1.0).iter().zip(&zig) {
            assert!(dist(*a, *b) < 0.05, "moved {}", dist(*a, *b));
        }
        // Slow writing with jitter (samples 0.4 dp apart, ±0.08 dp noise): the noise is reduced.
        let noisy: Vec<Point> = (0..60)
            .map(|i| Point::xy(i as f64 * 0.4, if i % 2 == 0 { 0.08 } else { -0.08 }))
            .collect();
        let s = steady(&noisy, 1.0);
        let dev = |pts: &[Point]| pts[1..pts.len() - 1].iter().map(|p| p.y.abs()).fold(0.0, f64::max);
        assert!(dev(&s) < dev(&noisy) * 0.75, "{} vs {}", dev(&s), dev(&noisy));
    }

    #[test]
    fn steady_changes_only_the_tip_of_a_growing_stroke() {
        // The stroke drawn while writing and the stored one are the same line: adding a sample
        // moves at most the last old point.
        let all: Vec<Point> = (0..40)
            .map(|i| {
                let t = i as f64 * 0.21;
                Point::new(t * 9.0, (t * 2.0).sin() * 8.0, 0.4 + 0.01 * i as f64)
            })
            .collect();
        for k in 3..all.len() {
            let (a, b) = (steady(&all[..k], 1.5), steady(&all[..=k], 1.5));
            assert_eq!(a[..k - 1], b[..k - 1]);
        }
    }
}
