// Smooth curve fitting for tidied strokes: a hand-drawn curve becomes a chain of cubic Béziers
// (Schneider's algorithm) that meet smoothly, with real corners kept sharp. The result is a dense
// polyline, so tidying a curve gives a curve and not segments joined end to end.
// Port of core/crates/nb-recog/src/curve.rs: keep the two in step.

import { pathLength } from './ink.js';

const add = (a, b) => [a[0] + b[0], a[1] + b[1]];
const sub = (a, b) => [a[0] - b[0], a[1] - b[1]];
const mul = (a, k) => [a[0] * k, a[1] * k];
const dot = (a, b) => a[0] * b[0] + a[1] * b[1];
const len = (a) => Math.hypot(a[0], a[1]);
const unit = (a) => { const l = len(a); return l < 1e-12 ? [0, 0] : [a[0] / l, a[1] / l]; };
const angleBetween = (u, w) => Math.acos(Math.max(-1, Math.min(1, dot(u, w) / Math.max(len(u) * len(w), 1e-12)))) * 180 / Math.PI;

function evalBez(b, t) {
  const m = 1 - t;
  const c = [m * m * m, 3 * m * m * t, 3 * m * t * t, t * t * t];
  return [c[0] * b[0][0] + c[1] * b[1][0] + c[2] * b[2][0] + c[3] * b[3][0],
          c[0] * b[0][1] + c[1] * b[1][1] + c[2] * b[2][1] + c[3] * b[3][1]];
}
function d1(b, t) {
  const m = 1 - t;
  const q = [sub(b[1], b[0]), sub(b[2], b[1]), sub(b[3], b[2])];
  const c = [3 * m * m, 6 * m * t, 3 * t * t];
  return [c[0] * q[0][0] + c[1] * q[1][0] + c[2] * q[2][0], c[0] * q[0][1] + c[1] * q[1][1] + c[2] * q[2][1]];
}
function d2(b, t) {
  const m = 1 - t;
  const a = add(sub(b[2], mul(b[1], 2)), b[0]);
  const c = add(sub(b[3], mul(b[2], 2)), b[1]);
  return [6 * (m * a[0] + t * c[0]), 6 * (m * a[1] + t * c[1])];
}

function chordParam(p) {
  const u = [0];
  for (let i = 1; i < p.length; i++) u.push(u[i - 1] + len(sub(p[i], p[i - 1])));
  const total = u[u.length - 1];
  return total > 0 ? u.map((x) => x / total) : u;
}

function generate(p, u, t1, t2) {
  const first = p[0], last = p[p.length - 1];
  let c00 = 0, c01 = 0, c11 = 0, x0 = 0, x1 = 0;
  u.forEach((t, i) => {
    const m = 1 - t;
    const b0 = m * m * m, b1 = 3 * m * m * t, b2 = 3 * m * t * t, b3 = t * t * t;
    const a1 = mul(t1, b1), a2 = mul(t2, b2);
    c00 += dot(a1, a1); c01 += dot(a1, a2); c11 += dot(a2, a2);
    const tmp = sub(p[i], add(mul(first, b0 + b1), mul(last, b2 + b3)));
    x0 += dot(a1, tmp); x1 += dot(a2, tmp);
  });
  const seg = len(sub(last, first));
  const det = c00 * c11 - c01 * c01;
  let al = 0, ar = 0;
  if (Math.abs(det) > 1e-12) { al = (x0 * c11 - x1 * c01) / det; ar = (c00 * x1 - c01 * x0) / det; }
  // A degenerate or backwards solution would fold the curve: use the classic third of the chord.
  if (al < 1e-6 * seg || ar < 1e-6 * seg) al = ar = seg / 3;
  return [first, add(first, mul(t1, al)), add(last, mul(t2, ar)), last];
}

function reparam(b, p, u) {
  return p.map((q, i) => {
    const t = u[i];
    const d = sub(evalBez(b, t), q);
    const e1 = d1(b, t), e2 = d2(b, t);
    const den = dot(e1, e1) + dot(d, e2);
    return Math.abs(den) < 1e-12 ? t : Math.max(0, Math.min(1, t - dot(d, e1) / den));
  });
}

function maxError(b, p, u) {
  let worst = 0, at = p.length >> 1;
  for (let i = 1; i < p.length - 1; i++) {
    const d = sub(evalBez(b, u[i]), p[i]);
    const e = dot(d, d);
    if (e >= worst) { worst = e; at = i; }
  }
  return [worst, at];
}

function fitCubic(p, t1, t2, err2, out) {
  if (p.length === 2) {
    const d = len(sub(p[1], p[0])) / 3;
    out.push([p[0], add(p[0], mul(t1, d)), add(p[1], mul(t2, d)), p[1]]);
    return;
  }
  let u = chordParam(p);
  let b = generate(p, u, t1, t2);
  let [e, split] = maxError(b, p, u);
  if (e < err2) { out.push(b); return; }
  if (e < err2 * 16) {
    for (let k = 0; k < 6; k++) {
      u = reparam(b, p, u);
      b = generate(p, u, t1, t2);
      [e, split] = maxError(b, p, u);
      if (e < err2) { out.push(b); return; }
    }
  }
  split = Math.max(1, Math.min(p.length - 2, split));
  const centre = unit(sub(p[split - 1], p[split + 1]));
  fitCubic(p.slice(0, split + 1), t1, centre, err2, out);
  fitCubic(p.slice(split), mul(centre, -1), t2, err2, out);
}

