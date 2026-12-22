//! Smooth curve fitting for tidied strokes: a hand-drawn curve becomes a chain of cubic Béziers
//! (Schneider's algorithm) that meet smoothly, with real corners kept sharp, so tidying a curve
//! gives a curve and not straight segments joined end to end.

use nb_ink::{path_length, Point};

type V = (f64, f64);

fn add(a: V, b: V) -> V {
    (a.0 + b.0, a.1 + b.1)
}
fn sub(a: V, b: V) -> V {
    (a.0 - b.0, a.1 - b.1)
}
fn mul(a: V, k: f64) -> V {
    (a.0 * k, a.1 * k)
}
fn dot(a: V, b: V) -> f64 {
    a.0 * b.0 + a.1 * b.1
}
fn len(a: V) -> f64 {
    a.0.hypot(a.1)
}
fn unit(a: V) -> V {
    let l = len(a);
    if l < 1e-12 {
        (0.0, 0.0)
    } else {
        (a.0 / l, a.1 / l)
    }
}
fn v(p: Point) -> V {
    (p.x, p.y)
}

type Bez = [V; 4];

fn eval(b: &Bez, t: f64) -> V {
    let m = 1.0 - t;
    let (c0, c1, c2, c3) = (m * m * m, 3.0 * m * m * t, 3.0 * m * t * t, t * t * t);
    (
        c0 * b[0].0 + c1 * b[1].0 + c2 * b[2].0 + c3 * b[3].0,
        c0 * b[0].1 + c1 * b[1].1 + c2 * b[2].1 + c3 * b[3].1,
    )
}

fn d1(b: &Bez, t: f64) -> V {
    let m = 1.0 - t;
    let q = [sub(b[1], b[0]), sub(b[2], b[1]), sub(b[3], b[2])];
    let (c0, c1, c2) = (3.0 * m * m, 6.0 * m * t, 3.0 * t * t);
    (
        c0 * q[0].0 + c1 * q[1].0 + c2 * q[2].0,
        c0 * q[0].1 + c1 * q[1].1 + c2 * q[2].1,
    )
}

fn d2(b: &Bez, t: f64) -> V {
    let m = 1.0 - t;
    let a = add(sub(b[2], mul(b[1], 2.0)), b[0]);
    let c = add(sub(b[3], mul(b[2], 2.0)), b[1]);
    (6.0 * (m * a.0 + t * c.0), 6.0 * (m * a.1 + t * c.1))
}

fn chord_param(p: &[V]) -> Vec<f64> {
    let mut u = vec![0.0];
    for i in 1..p.len() {
        u.push(u[i - 1] + len(sub(p[i], p[i - 1])));
    }
    let total = *u.last().unwrap();
    if total > 0.0 {
        u.iter_mut().for_each(|x| *x /= total);
    }
    u
}

fn generate(p: &[V], u: &[f64], t1: V, t2: V) -> Bez {
    let (first, last) = (p[0], p[p.len() - 1]);
    let (mut c00, mut c01, mut c11, mut x0, mut x1) = (0.0, 0.0, 0.0, 0.0, 0.0);
    for (i, &t) in u.iter().enumerate() {
        let m = 1.0 - t;
        let (b0, b1, b2, b3) = (m * m * m, 3.0 * m * m * t, 3.0 * m * t * t, t * t * t);
        let a1 = mul(t1, b1);
        let a2 = mul(t2, b2);
        c00 += dot(a1, a1);
        c01 += dot(a1, a2);
        c11 += dot(a2, a2);
        let tmp = sub(p[i], add(mul(first, b0 + b1), mul(last, b2 + b3)));
        x0 += dot(a1, tmp);
        x1 += dot(a2, tmp);
    }
    let seg = len(sub(last, first));
    let det = c00 * c11 - c01 * c01;
    let (mut al, mut ar) = if det.abs() > 1e-12 {
        ((x0 * c11 - x1 * c01) / det, (c00 * x1 - c01 * x0) / det)
    } else {
        (0.0, 0.0)
    };
    // A degenerate or backwards solution would fold the curve: use the classic third of the chord.
    if al < 1e-6 * seg || ar < 1e-6 * seg {
        al = seg / 3.0;
        ar = seg / 3.0;
    }
    [first, add(first, mul(t1, al)), add(last, mul(t2, ar)), last]
}