// Points at equal spacing along the polyline (first and last kept).
function resample(pts, step) {
  let total = 0;
  for (let i = 1; i < pts.length; i++) total += len(sub(pts[i], pts[i - 1]));
  const n = Math.max(2, Math.round(total / step));
  const st = total / n;
  const out = [pts[0]];
  let seg = 0, acc = 0;
  for (let k = 1; k < n; k++) {
    const target = k * st;
    while (seg + 1 < pts.length - 1 && acc + len(sub(pts[seg + 1], pts[seg])) < target) {
      acc += len(sub(pts[seg + 1], pts[seg]));
      seg++;
    }
    const l = Math.max(len(sub(pts[seg + 1], pts[seg])), 1e-12);
    const f = Math.max(0, Math.min(1, (target - acc) / l));
    out.push(add(pts[seg], mul(sub(pts[seg + 1], pts[seg]), f)));
  }
  out.push(pts[pts.length - 1]);
  return out;
}

// Light smoothing of a resampled stroke (ends stay put) to take the tremor out before fitting.
function relax(p, closed) {
  const n = p.length;
  for (let pass = 0; pass < 2; pass++) {
    const old = p.slice();
    for (let i = 0; i < n; i++) {
      let a, c;
      if (!closed && (i === 0 || i === n - 1)) continue;
      if (closed && (i === 0 || i === n - 1)) { a = n - 2; c = 1; } else { a = i - 1; c = i + 1; }
      p[i] = add(mul(old[i], 0.5), mul(add(old[a], old[c]), 0.25));
    }
  }
}

// Indices of sharp corners: where the path turns by more than ~50° within a short stretch.
function findCorners(p, step, L, closed) {
  const n = p.length;
  const k = Math.max(2, Math.min(12, Math.round(0.05 * L / step)));
  if (n < 2 * k + 1) return [];
  const turn = (i) => {
    let a, b;
    if (closed) { a = p[(i + n - 1 - (k % (n - 1))) % (n - 1)]; b = p[(i + k) % (n - 1)]; }
    else if (i >= k && i + k < n) { a = p[i - k]; b = p[i + k]; }
    else return 0;
    return angleBetween(sub(p[i], a), sub(b, p[i]));
  };
  const t = p.map((_, i) => turn(i));
  let out = [];
  for (let i = 0; i < n; i++) {
    if (t[i] < 50) continue;
    let top = true;
    for (let j = Math.max(0, i - k); j <= Math.min(n - 1, i + k); j++) if (t[j] > t[i] || (t[j] === t[i] && j < i)) top = false;
    if (top) out.push(i);
  }
  if (!closed) out = out.filter((i) => i > 1 && i + 2 < n);
  return out;
}

// Smooth cubic Béziers fitted to an open or closed stroke, as a dense polyline of [x, y] points.
// Sharp corners stay sharp. Null for a stroke too short to be a curve.
export function fitCurve(points, closed) {
  let raw = [];
  for (const p of points) if (!raw.length || len(sub([p[0], p[1]], raw[raw.length - 1])) > 0.5) raw.push([p[0], p[1]]);
  if (closed) raw.push(raw[0]);
  if (raw.length < 4) return null;
  const L = pathLength(raw);
  const step = Math.max(L / 120, 1.5);
  const p = resample(raw, step);
  if (closed) p[p.length - 1] = p[0];
  relax(p, closed);
  const n = p.length;
  if (n < 6) return null;
  const corners = findCorners(p, step, L, closed);
  const err = Math.max(0.008 * L, 1.2);
  const tanAt = (i, dir) => {
    const k = Math.min(3, n - 1);
    return dir > 0 ? unit(sub(p[Math.min(i + k, n - 1)], p[i])) : unit(sub(p[Math.max(i - k, 0)], p[i]));
  };
  const cuts = [0, ...corners, n - 1];
  const smoothLoop = closed && corners.length === 0;
  const beziers = [];
  for (let c = 0; c + 1 < cuts.length; c++) {
    const piece = p.slice(cuts[c], cuts[c + 1] + 1);
    if (piece.length < 2) continue;
    let t1 = tanAt(cuts[c], 1), t2 = tanAt(cuts[c + 1], -1);
    if (smoothLoop) { t1 = unit(sub(p[1], p[n - 2])); t2 = mul(t1, -1); }
    fitCubic(piece, t1, t2, err * err, beziers);
  }
  const out = [beziers[0][0]];
  for (const b of beziers) {
    const chord = len(sub(b[1], b[0])) + len(sub(b[2], b[1])) + len(sub(b[3], b[2]));
    const m = Math.max(8, Math.min(64, Math.ceil(chord / 4)));
    for (let i = 1; i <= m; i++) out.push(evalBez(b, i / m));
  }
  if (closed) out[out.length - 1] = out[0];
  return out;
}

// Whether a stroke crosses itself (a scribble, a figure 8), not counting neighbours.
export function selfIntersects(pts) {
  const p = resample(pts.map((q) => [q[0], q[1]]), Math.max(pathLength(pts) / 60, 1));
  const o = (a, b, c) => (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
  const cross = (a, b, c, d) => o(a, b, c) * o(a, b, d) < 0 && o(c, d, a) * o(c, d, b) < 0;
  for (let i = 0; i < p.length - 1; i++) for (let j = i + 3; j < p.length - 1; j++) if (cross(p[i], p[i + 1], p[j], p[j + 1])) return true;
  return false;
}

// Total absolute turning along the stroke, in degrees (coarse, so pen tremor does not count).
export function totalTurning(pts) {
  const L = pathLength(pts);
  const p = resample(pts.map((q) => [q[0], q[1]]), Math.min(Math.max(L / 14, 6), L / 4));
  let sum = 0;
  for (let i = 2; i < p.length; i++) sum += angleBetween(sub(p[i - 1], p[i - 2]), sub(p[i], p[i - 1]));
  return sum;
}