fn reparam(b: &Bez, p: &[V], u: &[f64]) -> Vec<f64> {
    p.iter()
        .zip(u)
        .map(|(&q, &t)| {
            let d = sub(eval(b, t), q);
            let (e1, e2) = (d1(b, t), d2(b, t));
            let num = dot(d, e1);
            let den = dot(e1, e1) + dot(d, e2);
            if den.abs() < 1e-12 {
                t
            } else {
                (t - num / den).clamp(0.0, 1.0)
            }
        })
        .collect()
}

fn max_error(b: &Bez, p: &[V], u: &[f64]) -> (f64, usize) {
    let (mut worst, mut at) = (0.0, p.len() / 2);
    for i in 1..p.len() - 1 {
        let d = sub(eval(b, u[i]), p[i]);
        let e = dot(d, d);
        if e >= worst {
            worst = e;
            at = i;
        }
    }
    (worst, at)
}

fn fit_cubic(p: &[V], t1: V, t2: V, err2: f64, out: &mut Vec<Bez>) {
    if p.len() == 2 {
        let d = len(sub(p[1], p[0])) / 3.0;
        out.push([p[0], add(p[0], mul(t1, d)), add(p[1], mul(t2, d)), p[1]]);
        return;
    }
    let mut u = chord_param(p);
    let mut b = generate(p, &u, t1, t2);
    let (mut e, mut split) = max_error(&b, p, &u);
    if e < err2 {
        out.push(b);
        return;
    }
    if e < err2 * 16.0 {
        for _ in 0..6 {
            u = reparam(&b, p, &u);
            b = generate(p, &u, t1, t2);
            (e, split) = max_error(&b, p, &u);
            if e < err2 {
                out.push(b);
                return;
            }
        }
    }
    let split = split.clamp(1, p.len() - 2);
    let centre = unit(sub(p[split - 1], p[split + 1]));
    fit_cubic(&p[..=split], t1, centre, err2, out);
    fit_cubic(&p[split..], mul(centre, -1.0), t2, err2, out);
}

/// Points at equal spacing along the polyline (first and last kept).
fn resample(pts: &[V], step: f64) -> Vec<V> {
    let total: f64 = pts.windows(2).map(|w| len(sub(w[1], w[0]))).sum();
    let n = ((total / step).round() as usize).max(2);
    let step = total / n as f64;
    let mut out = vec![pts[0]];
    let (mut seg, mut acc) = (0, 0.0);
    for k in 1..n {
        let target = k as f64 * step;
        while seg + 1 < pts.len() - 1 && acc + len(sub(pts[seg + 1], pts[seg])) < target {
            acc += len(sub(pts[seg + 1], pts[seg]));
            seg += 1;
        }
        let l = len(sub(pts[seg + 1], pts[seg])).max(1e-12);
        let f = ((target - acc) / l).clamp(0.0, 1.0);
        out.push(add(pts[seg], mul(sub(pts[seg + 1], pts[seg]), f)));
    }
    out.push(pts[pts.len() - 1]);
    out
}

/// Light smoothing of a resampled stroke (ends stay put) to take the tremor out before fitting.
fn relax(p: &mut [V], closed: bool) {
    let n = p.len();
    for _ in 0..2 {
        let old = p.to_vec();
        for i in 0..n {
            let (a, c) = match (i, closed) {
                (0, false) => continue,
                (i, false) if i == n - 1 => continue,
                (0, true) => (n - 2, 1),
                (i, true) if i == n - 1 => (n - 2, 1),
                (i, _) => (i - 1, i + 1),
            };
            p[i] = add(mul(old[i], 0.5), mul(add(old[a], old[c]), 0.25));
        }
    }
}

/// Indices of sharp corners: where the path turns by more than ~50° within a short stretch.
fn find_corners(p: &[V], step: f64, l: f64, closed: bool) -> Vec<usize> {
    let n = p.len();
    let k = ((0.05 * l / step).round() as usize).clamp(2, 12);
    if n < 2 * k + 1 {
        return vec![];
    }
    let turn = |i: usize| -> f64 {
        let (a, b) = if closed {
            (p[(i + n - 1 - k % (n - 1)) % (n - 1)], p[(i + k) % (n - 1)])
        } else if i >= k && i + k < n {
            (p[i - k], p[i + k])
        } else {
            return 0.0;
        };
        let (u, w) = (sub(p[i], a), sub(b, p[i]));
        let c = dot(u, w) / (len(u) * len(w)).max(1e-12);
        c.clamp(-1.0, 1.0).acos().to_degrees()
    };
    let t: Vec<f64> = (0..n).map(turn).collect();
    let mut out: Vec<usize> = vec![];
    for i in 0..n {
        if t[i] < 50.0 {
            continue;
        }
        let lo = i.saturating_sub(k);
        let hi = (i + k).min(n - 1);
        if (lo..=hi).all(|j| t[j] <= t[i] && (t[j] < t[i] || j >= i)) {
            out.push(i);
        }
    }
    if !closed {
        out.retain(|&i| i > 1 && i + 2 < n);
    }
    out
}

/// Fit smooth cubic Béziers to a hand-drawn open or closed stroke and return them as a dense
/// polyline (what the renderers draw). Sharp corners stay sharp; everything else is smooth.
/// `None` for a stroke too short or too tangled to be one curve.
pub fn fit(points: &[Point], closed: bool) -> Option<Vec<Point>> {
    let mut raw: Vec<V> = Vec::with_capacity(points.len());
    for p in points {
        if raw.last().is_none_or(|&q| len(sub(v(*p), q)) > 0.5) {
            raw.push(v(*p));
        }
    }
    if closed {
        raw.push(raw[0]);
    }
    if raw.len() < 4 {
        return None;
    }
    let pts: Vec<Point> = raw.iter().map(|&(x, y)| Point::xy(x, y)).collect();
    let l = path_length(&pts);
    let step = (l / 120.0).max(1.5);
    let mut p = resample(&raw, step);
    if closed {
        let first = p[0];
        *p.last_mut().unwrap() = first;
    }
    relax(&mut p, closed);
    let n = p.len();
    if n < 6 {
        return None;
    }
    let corners = find_corners(&p, step, l, closed);
    let err = (0.008 * l).max(1.2);
    let tan_at = |i: usize, dir: f64| -> V {
        let k = 3.min(n - 1);
        let (a, b) = if dir > 0.0 {
            (p[i], p[(i + k).min(n - 1)])
        } else {
            (p[i], p[i.saturating_sub(k)])
        };
        unit(sub(b, a))
    };
    let mut cuts = vec![0];
    cuts.extend(&corners);
    cuts.push(n - 1);
    let mut beziers = Vec::new();
    let smooth_loop = closed && corners.is_empty();
    for w in cuts.windows(2) {
        let piece = &p[w[0]..=w[1]];
        if piece.len() < 2 {
            continue;
        }
        let (mut t1, mut t2) = (tan_at(w[0], 1.0), tan_at(w[1], -1.0));
        if smooth_loop {
            // A closed curve with no corner joins up smoothly where it started.
            let t = unit(sub(p[1], p[n - 2]));
            (t1, t2) = (t, mul(t, -1.0));
        }
        fit_cubic(piece, t1, t2, err * err, &mut beziers);
    }
    let mut out = vec![Point::xy(beziers[0][0].0, beziers[0][0].1)];
    for b in &beziers {
        let chord = len(sub(b[1], b[0])) + len(sub(b[2], b[1])) + len(sub(b[3], b[2]));
        let m = ((chord / 4.0).ceil() as usize).clamp(8, 64);
        for i in 1..=m {
            let q = eval(b, i as f64 / m as f64);
            out.push(Point::xy(q.0, q.1));
        }
    }
    if closed {
        let first = out[0];
        *out.last_mut().unwrap() = first;
    }
    Some(out)
}

/// Whether a stroke crosses itself (a scribble, a figure 8), not counting neighbours.
pub fn self_intersects(pts: &[Point]) -> bool {
    let step = (path_length(pts) / 60.0).max(1.0);
    let p = resample(&pts.iter().map(|q| v(*q)).collect::<Vec<_>>(), step);
    let n = p.len();
    let cross = |a: V, b: V, c: V, d: V| {
        let o = |p: V, q: V, r: V| (q.0 - p.0) * (r.1 - p.1) - (q.1 - p.1) * (r.0 - p.0);
        o(a, b, c) * o(a, b, d) < 0.0 && o(c, d, a) * o(c, d, b) < 0.0
    };
    for i in 0..n - 1 {
        for j in i + 3..n - 1 {
            if cross(p[i], p[i + 1], p[j], p[j + 1]) {
                return true;
            }
        }
    }
    false
}

/// Total absolute turning along the stroke, in degrees.
pub fn total_turning(pts: &[Point]) -> f64 {
    let l = path_length(pts);
    let p = resample(
        &pts.iter().map(|q| v(*q)).collect::<Vec<_>>(),
        (l / 14.0).max(6.0).min(l / 4.0),
    );
    let mut sum = 0.0;
    for w in p.windows(3) {
        let (a, b) = (sub(w[1], w[0]), sub(w[2], w[1]));
        let c = dot(a, b) / (len(a) * len(b)).max(1e-12);
        sum += c.clamp(-1.0, 1.0).acos().to_degrees();
    }
    sum
}

/// The sharpest turn (degrees) between steps of about `step` along the stroke: small for a
/// smooth curve, large where the pen jerked or a corner is.
pub fn sharpest_turn(pts: &[Point], step: f64) -> f64 {
    let p = resample(&pts.iter().map(|q| v(*q)).collect::<Vec<_>>(), step.max(1.0));
    p.windows(3)
        .map(|w| {
            let (a, b) = (sub(w[1], w[0]), sub(w[2], w[1]));
            let c = dot(a, b) / (len(a) * len(b)).max(1e-12);
            c.clamp(-1.0, 1.0).acos().to_degrees()
        })
        .fold(0.0, f64::max)
}

#[cfg(test)]
mod tests {
    use super::*;
    use nb_ink::dist;

    fn arc(r: f64, from: f64, to: f64, n: usize) -> Vec<Point> {
        (0..=n)
            .map(|i| {
                let t = from + (to - from) * i as f64 / n as f64;
                Point::xy(200.0 + r * t.cos(), 200.0 + r * t.sin())
            })
            .collect()
    }

    /// Largest distance from the fitted polyline's points to the circle of radius r.
    fn radial_err(out: &[Point], r: f64) -> f64 {
        out.iter()
            .map(|p| ((p.x - 200.0).hypot(p.y - 200.0) - r).abs())
            .fold(0.0, f64::max)
    }

    #[test]
    fn arc_stays_a_smooth_arc() {
        let out = fit(&arc(100.0, 0.0, 2.0, 40), false).unwrap();
        assert!(radial_err(&out, 100.0) < 2.5, "err {}", radial_err(&out, 100.0));
        // Dense enough that no piece cuts a visible corner: turn between steps stays small.
        assert!(out.len() > 20);
        assert!(find_corners(&out.iter().map(|p| v(*p)).collect::<Vec<_>>(), 1.0, 200.0, false).is_empty());
    }

    #[test]
    fn jittery_arc_is_smoothed() {
        let pts: Vec<Point> = arc(100.0, 0.0, 2.5, 80)
            .iter()
            .enumerate()
            .map(|(i, p)| Point::xy(p.x + if i % 2 == 0 { 1.2 } else { -1.2 }, p.y))
            .collect();
        let out = fit(&pts, false).unwrap();
        assert!(radial_err(&out, 100.0) < 3.5);
    }

    #[test]
    fn corner_stays_sharp() {
        // A V: two straight legs meeting at (100, 100).
        let mut pts = Vec::new();
        for i in 0..=30 {
            pts.push(Point::xy(i as f64 * 3.0, i as f64 * 3.0));
        }
        for i in 1..=30 {
            pts.push(Point::xy(90.0 + i as f64 * 3.0, 90.0 - i as f64 * 3.0));
        }
        let out = fit(&pts, false).unwrap();
        let near = out
            .iter()
            .map(|p| dist(*p, Point::xy(90.0, 90.0)))
            .fold(f64::MAX, f64::min);
        assert!(near < 3.0, "corner rounded off by {near}");
    }

    #[test]
    fn closed_blob_is_closed_and_smooth() {
        let out = fit(&arc(80.0, 0.0, 2.0 * std::f64::consts::PI, 60), true).unwrap();
        assert!(dist(out[0], *out.last().unwrap()) < 1e-9);
        assert!(radial_err(&out, 80.0) < 3.5);
    }

    #[test]
    fn crossings_are_found() {
        let eight: Vec<Point> = (0..=80)
            .map(|i| {
                let t = 0.3 + i as f64 / 80.0 * 2.0 * std::f64::consts::PI;
                Point::xy(200.0 + 80.0 * t.sin(), 200.0 + 50.0 * (2.0 * t).sin())
            })
            .collect();
        assert!(self_intersects(&eight));
        assert!(!self_intersects(&arc(100.0, 0.0, 3.0, 40)));
    }
}
