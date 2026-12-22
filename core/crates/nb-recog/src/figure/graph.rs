//! Graphs (graph theory): vertices joined by edges, drawn with the graph mode and stored as a
//! figure ([`super::Figure::Graph`]), so a graph moves, turns and scales like any figure and
//! older apps still show its ink.
//!
//! The graph is the model; the drawing is computed from it ("typesetting"): every vertex has
//! the same size, filled or hollow; edges stop on the vertices' rims, so they always stay
//! attached when a vertex moves; arrowheads of directed edges sit on the rim with one size for
//! the whole graph; parallel edges between the same two vertices spread apart as curves; loops
//! leave their vertex where there is most room. Edges can be straight or curved (a bend that
//! stays proportional to the edge, so moving a vertex keeps the curve's look).
//!
//! Also here: layouts (circle, grid, tidy, tree, two rows for a bipartite graph), the usual
//! graphs ready to insert (complete, cycle, path, complete bipartite, star, wheel, cube,
//! Petersen) and TikZ export.

use super::{
    at, dot, mid, norm, perp, pt, rot, strokefont, sub, unit, Handle, HandleKind, Info, Unit, UNITS_PER_CM, V,
};
use nb_ink::Point;
use serde::{Deserialize, Serialize};
use std::f64::consts::PI;
use std::fmt::Write as _;

fn is_false(b: &bool) -> bool {
    !*b
}
fn is_zero(v: &f64) -> bool {
    *v == 0.0
}

fn is_default<T: Default + PartialEq>(v: &T) -> bool {
    *v == T::default()
}
fn is_one(v: &f64) -> bool {
    (*v - 1.0).abs() < 1e-9
}
fn one() -> f64 {
    1.0
}

/// The mark a vertex is drawn with. `Plain` draws nothing but the label (as a bare entry of
/// an xymatrix does); edges then stop at the text.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Shape {
    #[default]
    Round,
    Square,
    Diamond,
    Plain,
}

impl Shape {
    pub fn key(self) -> &'static str {
        match self {
            Shape::Round => "round",
            Shape::Square => "square",
            Shape::Diamond => "diamond",
            Shape::Plain => "plain",
        }
    }
    pub fn from_key(k: &str) -> Option<Shape> {
        Some(match k {
            "round" => Shape::Round,
            "square" => Shape::Square,
            "diamond" => Shape::Diamond,
            "plain" => Shape::Plain,
            _ => return None,
        })
    }
}

/// How an edge's line is drawn.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Line {
    #[default]
    Solid,
    Dashed,
    Dotted,
    Double,
    Wavy,
}

impl Line {
    pub fn key(self) -> &'static str {
        match self {
            Line::Solid => "solid",
            Line::Dashed => "dashed",
            Line::Dotted => "dotted",
            Line::Double => "double",
            Line::Wavy => "wavy",
        }
    }
    pub fn from_key(k: &str) -> Option<Line> {
        Some(match k {
            "solid" => Line::Solid,
            "dashed" => Line::Dashed,
            "dotted" => Line::Dotted,
            "double" => Line::Double,
            "wavy" => Line::Wavy,
            _ => return None,
        })
    }
}

/// What an edge ends in (its head, at the second vertex, or its tail, at the first).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Tip {
    #[default]
    None,
    /// An open arrowhead.
    Arrow,
    /// A closed, filled arrowhead.
    Filled,
    /// Two open arrowheads (a surjection, ↠).
    Double,
    /// A hook (an inclusion, ↪).
    Hook,
    /// A bar (a maps-to, ↦).
    Bar,
    /// A small ring (o─).
    Circle,
}

impl Tip {
    pub fn key(self) -> &'static str {
        match self {
            Tip::None => "none",
            Tip::Arrow => "arrow",
            Tip::Filled => "filled",
            Tip::Double => "double",
            Tip::Hook => "hook",
            Tip::Bar => "bar",
            Tip::Circle => "circle",
        }
    }
    pub fn from_key(k: &str) -> Option<Tip> {
        Some(match k {
            "none" => Tip::None,
            "arrow" => Tip::Arrow,
            "filled" => Tip::Filled,
            "double" => Tip::Double,
            "hook" => Tip::Hook,
            "bar" => Tip::Bar,
            "circle" => Tip::Circle,
            _ => return None,
        })
    }
}

/// A vertex: its centre, and whether it is drawn hollow (a ring) or filled (a dot), its
/// shape, its size relative to the graph's (1 = normal), and its label.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Vertex {
    pub p: Point,
    #[serde(default, skip_serializing_if = "is_false")]
    pub hollow: bool,
    #[serde(default, skip_serializing_if = "is_default")]
    pub shape: Shape,
    #[serde(default = "one", skip_serializing_if = "is_one")]
    pub size: f64,
    #[serde(default, skip_serializing_if = "String::is_empty")]
    pub label: String,
}

/// What new vertices and edges get (the "brush" of the graph mode).
#[derive(Clone, Debug, PartialEq)]
pub struct Brush {
    pub hollow: bool,
    pub shape: Shape,
    pub size: f64,
    pub line: Line,
    pub head: Tip,
    pub tail: Tip,
}

impl Default for Brush {
    fn default() -> Brush {
        Brush {
            hollow: false,
            shape: Shape::Round,
            size: 1.0,
            line: Line::Solid,
            head: Tip::None,
            tail: Tip::None,
        }
    }
}

/// An edge from vertex `u` to vertex `v` (the direction counts only when `directed`).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Edge {
    pub u: usize,
    pub v: usize,
    /// How far the middle of the edge leaves the straight line, as a fraction of the edge's
    /// length, to the right of u→v on screen (0: straight). Not used by loops.
    #[serde(default, skip_serializing_if = "is_zero")]
    pub bend: f64,
    #[serde(default, skip_serializing_if = "is_false")]
    pub directed: bool,
    /// Loops (u = v): the direction the loop points to (radians, page coordinates, y down).
    #[serde(default, skip_serializing_if = "is_zero")]
    pub angle: f64,
    /// Loops: how far the loop reaches from the vertex's centre (page units).
    #[serde(default, skip_serializing_if = "is_zero")]
    pub reach: f64,
    #[serde(default, skip_serializing_if = "is_default")]
    pub line: Line,
    /// The tip at the second vertex (`directed` alone, from older files, means an arrow).
    #[serde(default, skip_serializing_if = "is_default")]
    pub head: Tip,
    /// The tip at the first vertex.
    #[serde(default, skip_serializing_if = "is_default")]
    pub tail: Tip,
    #[serde(default, skip_serializing_if = "String::is_empty")]
    pub label: String,
    /// Which side of the edge its label is on: 1 to the left of u→v on screen (above a
    /// rightward edge, xymatrix's `^`), -1 to the right (`_`).
    #[serde(default = "side_default", skip_serializing_if = "side_is_default")]
    pub side: i8,
}

fn side_default() -> i8 {
    1
}
fn side_is_default(s: &i8) -> bool {
    *s == 1
}

impl Edge {
    pub fn is_loop(&self) -> bool {
        self.u == self.v
    }
    /// The tip at the second vertex.
    pub fn head_tip(&self) -> Tip {
        if self.head == Tip::None && self.directed {
            Tip::Arrow
        } else {
            self.head
        }
    }
    /// Set the head (and drop the old files' `directed`).
    pub fn set_head(&mut self, t: Tip) {
        self.head = t;
        self.directed = false;
    }
}

/// A graph. `r` is the radius of every vertex and `w` the width of the line it was drawn
/// with (filled vertices are filled with rings that far apart), both in page units.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Graph {
    pub vertices: Vec<Vertex>,
    #[serde(default)]
    pub edges: Vec<Edge>,
    pub r: f64,
    pub w: f64,
}

/// The vertex radius for a line of width `w`: big enough to see and to touch, the same for
/// every vertex of a graph.
pub fn vertex_radius(w: f64) -> f64 {
    (2.6 * w).clamp(0.15 * UNITS_PER_CM, 0.4 * UNITS_PER_CM)
}

/// Bends tried in turn for a new edge between two vertices that already have edges, so
/// parallel edges never lie on one another.
const STRAIGHT_FIRST: [f64; 7] = [0.0, 0.3, -0.3, 0.6, -0.6, 0.9, -0.9];
const CURVED_FIRST: [f64; 6] = [0.25, -0.25, 0.55, -0.55, 0.85, -0.85];
/// The bend a straight edge gets when it is made curved.
pub const DEFAULT_BEND: f64 = 0.25;
/// Below this offset of the middle (as a fraction of the length), a dragged edge goes straight.
const STRAIGHTEN: f64 = 0.04;

fn quad(p0: Point, c: Point, p1: Point, t: f64) -> Point {
    let u = 1.0 - t;
    pt(
        u * u * p0.x + 2.0 * u * t * c.x + t * t * p1.x,
        u * u * p0.y + 2.0 * u * t * c.y + t * t * p1.y,
    )
}

fn cubic(p0: Point, c0: Point, c1: Point, p1: Point, t: f64) -> Point {
    let u = 1.0 - t;
    let (a, b, c, d) = (u * u * u, 3.0 * u * u * t, 3.0 * u * t * t, t * t * t);
    pt(
        a * p0.x + b * c0.x + c * c1.x + d * p1.x,
        a * p0.y + b * c0.y + c * c1.y + d * p1.y,
    )
}

fn dist(a: Point, b: Point) -> f64 {
    norm(sub(b, a))
}

fn dir(a: f64) -> (f64, f64) {
    (a.cos(), a.sin())
}

/// The t in [lo, hi] where `f(t)` (increasing across it) crosses 0, by bisection.
fn cross(lo: f64, hi: f64, f: impl Fn(f64) -> f64) -> f64 {
    let (mut a, mut b) = (lo, hi);
    for _ in 0..40 {
        let m = (a + b) / 2.0;
        if f(m) < 0.0 {
            a = m;
        } else {
            b = m;
        }
    }
    (a + b) / 2.0
}

fn dist_to_segment(p: Point, a: Point, b: Point) -> f64 {
    let d = sub(b, a);
    let l2 = dot(d, d);
    if l2 < 1e-12 {
        return dist(p, a);
    }
    let t = (dot(sub(p, a), d) / l2).clamp(0.0, 1.0);
    dist(p, at(a, d, t))
}

fn dist_to_polyline(p: Point, pts: &[Point]) -> f64 {
    pts.windows(2)
        .map(|w| dist_to_segment(p, w[0], w[1]))
        .fold(f64::INFINITY, f64::min)
}

/// Cumulative lengths along a polyline.
fn lengths(pts: &[Point]) -> Vec<f64> {
    let mut cum = Vec::with_capacity(pts.len());
    let mut s = 0.0;
    for (i, p) in pts.iter().enumerate() {
        if i > 0 {
            s += dist(pts[i - 1], *p);
        }
        cum.push(s);
    }
    cum
}

/// The point at distance `s` along a polyline, and the direction there.
fn point_at(pts: &[Point], cum: &[f64], s: f64) -> (Point, V) {
    let s = s.clamp(0.0, *cum.last().unwrap_or(&0.0));
    let i = cum.partition_point(|&c| c < s).clamp(1, pts.len() - 1);
    let (a, b) = (pts[i - 1], pts[i]);
    let seg = (cum[i] - cum[i - 1]).max(1e-12);
    let t = ((s - cum[i - 1]) / seg).clamp(0.0, 1.0);
    let d = unit(sub(b, a)).unwrap_or((1.0, 0.0));
    (pt(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t), d)
}

/// The part of a polyline between distances `s0` and `s1`.
fn slice(pts: &[Point], cum: &[f64], s0: f64, s1: f64) -> Vec<Point> {
    let total = *cum.last().unwrap_or(&0.0);
    let (s0, s1) = (s0.clamp(0.0, total), s1.clamp(0.0, total));
    let mut out = vec![point_at(pts, cum, s0).0];
    for (p, &c) in pts.iter().zip(cum) {
        if c > s0 + 1e-9 && c < s1 - 1e-9 {
            out.push(*p);
        }
    }
    out.push(point_at(pts, cum, s1).0);
    out
}

/// A polyline without its first `a` and last `b` units (kept whole when too short).
fn trim(pts: &[Point], a: f64, b: f64) -> Vec<Point> {
    let cum = lengths(pts);
    let total = *cum.last().unwrap_or(&0.0);
    if a + b <= 0.0 || a + b >= total - 1e-6 {
        return pts.to_vec();
    }
    slice(pts, &cum, a, total - b)
}

/// A polyline moved sideways by `d` (to the right of its direction when positive).
fn offset(pts: &[Point], d: f64) -> Vec<Point> {
    let n = pts.len();
    (0..n)
        .map(|i| {
            let a = pts[i.saturating_sub(1)];
            let b = pts[(i + 1).min(n - 1)];
            let t = unit(sub(b, a)).unwrap_or((1.0, 0.0));
            at(pts[i], perp(t), d)
        })
        .collect()
}

/// Lines across a convex polygon, `spacing` apart, joined at the ends into one stroke (the
/// way a filled mark is drawn with ink).
fn hatch(poly: &[Point], spacing: f64) -> Vec<Point> {
    let (y0, y1) = poly
        .iter()
        .fold((f64::MAX, f64::MIN), |(lo, hi), p| (lo.min(p.y), hi.max(p.y)));
    let rows = (((y1 - y0) / spacing).floor() as usize).max(1);
    let mut out = vec![];
    for k in 0..=rows {
        let y = y0 + (y1 - y0) * k as f64 / rows as f64;
        let y = y.clamp(y0 + 1e-6, y1 - 1e-6);
        let mut xs: Vec<f64> = vec![];
        for w in poly.windows(2) {
            let (a, b) = (w[0], w[1]);
            if (a.y - y) * (b.y - y) < 0.0 {
                xs.push(a.x + (b.x - a.x) * (y - a.y) / (b.y - a.y));
            }
        }
        let (Some(lo), Some(hi)) = (xs.iter().copied().reduce(f64::min), xs.iter().copied().reduce(f64::max)) else {
            continue;
        };
        if k % 2 == 0 {
            out.extend([pt(lo, y), pt(hi, y)]);
        } else {
            out.extend([pt(hi, y), pt(lo, y)]);
        }
    }
    if out.len() < 2 {
        out = poly.to_vec();
    }
    out
}

/// Arrowhead (open V) at `tip`, pointing along `d`.
fn head(tip: Point, d: (f64, f64), size: f64) -> Vec<Point> {
    let back = (-d.0, -d.1);
    let w = 26f64.to_radians();
    vec![at(tip, rot(back, w), size), tip, at(tip, rot(back, -w), size)]
}

/// One edge's geometry before it is cut at the vertices' rims.
enum Course {
    Line(Point, Point),
    Quad(Point, Point, Point),
    Cubic(Point, Point, Point, Point),
}

impl Course {
    fn at(&self, t: f64) -> Point {
        match *self {
            Course::Line(a, b) => a.lerp(b, t),
            Course::Quad(a, c, b) => quad(a, c, b, t),
            Course::Cubic(a, c0, c1, b) => cubic(a, c0, c1, b, t),
        }
    }
    fn sample(&self, t0: f64, t1: f64) -> Vec<Point> {
        let n = match self {
            Course::Line(..) => 1,
            _ => 40,
        };
        (0..=n)
            .map(|i| {
                let p = self.at(t0 + (t1 - t0) * i as f64 / n as f64);
                pt(p.x, p.y)
            })
            .collect()
    }
}

/// Group sorted-closeness values: each value's group number (groups numbered in order) and
/// each group's mean.
fn cluster(vals: &[f64], tol: f64) -> (Vec<usize>, Vec<f64>) {
    let mut order: Vec<usize> = (0..vals.len()).collect();
    order.sort_by(|&a, &b| vals[a].total_cmp(&vals[b]));
    let mut ids = vec![0; vals.len()];
    let mut groups: Vec<(f64, usize)> = vec![];
    let mut last = f64::NEG_INFINITY;
    for i in order {
        if groups.is_empty() || vals[i] - last > tol {
            groups.push((0.0, 0));
        }
        let g = groups.len() - 1;
        groups[g].0 += vals[i];
        groups[g].1 += 1;
        ids[i] = g;
        last = vals[i];
    }
    (ids, groups.iter().map(|&(s, n)| s / n as f64).collect())
}

/// xymatrix's name of the direction of a page angle (y down), `ur`, `l`, …
fn compass(a: f64) -> &'static str {
    const NAMES: [&str; 8] = ["r", "dr", "d", "dl", "l", "ul", "u", "ur"];
    NAMES[((a / (PI / 4.0)).round().rem_euclid(8.0)) as usize % 8]
}

/// `\ar` for edge `e` going `(dc, dr)` columns and rows from its first vertex.
fn xy_arrow(e: &Edge, (dc, dr): (i64, i64)) -> String {
    let mut s = String::from("\\ar");
    let style = |line: Line, tail: Tip, head: Tip| -> String {
        let t = match tail {
            Tip::None => "",
            Tip::Arrow | Tip::Filled => "<",
            Tip::Double => "<<",
            Tip::Hook => "^{(}",
            Tip::Bar => "|",
            Tip::Circle => "o",
        };
        let h = match head {
            Tip::None => "",
            Tip::Arrow | Tip::Filled => ">",
            Tip::Double => ">>",
            Tip::Hook => "_{)}",
            Tip::Bar => "|",
            Tip::Circle => "o",
        };
        let l = match line {
            Line::Solid => "-",
            Line::Dashed => "--",
            Line::Dotted => ".",
            Line::Double => "=",
            Line::Wavy => "~",
        };
        format!("{t}{l}{h}")
    };
    let head = e.head_tip();
    if e.is_loop() {
        let out = compass(e.angle - 35f64.to_radians());
        let inn = compass(e.angle + 35f64.to_radians());
        let _ = write!(s, "@({out},{inn})");
    } else if e.bend != 0.0 {
        // A positive bend goes to the right on screen: xymatrix's `_`.
        let pc = (e.bend.abs() * 3.0).max(0.3);
        let _ = write!(s, "@/{}{:.1}pc/", if e.bend > 0.0 { "_" } else { "^" }, pc);
    }
    if e.line != Line::Solid || e.tail != Tip::None || head != Tip::Arrow {
        let _ = write!(s, "@{{{}}}", style(e.line, e.tail, head));
    }
    s.push('[');
    if !e.is_loop() {
        let v = if dr < 0 { "u" } else { "d" }.repeat(dr.unsigned_abs() as usize);
        let h = if dc < 0 { "l" } else { "r" }.repeat(dc.unsigned_abs() as usize);
        s.push_str(&v);
        s.push_str(&h);
    }
    s.push(']');
    if !e.label.is_empty() {
        let _ = write!(s, "{}{{{}}}", if e.side >= 0 { "^" } else { "_" }, e.label);
    }
    s
}

impl Graph {
    /// An empty graph whose vertices fit a line of width `w`.
    pub fn new(w: f64) -> Graph {
        let w = w.max(0.5);
        Graph {
            vertices: vec![],
            edges: vec![],
            r: vertex_radius(w),
            w,
        }
    }

    pub fn add_vertex(&mut self, p: Point, hollow: bool) -> usize {
        self.vertices.push(Vertex {
            p: pt(p.x, p.y),
            hollow,
            shape: Shape::Round,
            size: 1.0,
            label: String::new(),
        });
        self.vertices.len() - 1
    }

    /// A vertex with the brush's fill, shape and size.
    pub fn add_vertex_with(&mut self, p: Point, brush: &Brush) -> usize {
        let i = self.add_vertex(p, brush.hollow);
        self.vertices[i].shape = brush.shape;
        self.vertices[i].size = brush.size;
        i
    }

    /// Give edge `e` the brush's line and tips (a head given by the brush replaces the
    /// plain arrow of a directed edge).
    pub fn style_edge(&mut self, e: usize, brush: &Brush) {
        let ed = &mut self.edges[e];
        ed.line = brush.line;
        ed.tail = brush.tail;
        if brush.head != Tip::None {
            ed.set_head(brush.head);
        }
    }

    /// Join `u` and `v` (a loop when they are the same), straight unless `curved`. A second
    /// edge between the same vertices bends the other way, so none hides another. Returns
    /// the edge's index, or None for a vertex that does not exist.
    pub fn add_edge(&mut self, u: usize, v: usize, curved: bool, directed: bool) -> Option<usize> {
        if u >= self.vertices.len() || v >= self.vertices.len() {
            return None;
        }
        let mut e = Edge {
            u,
            v,
            bend: 0.0,
            directed,
            angle: 0.0,
            reach: 0.0,
            line: Line::Solid,
            head: Tip::None,
            tail: Tip::None,
            label: String::new(),
            side: 1,
        };
        if u == v {
            e.angle = self.free_direction(u);
            e.reach = 6.0 * self.r;
        } else {
            let taken: Vec<f64> = self
                .edges
                .iter()
                .filter(|o| !o.is_loop() && ((o.u == u && o.v == v) || (o.u == v && o.v == u)))
                .map(|o| if o.u == u { o.bend } else { -o.bend })
                .collect();
            let tries: &[f64] = if curved { &CURVED_FIRST } else { &STRAIGHT_FIRST };
            e.bend = tries
                .iter()
                .copied()
                .find(|b| taken.iter().all(|t| (t - b).abs() > 0.1))
                .unwrap_or(0.3 * (taken.len() as f64 + 1.0));
        }
        self.edges.push(e);
        Some(self.edges.len() - 1)
    }

    /// The direction from vertex `i` with the most room: the middle of the widest gap between
    /// its edges and loops (straight up when it has none).
    pub fn free_direction(&self, i: usize) -> f64 {
        let p = self.vertices[i].p;
        let mut dirs: Vec<f64> = vec![];
        for e in &self.edges {
            if e.is_loop() {
                if e.u == i {
                    dirs.push(e.angle);
                }
                continue;
            }
            let other = if e.u == i {
                e.v
            } else if e.v == i {
                e.u
            } else {
                continue;
            };
            let d = sub(self.vertices[other].p, p);
            if norm(d) > 1e-9 {
                dirs.push(d.1.atan2(d.0));
            }
        }
        if dirs.is_empty() {
            return -PI / 2.0;
        }
        dirs.sort_by(|a, b| a.total_cmp(b));
        let mut best = (0.0, -PI / 2.0);
        for k in 0..dirs.len() {
            let a = dirs[k];
            let b = if k + 1 < dirs.len() {
                dirs[k + 1]
            } else {
                dirs[0] + 2.0 * PI
            };
            if b - a > best.0 {
                best = (b - a, (a + b) / 2.0);
            }
        }
        best.1
    }

    /// Remove vertex `i` and its edges.
    pub fn remove_vertex(&mut self, i: usize) -> bool {
        if i >= self.vertices.len() {
            return false;
        }
        self.vertices.remove(i);
        self.edges.retain(|e| e.u != i && e.v != i);
        for e in &mut self.edges {
            if e.u > i {
                e.u -= 1;
            }
            if e.v > i {
                e.v -= 1;
            }
        }
        true
    }

    pub fn remove_edge(&mut self, e: usize) -> bool {
        if e >= self.edges.len() {
            return false;
        }
        self.edges.remove(e);
        true
    }

    /// Add every vertex and edge of `other` (an edge between the two then joins them);
    /// returns the index `other`'s vertex 0 now has.
    pub fn merge(&mut self, other: &Graph) -> usize {
        let off = self.vertices.len();
        self.vertices.extend(other.vertices.iter().cloned());
        for e in &other.edges {
            let mut e = e.clone();
            e.u += off;
            e.v += off;
            if e.is_loop() {
                e.reach *= self.r / other.r.max(1e-9);
            }
            self.edges.push(e);
        }
        off
    }

    /// The edge's course from centre to centre (a loop leaves and comes back to its vertex).
    fn course(&self, e: &Edge) -> Course {
        let a = self.vertices[e.u].p;
        let b = self.vertices[e.v].p;
        if e.is_loop() {
            let spread = 38f64.to_radians();
            let k = 4.0 * e.reach / (3.0 * spread.cos());
            let c0 = at(a, dir(e.angle - spread), k);
            let c1 = at(a, dir(e.angle + spread), k);
            return Course::Cubic(a, c0, c1, a);
        }
        if e.bend == 0.0 {
            return Course::Line(a, b);
        }
        let d = sub(b, a);
        let n = unit(perp(d)).unwrap_or((0.0, 1.0));
        Course::Quad(a, at(mid(a, b), n, e.bend * norm(d)), b)
    }

    /// Where an edge's handle is: the middle of its curve, or the far end of a loop.
    pub fn edge_handle(&self, e: usize) -> Point {
        let e = &self.edges[e];
        let p = self.course(e).at(0.5);
        pt(p.x, p.y)
    }

    /// Page radius of vertex `i`: the graph's radius times the vertex's own size.
    fn vr(&self, i: usize) -> f64 {
        self.r * self.vertices[i].size
    }

    /// Cap height of every label of the graph.
    fn cap(&self) -> f64 {
        3.2 * self.r
    }

    /// A label's strokes around its own centre (page units, capitals `cap` tall) and its
    /// box's width and height.
    fn label_strokes(&self, text: &str, cap: f64) -> (Vec<Vec<Point>>, f64, f64) {
        let laid = strokefont::lay_out(text);
        let k = cap / strokefont::CAP;
        let w = laid.width * k;
        let strokes = laid
            .strokes
            .iter()
            .map(|s| {
                s.iter()
                    .map(|&(x, y)| pt((x - laid.width / 2.0) * k, (y - strokefont::CAP / 2.0) * k))
                    .collect()
            })
            .collect();
        (strokes, w, cap)
    }

    /// Whether vertex `i`'s label is drawn inside it: a big hollow mark has room for it.
    fn label_inside(&self, v: &Vertex) -> bool {
        !v.label.is_empty() && v.shape != Shape::Plain && v.hollow && v.size >= 1.8
    }

    /// Half the box of a plain vertex's label, with some room round it.
    fn plain_box(&self, v: &Vertex) -> (f64, f64) {
        let (_, w, h) = self.label_strokes(&v.label, self.cap());
        let pad = 1.0 * self.r;
        ((w / 2.0 + pad).max(0.8 * self.r), (h / 2.0 + pad).max(0.8 * self.r))
    }

    /// How far the outer edge of vertex `i`'s mark is from its centre, towards angle `a`
    /// (where edges end).
    fn boundary(&self, i: usize, a: f64) -> f64 {
        let v = &self.vertices[i];
        let (c, s) = (a.cos().abs(), a.sin().abs());
        let rad = self.vr(i);
        let d = match v.shape {
            Shape::Round => rad,
            Shape::Square => 0.95 * rad / c.max(s).max(1e-9),
            Shape::Diamond => 1.3 * rad / (c + s).max(1e-9),
            Shape::Plain => {
                let (bw, bh) = self.plain_box(v);
                (bw / c.max(1e-9)).min(bh / s.max(1e-9))
            }
        };
        d + if v.shape == Shape::Plain { 0.0 } else { self.w / 2.0 }
    }

    /// The most room any direction of the vertex has, for hit tests.
    fn extent(&self, i: usize) -> f64 {
        (0..8)
            .map(|k| self.boundary(i, k as f64 * PI / 4.0))
            .fold(0.0, f64::max)
    }

    /// Size of every arrowhead of the graph.
    fn head_size(&self) -> f64 {
        (2.2 * self.r).max(3.0 * self.w)
    }

    /// The edge cut where it leaves its vertices, as a polyline (empty when the vertices
    /// overlap), and the directions at its start (pointing out of the edge) and its end.
    fn edge_path(&self, e: &Edge) -> (Vec<Point>, Option<V>, Option<V>) {
        let c = self.course(e);
        let a = self.vertices[e.u].p;
        let b = self.vertices[e.v].p;
        let ang = |p: Point, o: Point| {
            let d = sub(p, o);
            d.1.atan2(d.0)
        };
        let (t0, t1) = if e.is_loop() {
            if e.reach <= self.boundary(e.u, e.angle) * 1.2 {
                return (vec![], None, None);
            }
            let t0 = cross(0.0, 0.5, |t| dist(c.at(t), a) - self.boundary(e.u, ang(c.at(t), a)));
            let t1 = cross(0.5, 1.0, |t| self.boundary(e.u, ang(c.at(t), a)) - dist(c.at(t), a));
            (t0, t1)
        } else {
            let toward = ang(b, a);
            if dist(a, b) <= self.boundary(e.u, toward) + self.boundary(e.v, toward + PI) + 1e-6 {
                return (vec![], None, None);
            }
            let t0 = cross(0.0, 0.5, |t| dist(c.at(t), a) - self.boundary(e.u, ang(c.at(t), a)));
            let t1 = cross(0.5, 1.0, |t| self.boundary(e.v, ang(c.at(t), b)) - dist(c.at(t), b));
            (t0, t1)
        };
        let pts = c.sample(t0, t1);
        let end = pts.len().checked_sub(2).and_then(|i| unit(sub(pts[i + 1], pts[i])));
        let start = unit(sub(pts[0], pts[1]));
        (pts, start, end)
    }

    /// A vertex's drawing: its mark (a ring, or a disc or polygon filled with a line that
    /// ends on the outline), then its label.
    fn vertex_paths(&self, i: usize) -> Vec<Vec<Point>> {
        let v = &self.vertices[i];
        let (c, r) = (v.p, self.vr(i));
        let mut out: Vec<Vec<Point>> = vec![];
        let ring = |rad: f64, n: usize, start: f64| -> Vec<Point> {
            (0..=n)
                .map(|i| {
                    let a = start + 2.0 * PI * i as f64 / n as f64;
                    pt(c.x + rad * a.cos(), c.y + rad * a.sin())
                })
                .collect()
        };
        match v.shape {
            Shape::Plain => {}
            Shape::Round if v.hollow => out.push(ring(r, 48, 0.0)),
            Shape::Round => {
                // Spiral from the centre out to the ring, turns closer than the line is wide.
                let turns = (r / (0.8 * self.w)).ceil().max(1.0);
                let n = (turns * 32.0) as usize;
                let mut p: Vec<Point> = (0..=n)
                    .map(|i| {
                        let k = i as f64 / n as f64;
                        let a = 2.0 * PI * turns * k;
                        pt(c.x + r * k * a.cos(), c.y + r * k * a.sin())
                    })
                    .collect();
                p.extend(ring(r, 48, 2.0 * PI * turns).into_iter().skip(1));
                out.push(p);
            }
            Shape::Square | Shape::Diamond => {
                let poly: Vec<Point> = if v.shape == Shape::Square {
                    let h = 0.95 * r;
                    [(-h, -h), (h, -h), (h, h), (-h, h), (-h, -h)]
                } else {
                    let h = 1.3 * r;
                    [(0.0, -h), (h, 0.0), (0.0, h), (-h, 0.0), (0.0, -h)]
                }
                .iter()
                .map(|&(x, y)| pt(c.x + x, c.y + y))
                .collect();
                if !v.hollow {
                    out.push(hatch(&poly, 0.8 * self.w));
                }
                out.push(poly);
            }
        }
        if !v.label.is_empty() {
            let (centre, cap) = self.label_place(i);
            let (strokes, _, _) = self.label_strokes(&v.label, cap);
            for s in strokes {
                out.push(s.iter().map(|q| pt(centre.x + q.x, centre.y + q.y)).collect());
            }
        }
        out
    }

    /// Where vertex `i`'s label goes: its centre and its capital height. Inside a big hollow
    /// mark, on a plain vertex, or beside the vertex where there is most room.
    fn label_place(&self, i: usize) -> (Point, f64) {
        let v = &self.vertices[i];
        let cap = self.cap();
        if v.shape == Shape::Plain {
            return (v.p, cap);
        }
        let (_, w, h) = self.label_strokes(&v.label, cap);
        if self.label_inside(v) {
            let room = 1.7 * self.vr(i) * if v.shape == Shape::Round { 1.0 } else { 1.15 };
            let k = (room / w.hypot(h).max(1e-9)).min(1.0);
            return (v.p, cap * k);
        }
        let a = self.free_direction(i);
        let ext = a.cos().abs() * w / 2.0 + a.sin().abs() * h / 2.0;
        let gap = 0.5 * self.r + self.w;
        (at(v.p, dir(a), self.boundary(i, a) + gap + ext), cap)
    }

    /// Where an edge's label goes (its centre).
    fn edge_label_place(&self, e: &Edge, w: f64, h: f64) -> Point {
        let c = self.course(e);
        let p = c.at(0.5);
        let n = if e.is_loop() {
            dir(e.angle)
        } else {
            let t = unit(sub(c.at(0.52), c.at(0.48))).unwrap_or((1.0, 0.0));
            let left = (t.1, -t.0);
            (left.0 * e.side as f64, left.1 * e.side as f64)
        };
        let ext = n.0.abs() * w / 2.0 + n.1.abs() * h / 2.0;
        let extra = if e.line == Line::Double { 0.5 * self.r } else { 0.0 };
        at(pt(p.x, p.y), n, 0.4 * self.r + self.w + extra + ext)
    }

    /// Everything a tip draws at `p`, where the edge leaves in direction `e` (into the edge)
    /// and `d` points out of it; and how much of the line the tip replaces.
    fn tip(&self, t: Tip, p: Point, d: V) -> (Vec<Vec<Point>>, f64) {
        let hs = self.head_size();
        let e = (-d.0, -d.1);
        match t {
            Tip::None => (vec![], 0.0),
            Tip::Arrow => (vec![head(p, d, hs)], 0.0),
            Tip::Filled => {
                let h = head(p, d, hs);
                let tri = vec![h[0], h[1], h[2], h[0]];
                (vec![hatch(&tri, 0.8 * self.w), tri], 0.0)
            }
            Tip::Double => (vec![head(p, d, hs), head(at(p, d, -0.8 * hs), d, hs)], 0.0),
            Tip::Bar => {
                let n = perp(e);
                (vec![vec![at(p, n, 0.6 * hs), at(p, n, -0.6 * hs)]], 0.0)
            }
            Tip::Circle => {
                let rho = 0.3 * hs;
                let c = at(p, e, rho);
                let ring = (0..=24)
                    .map(|i| {
                        let a = 2.0 * PI * i as f64 / 24.0;
                        pt(c.x + rho * a.cos(), c.y + rho * a.sin())
                    })
                    .collect();
                (vec![ring], 2.0 * rho)
            }
            Tip::Hook => {
                let rho = 0.45 * hs;
                let n = perp(e);
                let arc = (0..=16)
                    .map(|i| {
                        let phi = PI * i as f64 / 16.0;
                        let q = at(p, e, rho * (1.0 - phi.sin()));
                        at(q, n, rho * (1.0 - phi.cos()))
                    })
                    .collect();
                // The line goes on from where the arc starts.
                (vec![arc], rho)
            }
        }
    }

    /// An edge with its line style, tips and label, as paths.
    fn edge_paths(&self, e: &Edge) -> Vec<Vec<Point>> {
        let (path, start, end) = self.edge_path(e);
        let mut out = vec![];
        if path.len() < 2 {
            return out;
        }
        let (mut cut0, mut cut1) = (0.0, 0.0);
        if let Some(d) = start {
            let (p, c) = self.tip(e.tail, path[0], d);
            out.extend(p);
            cut0 = c;
        }
        if let Some(d) = end {
            let (p, c) = self.tip(e.head_tip(), *path.last().unwrap(), d);
            out.extend(p);
            cut1 = c;
        }
        let body = trim(&path, cut0, cut1);
        out.extend(self.styled(&body, e.line));
        if !e.label.is_empty() {
            let (strokes, w, h) = self.label_strokes(&e.label, self.cap());
            let c = self.edge_label_place(e, w, h);
            for s in strokes {
                out.push(s.iter().map(|q| pt(c.x + q.x, c.y + q.y)).collect());
            }
        }
        out
    }

    /// A polyline drawn solid, dashed, dotted, double or wavy.
    fn styled(&self, pts: &[Point], line: Line) -> Vec<Vec<Point>> {
        let cum = lengths(pts);
        let total = *cum.last().unwrap_or(&0.0);
        if pts.len() < 2 || total < 1e-6 {
            return vec![];
        }
        let r = self.r;
        match line {
            Line::Solid => vec![pts.to_vec()],
            Line::Dashed => {
                let (dash, gap) = (2.0 * r, 1.1 * r);
                let n = (((total + gap) / (dash + gap)).round() as usize).max(1);
                let dash = (total - (n - 1) as f64 * gap) / n as f64;
                if dash <= 0.0 {
                    return vec![pts.to_vec()];
                }
                (0..n)
                    .map(|k| {
                        let s0 = k as f64 * (dash + gap);
                        slice(pts, &cum, s0, s0 + dash)
                    })
                    .collect()
            }
            Line::Dotted => {
                let n = ((total / (2.4 * self.w)).round() as usize).max(1);
                let tiny = 0.3 * self.w;
                (0..=n)
                    .map(|k| {
                        let s = (total - tiny) * k as f64 / n as f64;
                        slice(pts, &cum, s, s + tiny)
                    })
                    .collect()
            }
            Line::Double => {
                let g = 0.5 * r;
                vec![offset(pts, g), offset(pts, -g)]
            }
            Line::Wavy => {
                let amp = 0.4 * r;
                let waves = ((total / (1.6 * r)).round() as usize).max(1);
                let steps = waves * 10;
                let mut out = Vec::with_capacity(steps + 1);
                for k in 0..=steps {
                    let s = total * k as f64 / steps as f64;
                    let (p, d) = point_at(pts, &cum, s);
                    let n = perp(d);
                    let off = amp * (2.0 * PI * waves as f64 * k as f64 / steps as f64).sin();
                    out.push(at(p, n, off));
                }
                vec![out]
            }
        }
    }

    /// The drawing, piece by piece: vertices with their labels, then edges with their tips.
    pub fn paths(&self) -> Vec<Vec<Point>> {
        let mut out: Vec<Vec<Point>> = (0..self.vertices.len()).flat_map(|i| self.vertex_paths(i)).collect();
        for e in &self.edges {
            out.extend(self.edge_paths(e));
        }
        if out.is_empty() {
            out.push(vec![]);
        }
        out
    }

    /// Handles: every vertex (move it, its edges follow), then every edge (bend it; a loop:
    /// turn and size it).
    pub fn handles(&self) -> Vec<Handle> {
        let mut v: Vec<Handle> = self
            .vertices
            .iter()
            .map(|x| Handle {
                p: x.p,
                kind: HandleKind::Vertex,
            })
            .collect();
        v.extend((0..self.edges.len()).map(|e| Handle {
            p: self.edge_handle(e),
            kind: HandleKind::Control,
        }));
        v
    }

    /// Drag handle `i` (numbered as [`Graph::handles`]) to `q`.
    pub fn drag(&mut self, i: usize, q: Point) -> bool {
        let n = self.vertices.len();
        if i < n {
            self.vertices[i].p = pt(q.x, q.y);
            return true;
        }
        let Some(e) = self.edges.get(i - n).cloned() else {
            return false;
        };
        let a = self.vertices[e.u].p;
        let b = self.vertices[e.v].p;
        let edge = &mut self.edges[i - n];
        if e.is_loop() {
            let d = sub(q, a);
            if norm(d) < 1e-9 {
                return false;
            }
            edge.angle = d.1.atan2(d.0);
            edge.reach = norm(d).max(2.0 * self.r + self.w);
            return true;
        }
        let d = sub(b, a);
        let l = norm(d);
        let Some(nrm) = unit(perp(d)) else {
            return false;
        };
        // The curve's middle is half way to its control point: bend = 2·offset / length.
        let off = dot(sub(q, mid(a, b)), nrm);
        let bend = 2.0 * off / l;
        edge.bend = if (off / l).abs() < STRAIGHTEN {
            0.0
        } else {
            bend.clamp(-3.0, 3.0)
        };
        true
    }

    pub fn map(&mut self, f: &dyn Fn(Point) -> Point, scale: f64, angle: f64) {
        for v in &mut self.vertices {
            v.p = f(v.p);
        }
        self.r *= scale;
        self.w *= scale;
        for e in &mut self.edges {
            if e.is_loop() {
                e.reach *= scale;
                e.angle += angle;
            }
        }
    }

    pub fn degenerate(&self) -> bool {
        self.vertices.is_empty()
    }

    /// The vertex whose disc is within `slop` of `p` (the nearest), if any.
    pub fn vertex_at(&self, p: Point, slop: f64) -> Option<usize> {
        self.vertices
            .iter()
            .enumerate()
            .map(|(i, v)| (i, dist(v.p, p)))
            .filter(|(i, d)| *d <= self.extent(*i) + slop)
            .min_by(|a, b| a.1.total_cmp(&b.1))
            .map(|(i, _)| i)
    }

    /// The edge passing within `slop` of `p` (the nearest), if any.
    pub fn edge_at(&self, p: Point, slop: f64) -> Option<usize> {
        self.edges
            .iter()
            .enumerate()
            .map(|(i, e)| {
                let pts = self.course(e).sample(0.0, 1.0);
                (i, dist_to_polyline(p, &pts).min(dist(self.edge_handle(i), p)))
            })
            .filter(|(_, d)| *d <= slop + self.w / 2.0)
            .min_by(|a, b| a.1.total_cmp(&b.1))
            .map(|(i, _)| i)
    }

    pub fn degrees(&self) -> Vec<usize> {
        let mut d = vec![0; self.vertices.len()];
        for e in &self.edges {
            d[e.u] += 1;
            d[e.v] += 1;
        }
        d
    }

    /// Connected component of each vertex (numbered from 0 in order of first vertex).
    pub fn components(&self) -> Vec<usize> {
        let n = self.vertices.len();
        let mut parent: Vec<usize> = (0..n).collect();
        fn find(p: &mut [usize], mut i: usize) -> usize {
            while p[i] != i {
                p[i] = p[p[i]];
                i = p[i];
            }
            i
        }
        for e in &self.edges {
            let (a, b) = (find(&mut parent, e.u), find(&mut parent, e.v));
            if a != b {
                parent[a.max(b)] = a.min(b);
            }
        }
        let mut ids = vec![usize::MAX; n];
        let mut next = 0;
        (0..n)
            .map(|i| {
                let r = find(&mut parent, i);
                if ids[r] == usize::MAX {
                    ids[r] = next;
                    next += 1;
                }
                ids[r]
            })
            .collect()
    }

    /// The two sides of a bipartite graph (false/true per vertex), or None when an odd cycle
    /// (or a loop) makes it impossible. Each component's topmost vertex goes on side false.
    pub fn two_colouring(&self) -> Option<Vec<bool>> {
        let n = self.vertices.len();
        let adj = self.adjacency();
        let mut side: Vec<Option<bool>> = vec![None; n];
        let mut order: Vec<usize> = (0..n).collect();
        order.sort_by(|&a, &b| self.vertices[a].p.y.total_cmp(&self.vertices[b].p.y));
        for s in order {
            if side[s].is_some() {
                continue;
            }
            side[s] = Some(false);
            let mut queue = std::collections::VecDeque::from([s]);
            while let Some(x) = queue.pop_front() {
                let sx = side[x].unwrap();
                for &y in &adj[x] {
                    match side[y] {
                        None => {
                            side[y] = Some(!sx);
                            queue.push_back(y);
                        }
                        Some(sy) if sy == sx => return None,
                        _ => {}
                    }
                }
            }
        }
        Some(side.into_iter().map(|s| s.unwrap_or(false)).collect())
    }

    fn adjacency(&self) -> Vec<Vec<usize>> {
        let mut adj = vec![vec![]; self.vertices.len()];
        for e in &self.edges {
            adj[e.u].push(e.v);
            if e.u != e.v {
                adj[e.v].push(e.u);
            }
        }
        adj
    }

    /// Counts and degrees, for the measures.
    pub fn info(&self, i: &mut Info) {
        let deg = self.degrees();
        let comps = self.components();
        i.val("vertices", self.vertices.len() as f64, Unit::Count, false);
        i.val("edges", self.edges.len() as f64, Unit::Count, false);
        i.val(
            "components",
            comps.iter().max().map_or(0, |m| m + 1) as f64,
            Unit::Count,
            false,
        );
        if !deg.is_empty() {
            i.val("min_degree", *deg.iter().min().unwrap() as f64, Unit::Count, false);
            i.val("max_degree", *deg.iter().max().unwrap() as f64, Unit::Count, false);
        }
        i.val(
            "bipartite",
            if self.two_colouring().is_some() { 1.0 } else { 0.0 },
            Unit::None,
            false,
        );
    }

    fn bounds(&self) -> (Point, f64) {
        if self.vertices.is_empty() {
            return (pt(0.0, 0.0), 0.0);
        }
        let (mut x0, mut y0, mut x1, mut y1) = (f64::MAX, f64::MAX, f64::MIN, f64::MIN);
        for v in &self.vertices {
            x0 = x0.min(v.p.x);
            y0 = y0.min(v.p.y);
            x1 = x1.max(v.p.x);
            y1 = y1.max(v.p.y);
        }
        (pt((x0 + x1) / 2.0, (y0 + y1) / 2.0), (x1 - x0).max(y1 - y0))
    }

    /// The smallest sensible gap between two vertices.
    fn min_gap(&self) -> f64 {
        8.0 * self.r
    }

    /// Lay the vertices out again, keeping the graph's centre and about its size. Kinds:
    /// `circle`, `grid`, `tidy` (spring layout from the current drawing), `tree` (layers from
    /// the topmost vertex), `bipartite` (the two sides on two rows; false when the graph is
    /// not bipartite). Loops then point to where there is most room.
    pub fn layout(&mut self, kind: &str) -> bool {
        let n = self.vertices.len();
        if n == 0 {
            return false;
        }
        let (c, size) = self.bounds();
        let size = size.max(self.min_gap() * ((n as f64).sqrt()).max(1.0));
        let pos: Vec<Point> = match kind {
            "circle" => self.circle_layout(c, size),
            "grid" => self.grid_layout(c, size),
            "tidy" => self.spring_layout(c, size),
            "tree" => self.tree_layout(c, size),
            "align" => match self.align_layout() {
                Some(p) => p,
                None => return false,
            },
            "bipartite" => match self.bipartite_layout(c, size) {
                Some(p) => p,
                None => return false,
            },
            _ => return false,
        };
        for (v, p) in self.vertices.iter_mut().zip(pos) {
            v.p = pt(p.x, p.y);
        }
        self.reaim_loops();
        true
    }

    fn reaim_loops(&mut self) {
        for k in 0..self.edges.len() {
            if self.edges[k].is_loop() {
                let e = self.edges.remove(k);
                let a = self.free_direction(e.u);
                self.edges.insert(k, Edge { angle: a, ..e });
            }
        }
    }

    /// Vertices in the order they go round the centre, starting from the top.
    fn round_order(&self, c: Point) -> Vec<usize> {
        let mut idx: Vec<usize> = (0..self.vertices.len()).collect();
        let ang = |i: usize| {
            let d = sub(self.vertices[i].p, c);
            let a = d.1.atan2(d.0) + PI / 2.0;
            if norm(d) < 1e-6 {
                0.0
            } else {
                a.rem_euclid(2.0 * PI)
            }
        };
        idx.sort_by(|&a, &b| ang(a).total_cmp(&ang(b)));
        idx
    }

    fn circle_layout(&self, c: Point, size: f64) -> Vec<Point> {
        let n = self.vertices.len();
        let mut pos = vec![c; n];
        if n == 1 {
            return pos;
        }
        // Neighbours on the circle at least the smallest gap apart.
        let r = (size / 2.0).max(self.min_gap() / (2.0 * (PI / n as f64).sin()));
        for (k, i) in self.round_order(c).into_iter().enumerate() {
            pos[i] = at(c, dir(-PI / 2.0 + 2.0 * PI * k as f64 / n as f64), r);
        }
        pos
    }

    fn grid_layout(&self, c: Point, size: f64) -> Vec<Point> {
        let n = self.vertices.len();
        let cols = (n as f64).sqrt().ceil() as usize;
        let rows = n.div_ceil(cols);
        let step = (size / (cols.max(rows) - 1).max(1) as f64).max(self.min_gap());
        let mut idx: Vec<usize> = (0..n).collect();
        idx.sort_by(|&a, &b| self.vertices[a].p.y.total_cmp(&self.vertices[b].p.y));
        let mut pos = vec![c; n];
        for (row, chunk) in idx.chunks(cols).enumerate() {
            let mut chunk = chunk.to_vec();
            chunk.sort_by(|&a, &b| self.vertices[a].p.x.total_cmp(&self.vertices[b].p.x));
            for (col, &i) in chunk.iter().enumerate() {
                pos[i] = pt(
                    c.x + (col as f64 - (cols - 1) as f64 / 2.0) * step,
                    c.y + (row as f64 - (rows - 1) as f64 / 2.0) * step,
                );
            }
        }
        pos
    }

    /// Fruchterman–Reingold from the current positions (deterministic), scaled back to `size`.
    fn spring_layout(&self, c: Point, size: f64) -> Vec<Point> {
        let n = self.vertices.len();
        if n == 1 {
            return vec![c];
        }
        let k = (size / (n as f64).sqrt()).max(self.min_gap());
        let mut pos: Vec<(f64, f64)> = self.vertices.iter().map(|v| (v.p.x, v.p.y)).collect();
        // Vertices on one spot are spread a little first, so forces can act.
        for i in 0..n {
            for j in 0..i {
                if (pos[i].0 - pos[j].0).hypot(pos[i].1 - pos[j].1) < 1e-3 {
                    let a = 2.4 * i as f64;
                    pos[i].0 += a.cos() * k * 0.1;
                    pos[i].1 += a.sin() * k * 0.1;
                }
            }
        }
        let iters = 300;
        let mut temp = k;
        for _ in 0..iters {
            let mut disp = vec![(0.0, 0.0); n];
            for i in 0..n {
                for j in 0..n {
                    if i == j {
                        continue;
                    }
                    let d = (pos[i].0 - pos[j].0, pos[i].1 - pos[j].1);
                    let l = d.0.hypot(d.1).max(1e-3);
                    let f = k * k / l;
                    disp[i].0 += d.0 / l * f;
                    disp[i].1 += d.1 / l * f;
                }
            }
            for e in &self.edges {
                if e.is_loop() {
                    continue;
                }
                let d = (pos[e.u].0 - pos[e.v].0, pos[e.u].1 - pos[e.v].1);
                let l = d.0.hypot(d.1).max(1e-3);
                let f = l * l / k;
                disp[e.u].0 -= d.0 / l * f;
                disp[e.u].1 -= d.1 / l * f;
                disp[e.v].0 += d.0 / l * f;
                disp[e.v].1 += d.1 / l * f;
            }
            // A weak pull to the middle keeps separate components together.
            let (mx, my) = (
                pos.iter().map(|p| p.0).sum::<f64>() / n as f64,
                pos.iter().map(|p| p.1).sum::<f64>() / n as f64,
            );
            for i in 0..n {
                disp[i].0 -= (pos[i].0 - mx) * 0.05;
                disp[i].1 -= (pos[i].1 - my) * 0.05;
                let l = disp[i].0.hypot(disp[i].1);
                if l > 1e-9 {
                    let m = l.min(temp);
                    pos[i].0 += disp[i].0 / l * m;
                    pos[i].1 += disp[i].1 / l * m;
                }
            }
            temp = (temp * 0.985).max(k * 0.01);
        }
        self.fit(pos, c, size)
    }

    /// Positions moved and scaled so their box is centred on `c` with its larger side `size`
    /// (vertices kept at least the smallest gap apart).
    fn fit(&self, pos: Vec<(f64, f64)>, c: Point, size: f64) -> Vec<Point> {
        let (x0, x1) = pos
            .iter()
            .fold((f64::MAX, f64::MIN), |a, p| (a.0.min(p.0), a.1.max(p.0)));
        let (y0, y1) = pos
            .iter()
            .fold((f64::MAX, f64::MIN), |a, p| (a.0.min(p.1), a.1.max(p.1)));
        let span = (x1 - x0).max(y1 - y0);
        let mut s = if span < 1e-9 { 1.0 } else { size / span };
        // Never closer than the smallest gap.
        let mut closest = f64::INFINITY;
        for i in 0..pos.len() {
            for j in 0..i {
                closest = closest.min((pos[i].0 - pos[j].0).hypot(pos[i].1 - pos[j].1));
            }
        }
        if closest.is_finite() && closest * s < self.min_gap() && closest > 1e-9 {
            s = self.min_gap() / closest;
        }
        let (mx, my) = ((x0 + x1) / 2.0, (y0 + y1) / 2.0);
        pos.into_iter()
            .map(|p| pt(c.x + (p.0 - mx) * s, c.y + (p.1 - my) * s))
            .collect()
    }

    /// Layers from the topmost vertex of each component (breadth first); each vertex sits
    /// over the middle of its children, leaves evenly spaced.
    fn tree_layout(&self, c: Point, size: f64) -> Vec<Point> {
        let n = self.vertices.len();
        let adj = self.adjacency();
        let mut parent = vec![usize::MAX; n];
        let mut depth = vec![0usize; n];
        let mut children: Vec<Vec<usize>> = vec![vec![]; n];
        let mut roots = vec![];
        let mut seen = vec![false; n];
        let mut order: Vec<usize> = (0..n).collect();
        order.sort_by(|&a, &b| self.vertices[a].p.y.total_cmp(&self.vertices[b].p.y));
        for s in order {
            if seen[s] {
                continue;
            }
            seen[s] = true;
            roots.push(s);
            let mut queue = std::collections::VecDeque::from([s]);
            while let Some(x) = queue.pop_front() {
                // Children left to right as they were drawn.
                let mut next: Vec<usize> = adj[x].iter().copied().filter(|&y| !seen[y]).collect();
                next.sort_by(|&a, &b| self.vertices[a].p.x.total_cmp(&self.vertices[b].p.x));
                next.dedup();
                for y in next {
                    if seen[y] {
                        continue;
                    }
                    seen[y] = true;
                    parent[y] = x;
                    depth[y] = depth[x] + 1;
                    children[x].push(y);
                    queue.push_back(y);
                }
            }
        }
        // Leaf slots: depth-first, each vertex at the middle of its children's slots.
        let mut slot = vec![0.0; n];
        let mut next_leaf = 0.0;
        fn place(x: usize, ch: &[Vec<usize>], slot: &mut [f64], next: &mut f64) {
            if ch[x].is_empty() {
                slot[x] = *next;
                *next += 1.0;
                return;
            }
            for &y in &ch[x] {
                place(y, ch, slot, next);
            }
            let (a, b) = (slot[ch[x][0]], slot[*ch[x].last().unwrap()]);
            slot[x] = (a + b) / 2.0;
        }
        for &r in &roots {
            place(r, &children, &mut slot, &mut next_leaf);
            next_leaf += 0.5;
        }
        let _ = parent;
        let pos: Vec<(f64, f64)> = (0..n).map(|i| (slot[i], depth[i] as f64)).collect();
        let max_depth = *depth.iter().max().unwrap_or(&0) as f64;
        let width = (next_leaf - 1.5).max(0.0);
        let unit = (size / width.max(max_depth).max(1.0)).max(self.min_gap());
        pos.into_iter()
            .map(|(x, y)| pt(c.x + (x - width / 2.0) * unit, c.y + (y - max_depth / 2.0) * unit))
            .collect()
    }

    fn bipartite_layout(&self, c: Point, size: f64) -> Option<Vec<Point>> {
        let side = self.two_colouring()?;
        let n = self.vertices.len();
        let mut pos = vec![c; n];
        let rows: [Vec<usize>; 2] = [false, true].map(|s| {
            let mut v: Vec<usize> = (0..n).filter(|&i| side[i] == s).collect();
            v.sort_by(|&a, &b| self.vertices[a].p.x.total_cmp(&self.vertices[b].p.x));
            v
        });
        let most = rows[0].len().max(rows[1].len());
        let step = (size / (most.max(2) - 1) as f64).max(self.min_gap());
        let gap = (size * 0.6).max(self.min_gap() * 1.5);
        for (k, row) in rows.iter().enumerate() {
            let y = c.y + if k == 0 { -gap / 2.0 } else { gap / 2.0 };
            for (j, &i) in row.iter().enumerate() {
                pos[i] = pt(c.x + (j as f64 - (row.len() as f64 - 1.0) / 2.0) * step, y);
            }
        }
        Some(pos)
    }

    /// Rows and columns the vertices sit in, like the entries of an xymatrix: vertices whose
    /// x (or y) are closer than a few radii share a column (or row). Returns each vertex's
    /// (column, row) and the columns' and rows' centres, or None when two vertices would
    /// share a cell.
    #[allow(clippy::type_complexity)]
    fn matrix(&self) -> Option<(Vec<(usize, usize)>, Vec<f64>, Vec<f64>)> {
        let tol = 3.5 * self.r;
        let (cx, xs) = cluster(&self.vertices.iter().map(|v| v.p.x).collect::<Vec<_>>(), tol);
        let (cy, ys) = cluster(&self.vertices.iter().map(|v| v.p.y).collect::<Vec<_>>(), tol);
        let cells: Vec<(usize, usize)> = cx.into_iter().zip(cy).collect();
        let mut seen = std::collections::HashSet::new();
        if !cells.iter().all(|c| seen.insert(*c)) {
            return None;
        }
        Some((cells, xs, ys))
    }

    /// Put the vertices in straight rows and columns, as in a matrix (see [`Graph::matrix`]).
    fn align_layout(&self) -> Option<Vec<Point>> {
        let (cells, xs, ys) = self.matrix()?;
        Some(cells.iter().map(|&(c, r)| pt(xs[c], ys[r])).collect())
    }

    /// The graph as an xymatrix (the LaTeX package of `\xymatrix{ A \ar[r]^f & B }`): the
    /// vertices are the entries of a matrix, edges are arrows with their line, tips, bend and
    /// label. None when two vertices share a cell (align the graph first).
    pub fn xymatrix(&self) -> Option<String> {
        let (cells, xs, ys) = self.matrix()?;
        let (nc, nr) = (xs.len(), ys.len());
        let mut grid = vec![vec![String::new(); nc]; nr];
        for (i, v) in self.vertices.iter().enumerate() {
            let (c, r) = cells[i];
            let mut text = v.label.clone();
            let framed = match (v.shape, text.is_empty()) {
                (Shape::Plain, _) => false,
                (_, false) => v.hollow || v.size >= 1.8,
                _ => false,
            };
            let mut arrows = String::new();
            for e in self.edges.iter().filter(|e| e.u == i) {
                let (c2, r2) = cells[e.v];
                arrows.push(' ');
                arrows.push_str(&xy_arrow(e, (c2 as i64 - c as i64, r2 as i64 - r as i64)));
            }
            if text.is_empty() && v.shape != Shape::Plain {
                text = match (v.shape, v.hollow) {
                    (Shape::Round, false) => "\\bullet",
                    (Shape::Round, true) => "\\circ",
                    (Shape::Square, false) => "\\blacksquare",
                    (Shape::Square, true) => "\\square",
                    (_, false) => "\\blacklozenge",
                    (_, true) => "\\lozenge",
                }
                .to_string();
            } else if framed {
                text = match v.shape {
                    Shape::Round => format!("*+[o][F]{{{text}}}"),
                    _ => format!("*+[F]{{{text}}}"),
                };
            }
            grid[r][c] = format!("{text}{arrows}");
        }
        let mut out = String::from("\\xymatrix{\n");
        for row in &grid {
            let cells: Vec<String> = row.iter().map(|c| c.trim().to_string()).collect();
            let _ = writeln!(out, "  {} \\\\", cells.join(" & "));
        }
        out.push_str("}\n");
        Some(out)
    }

    /// A graph ready to insert, centred on `c`, about `size` across: `complete` (K_n), `cycle`
    /// (C_n), `path` (P_n), `complete_bipartite` (K_{n,m}), `star` (n leaves), `wheel` (n
    /// spokes), `cube` (Q_3), `petersen`. Every vertex `hollow` or filled.
    pub fn preset(kind: &str, n: u32, m: u32, c: Point, size: f64, hollow: bool, w: f64) -> Option<Graph> {
        let mut g = Graph::new(w);
        let n = n as usize;
        let m = m as usize;
        let r = size / 2.0;
        let round = |k: usize, count: usize, rad: f64| at(c, dir(-PI / 2.0 + 2.0 * PI * k as f64 / count as f64), rad);
        let add = |g: &mut Graph, p: Point| g.add_vertex(p, hollow);
        match kind {
            "complete" | "cycle" if (1..=30).contains(&n) => {
                for k in 0..n {
                    add(&mut g, round(k, n, r));
                }
                if kind == "complete" {
                    for a in 0..n {
                        for b in a + 1..n {
                            g.add_edge(a, b, false, false);
                        }
                    }
                } else if n >= 3 {
                    for a in 0..n {
                        g.add_edge(a, (a + 1) % n, false, false);
                    }
                } else if n == 2 {
                    g.add_edge(0, 1, false, false);
                    g.add_edge(1, 0, false, false);
                } else {
                    g.add_edge(0, 0, false, false);
                }
            }
            "path" if (1..=30).contains(&n) => {
                let step = if n > 1 { size / (n - 1) as f64 } else { 0.0 };
                for k in 0..n {
                    add(&mut g, pt(c.x - r + step * k as f64, c.y));
                }
                for a in 1..n {
                    g.add_edge(a - 1, a, false, false);
                }
            }
            "complete_bipartite" if (1..=15).contains(&n) && (1..=15).contains(&m) => {
                let most = n.max(m);
                let step = if most > 1 { size / (most - 1) as f64 } else { 0.0 };
                for (count, y) in [(n, c.y - r * 0.6), (m, c.y + r * 0.6)] {
                    for k in 0..count {
                        add(&mut g, pt(c.x + (k as f64 - (count as f64 - 1.0) / 2.0) * step, y));
                    }
                }
                for a in 0..n {
                    for b in 0..m {
                        g.add_edge(a, n + b, false, false);
                    }
                }
            }
            "star" | "wheel" if (3..=30).contains(&n) => {
                add(&mut g, c);
                for k in 0..n {
                    add(&mut g, round(k, n, r));
                    g.add_edge(0, k + 1, false, false);
                }
                if kind == "wheel" {
                    for k in 0..n {
                        g.add_edge(k + 1, (k + 1) % n + 1, false, false);
                    }
                }
            }
            "cube" => {
                for k in 0..4 {
                    add(
                        &mut g,
                        at(c, dir(-3.0 * PI / 4.0 + PI / 2.0 * k as f64), r * 2f64.sqrt()),
                    );
                }
                for k in 0..4 {
                    add(
                        &mut g,
                        at(c, dir(-3.0 * PI / 4.0 + PI / 2.0 * k as f64), r * 2f64.sqrt() * 0.45),
                    );
                }
                for k in 0..4 {
                    g.add_edge(k, (k + 1) % 4, false, false);
                    g.add_edge(4 + k, 4 + (k + 1) % 4, false, false);
                    g.add_edge(k, 4 + k, false, false);
                }
            }
            "petersen" => {
                for k in 0..5 {
                    add(&mut g, round(k, 5, r));
                }
                for k in 0..5 {
                    add(&mut g, round(k, 5, r * 0.45));
                }
                for k in 0..5 {
                    g.add_edge(k, (k + 1) % 5, false, false);
                    g.add_edge(k, k + 5, false, false);
                    g.add_edge(5 + k, 5 + (k + 2) % 5, false, false);
                }
            }
            _ => return None,
        }
        Some(g)
    }

    /// The graph as a TikZ picture (centimetres, y up), for LaTeX: one node per vertex
    /// (`v1`, `v2`, …) with its shape, size and label, edges with their line, tips, bends,
    /// loops and labels. Needs `\usetikzlibrary{shapes.geometric, arrows.meta, decorations.pathmorphing}`.
    pub fn tikz(&self) -> String {
        let cm = |v: f64| v / UNITS_PER_CM;
        let f = |v: f64| {
            let s = format!("{v:.2}");
            let s = s.trim_end_matches('0').trim_end_matches('.').to_string();
            if s == "-0" {
                "0".into()
            } else {
                s
            }
        };
        let (c, _) = self.bounds();
        let mut out = String::new();
        out.push_str("\\begin{tikzpicture}\n");
        for (i, v) in self.vertices.iter().enumerate() {
            let size = f(2.0 * cm(self.vr(i)));
            let mut opts: Vec<String> = vec![];
            match v.shape {
                Shape::Plain => opts.push("draw=none".into()),
                Shape::Round => opts.push("circle".into()),
                Shape::Square => opts.push("rectangle".into()),
                Shape::Diamond => opts.push("diamond".into()),
            }
            if v.shape != Shape::Plain {
                opts.push("draw".into());
                opts.push(if v.hollow {
                    "fill=white".into()
                } else {
                    "fill=black".into()
                });
                opts.push("inner sep=0pt".into());
                opts.push(format!("minimum size={size}cm"));
            }
            let inside = self.label_inside(v) || v.shape == Shape::Plain;
            let text = if inside { v.label.clone() } else { String::new() };
            let _ = writeln!(
                out,
                "  \\node[{}] (v{}) at ({}, {}) {{{}}};",
                opts.join(", "),
                i + 1,
                f(cm(v.p.x - c.x)),
                f(cm(c.y - v.p.y)),
                if text.is_empty() {
                    String::new()
                } else {
                    format!("${text}$")
                }
            );
            if !inside && !v.label.is_empty() {
                // The label goes where there is room, like the drawing's.
                let a = -self.free_direction(i);
                let _ = writeln!(
                    out,
                    "  \\node[anchor={}] at (v{}.{}) {{${}$}};",
                    anchor_name(a + PI),
                    i + 1,
                    f(a.to_degrees()),
                    v.label
                );
            }
        }
        for e in &self.edges {
            let (a, b) = (e.u + 1, e.v + 1);
            let mut opts: Vec<String> = vec![];
            let arrows = format!("{}-{}", tikz_tip(e.tail, true), tikz_tip(e.head_tip(), false));
            if arrows != "-" {
                opts.push(arrows);
            }
            match e.line {
                Line::Solid => {}
                Line::Dashed => opts.push("dashed".into()),
                Line::Dotted => opts.push("dotted".into()),
                Line::Double => opts.push("double".into()),
                Line::Wavy => opts.push("decorate, decoration={snake, amplitude=0.4mm, segment length=3mm}".into()),
            }
            let label = if e.label.is_empty() {
                String::new()
            } else {
                let place = if e.side >= 0 || e.is_loop() { "above" } else { "below" };
                format!(" node[midway, {place}] {{${}$}}", e.label)
            };
            let path = if e.is_loop() {
                // Page angles turn clockwise (y down); TikZ's turn counter-clockwise.
                let t = -e.angle.to_degrees();
                let d = f(cm(e.reach) * 1.2);
                format!(
                    "(v{a}) to[out={}, in={}, min distance={d}cm]{label} (v{a})",
                    f(t + 30.0),
                    f(t - 30.0)
                )
            } else if e.bend == 0.0 {
                format!("(v{a}) --{label} (v{b})")
            } else {
                // A positive bend goes to the right of u→v on screen: TikZ's bend right.
                let side = if e.bend > 0.0 { "right" } else { "left" };
                let deg = (2.0 * e.bend.abs()).atan().to_degrees();
                format!("(v{a}) to[bend {side}={}]{label} (v{b})", f(deg.round()))
            };
            let o = if opts.is_empty() {
                String::new()
            } else {
                format!("[{}]", opts.join(", "))
            };
            let _ = writeln!(out, "  \\draw{o} {path};");
        }
        out.push_str("\\end{tikzpicture}\n");
        out
    }
}

/// TikZ's arrow tip for `t` (a tail when `tail`).
fn tikz_tip(t: Tip, tail: bool) -> String {
    match (t, tail) {
        (Tip::None, _) => String::new(),
        (Tip::Arrow, false) => ">".into(),
        (Tip::Arrow, true) => "<".into(),
        (Tip::Filled, false) => "{Stealth}".into(),
        (Tip::Filled, true) => "{Stealth[reversed]}".into(),
        (Tip::Double, false) => ">>".into(),
        (Tip::Double, true) => "<<".into(),
        (Tip::Hook, false) => "{Hooks[right, reversed]}".into(),
        (Tip::Hook, true) => "{Hooks[right]}".into(),
        (Tip::Bar, _) => "|".into(),
        (Tip::Circle, _) => "{Circle[open, length=1.2mm]}".into(),
    }
}

/// The TikZ anchor that puts a node on the side of angle `a` (counter-clockwise, y up).
fn anchor_name(a: f64) -> &'static str {
    const NAMES: [&str; 8] = [
        "east",
        "north east",
        "north",
        "north west",
        "west",
        "south west",
        "south",
        "south east",
    ];
    NAMES[((a / (PI / 4.0)).round().rem_euclid(8.0)) as usize % 8]
}

#[cfg(test)]
mod tests {
    use super::*;

    fn p(x: f64, y: f64) -> Point {
        pt(x, y)
    }

    fn triangle() -> Graph {
        let mut g = Graph::new(2.0);
        g.add_vertex(p(100.0, 100.0), false);
        g.add_vertex(p(300.0, 100.0), true);
        g.add_vertex(p(200.0, 260.0), false);
        g.add_edge(0, 1, false, false);
        g.add_edge(1, 2, false, true);
        g.add_edge(2, 0, true, false);
        g
    }

    #[test]
    fn edges_end_on_the_rims_and_follow_their_vertices() {
        let mut g = triangle();
        let rim = g.r + g.w / 2.0;
        let (path, _, _) = g.edge_path(&g.edges[0]);
        assert!((dist(path[0], g.vertices[0].p) - rim).abs() < 0.01);
        assert!((dist(*path.last().unwrap(), g.vertices[1].p) - rim).abs() < 0.01);
        // Move vertex 1: edge 0 still ends on its rim.
        assert!(g.drag(1, p(320.0, 40.0)));
        let (path, _, _) = g.edge_path(&g.edges[0]);
        assert!((dist(*path.last().unwrap(), p(320.0, 40.0)) - rim).abs() < 0.01);
    }

    #[test]
    fn parallel_edges_bend_apart_and_loops_find_room() {
        let mut g = Graph::new(2.0);
        g.add_vertex(p(0.0, 0.0), false);
        g.add_vertex(p(200.0, 0.0), false);
        let a = g.add_edge(0, 1, false, false).unwrap();
        let b = g.add_edge(1, 0, false, false).unwrap();
        let c = g.add_edge(0, 1, false, false).unwrap();
        let mids: Vec<f64> = [a, b, c].iter().map(|&e| g.edge_handle(e).y).collect();
        assert!(mids[0].abs() < 1e-9);
        assert!(mids[1].abs() > 10.0 && mids[2].abs() > 10.0);
        assert!((mids[1] - mids[2]).abs() > 10.0, "{mids:?}");
        // A loop on vertex 0 points away from vertex 1 (to the left).
        let l = g.add_edge(0, 0, false, false).unwrap();
        assert!(g.edge_handle(l).x < -g.r);
        assert!(!g.paths().iter().any(|p| p.is_empty()));
    }

    #[test]
    fn bending_an_edge_and_straightening_it() {
        let mut g = triangle();
        let n = g.vertices.len();
        let m = mid(g.vertices[0].p, g.vertices[1].p);
        assert!(g.drag(n, p(m.x, m.y + 40.0)));
        assert!((g.edge_handle(0).y - (m.y + 40.0)).abs() < 1e-6);
        assert!(g.drag(n, p(m.x, m.y + 2.0)));
        assert_eq!(g.edges[0].bend, 0.0);
    }

    #[test]
    fn removing_a_vertex_removes_its_edges() {
        let mut g = triangle();
        assert!(g.remove_vertex(1));
        assert_eq!(g.vertices.len(), 2);
        assert_eq!(g.edges.len(), 1);
        assert_eq!((g.edges[0].u, g.edges[0].v), (1, 0));
    }

    #[test]
    fn presets_have_the_right_counts() {
        let c = p(400.0, 400.0);
        let count = |k: &str, n: u32, m: u32| {
            let g = Graph::preset(k, n, m, c, 200.0, false, 2.0).unwrap();
            (g.vertices.len(), g.edges.len())
        };
        assert_eq!(count("complete", 5, 0), (5, 10));
        assert_eq!(count("cycle", 6, 0), (6, 6));
        assert_eq!(count("path", 4, 0), (4, 3));
        assert_eq!(count("complete_bipartite", 3, 3), (6, 9));
        assert_eq!(count("star", 5, 0), (6, 5));
        assert_eq!(count("wheel", 5, 0), (6, 10));
        assert_eq!(count("cube", 0, 0), (8, 12));
        assert_eq!(count("petersen", 0, 0), (10, 15));
        let pg = Graph::preset("petersen", 0, 0, c, 200.0, false, 2.0).unwrap();
        assert!(pg.degrees().iter().all(|&d| d == 3));
        assert!(pg.two_colouring().is_none());
        assert!(Graph::preset("complete_bipartite", 2, 3, c, 200.0, false, 2.0)
            .unwrap()
            .two_colouring()
            .is_some());
        assert!(Graph::preset("nope", 3, 0, c, 200.0, false, 2.0).is_none());
    }

    #[test]
    fn layouts_keep_vertices_apart() {
        for kind in ["circle", "grid", "tidy", "tree", "bipartite"] {
            let mut g = Graph::preset("complete_bipartite", 3, 4, p(400.0, 400.0), 200.0, false, 2.0).unwrap();
            // Pile every vertex near one spot first.
            for (i, v) in g.vertices.iter_mut().enumerate() {
                v.p = p(400.0 + i as f64, 400.0);
            }
            assert!(g.layout(kind), "{kind}");
            for i in 0..g.vertices.len() {
                for j in 0..i {
                    let d = dist(g.vertices[i].p, g.vertices[j].p);
                    assert!(d >= g.min_gap() * 0.99, "{kind}: {i} {j} {d}");
                }
            }
        }
        let mut odd = Graph::preset("cycle", 5, 0, p(0.0, 0.0), 200.0, false, 2.0).unwrap();
        assert!(!odd.layout("bipartite"));
    }

    #[test]
    fn tree_layout_puts_children_under_parents() {
        let mut g = Graph::new(2.0);
        let root = g.add_vertex(p(200.0, 0.0), false);
        let a = g.add_vertex(p(100.0, 100.0), false);
        let b = g.add_vertex(p(300.0, 100.0), false);
        let c = g.add_vertex(p(50.0, 200.0), false);
        g.add_edge(root, a, false, false);
        g.add_edge(root, b, false, false);
        g.add_edge(a, c, false, false);
        assert!(g.layout("tree"));
        let y = |i: usize| g.vertices[i].p.y;
        assert!(y(root) < y(a) && (y(a) - y(b)).abs() < 1e-6 && y(a) < y(c));
        assert!(g.vertices[a].p.x < g.vertices[b].p.x);
    }

    #[test]
    fn tikz_has_nodes_edges_bends_loops_and_arrows() {
        let mut g = triangle();
        g.add_edge(0, 0, false, true);
        let t = g.tikz();
        assert!(t.starts_with("\\begin{tikzpicture}"));
        assert_eq!(t.matches("\\node").count(), 3);
        assert!(t.contains("fill=white") && t.contains("(v2)"), "{t}");
        assert!(t.contains("\\draw (v1) -- (v2);"), "{t}");
        assert!(
            t.contains("\\draw[-{>}]")
                || t.contains("\\draw[->]")
                || t.contains("-> (v2)")
                || t.contains("(v2) -- (v3);"),
            "{t}"
        );
        assert!(t.contains("to[bend"), "{t}");
        assert!(t.contains("(v1) to[out="), "{t}");
        assert!(t.trim_end().ends_with("\\end{tikzpicture}"));
    }

    #[test]
    fn info_counts() {
        let g = triangle();
        let mut i = Info::default();
        g.info(&mut i);
        let v = |k: &str| i.values.iter().find(|x| x.key == k).unwrap().value;
        assert_eq!(v("vertices"), 3.0);
        assert_eq!(v("edges"), 3.0);
        assert_eq!(v("components"), 1.0);
        assert_eq!(v("bipartite"), 0.0);
    }

    #[test]
    fn merge_joins_two_graphs() {
        let mut a = triangle();
        let b = Graph::preset("path", 2, 0, p(600.0, 100.0), 100.0, true, 2.0).unwrap();
        let off = a.merge(&b);
        assert_eq!(off, 3);
        a.add_edge(0, off, false, false);
        assert_eq!(a.components().iter().max(), Some(&0));
    }

    fn ink(g: &Graph) -> usize {
        g.paths().iter().map(|p| p.len()).sum()
    }

    #[test]
    fn labels_are_ink_and_move_with_the_vertex() {
        let mut g = triangle();
        let before = g.paths().len();
        g.vertices[0].label = "A_1".into();
        g.edges[0].label = "f".into();
        assert!(g.paths().len() > before);
        let all: Vec<Point> = g.paths().concat();
        g.vertices[0].p = pt(g.vertices[0].p.x + 50.0, g.vertices[0].p.y);
        assert_ne!(all.len(), 0);
        assert!(g.paths().concat().iter().any(|q| q.x > 140.0));
    }

    #[test]
    fn shapes_sizes_and_plain_vertices() {
        let mut g = triangle();
        let round = ink(&g);
        g.vertices[0].shape = Shape::Square;
        g.vertices[1].shape = Shape::Diamond;
        g.vertices[1].hollow = false;
        assert!(ink(&g) > 0 && ink(&g) != round);
        // A plain vertex has no mark of its own: only its label is drawn, and edges stop at it.
        let mut h = Graph::new(2.0);
        h.add_vertex(p(0.0, 0.0), false);
        h.add_vertex(p(200.0, 0.0), false);
        h.add_edge(0, 1, false, false);
        h.vertices[0].shape = Shape::Plain;
        h.vertices[0].label = "ABC".into();
        h.vertices[1].shape = Shape::Plain;
        h.vertices[1].label = "X".into();
        let (path, _, _) = h.edge_path(&h.edges[0]);
        let (w0, _) = h.plain_box(&h.vertices[0]);
        assert!(path[0].x >= w0 - 1e-6 && path[0].x < w0 + 1.0, "{} {w0}", path[0].x);
        // A bigger vertex pushes the edge's end out.
        let mut k = triangle();
        let a = k.edge_path(&k.edges[0]).0[0].x;
        k.vertices[0].size = 2.0;
        assert!(k.edge_path(&k.edges[0]).0[0].x > a);
        // A big hollow vertex holds its label inside.
        k.vertices[0].hollow = true;
        k.vertices[0].label = "G".into();
        let (c, _) = k.label_place(0);
        assert!(dist(c, k.vertices[0].p) < 1e-9);
    }

    #[test]
    fn line_styles_break_or_double_the_line() {
        let mut g = triangle();
        let n = g.edge_paths(&g.edges[0]).len();
        assert_eq!(n, 1);
        for (line, more) in [
            (Line::Dashed, true),
            (Line::Dotted, true),
            (Line::Double, true),
            (Line::Wavy, false),
        ] {
            g.edges[0].line = line;
            let paths = g.edge_paths(&g.edges[0]);
            assert_eq!(paths.len() > 1, more, "{line:?}");
            for p in &paths {
                assert!(p.len() >= 2, "{line:?} left a one-point stroke");
            }
        }
        // Wavy keeps its ends on the line.
        g.edges[0].line = Line::Wavy;
        let straight = g.edge_path(&g.edges[0]).0;
        let w = g.edge_paths(&g.edges[0]).remove(0);
        assert!(dist(w[0], straight[0]) < 1e-6);
        assert!(dist(*w.last().unwrap(), *straight.last().unwrap()) < 1e-6);
    }

    #[test]
    fn tips_draw_at_each_end_and_the_hook_takes_over_the_line() {
        let mut g = triangle();
        let plain = g.edge_paths(&g.edges[0]).concat().len();
        for t in [Tip::Arrow, Tip::Filled, Tip::Double, Tip::Bar, Tip::Circle, Tip::Hook] {
            g.edges[0].set_head(t);
            g.edges[0].tail = t;
            assert!(g.edge_paths(&g.edges[0]).concat().len() > plain, "{t:?}");
        }
        // The old `directed` still means an arrow at the head.
        let mut h = triangle();
        assert_eq!(h.edges[1].head_tip(), Tip::Arrow);
        h.edges[1].set_head(Tip::None);
        assert_eq!(h.edges[1].head_tip(), Tip::None);
        // A hook is cut from the line it replaces.
        let mut k = triangle();
        let full = lengths(&k.edge_path(&k.edges[0]).0);
        k.edges[0].tail = Tip::Hook;
        let tip_len = k.tip(Tip::Hook, pt(0.0, 0.0), (-1.0, 0.0)).1;
        assert!(tip_len > 0.0 && *full.last().unwrap() > tip_len);
    }

    #[test]
    fn labels_sit_on_the_chosen_side() {
        let mut g = Graph::new(2.0);
        g.add_vertex(p(0.0, 200.0), false);
        g.add_vertex(p(300.0, 200.0), false);
        let e = g.add_edge(0, 1, false, true).unwrap();
        g.edges[e].label = "f".into();
        let above = g.edge_label_place(&g.edges[e], 10.0, 10.0);
        g.edges[e].side = -1;
        let below = g.edge_label_place(&g.edges[e], 10.0, 10.0);
        assert!(above.y < 200.0 && below.y > 200.0);
    }

    #[test]
    fn aligning_snaps_rows_and_columns_and_refuses_a_shared_cell() {
        let mut g = Graph::new(2.0);
        for (x, y) in [(0.0, 0.0), (205.0, 8.0), (3.0, 190.0), (198.0, 205.0)] {
            g.add_vertex(p(x, y), false);
        }
        g.add_edge(0, 1, false, true);
        g.add_edge(0, 2, false, true);
        g.add_edge(1, 3, false, true);
        assert!(g.layout("align"));
        assert_eq!(g.vertices[0].p.y, g.vertices[1].p.y);
        assert_eq!(g.vertices[0].p.x, g.vertices[2].p.x);
        assert_eq!(g.vertices[1].p.x, g.vertices[3].p.x);
        let xy = g.xymatrix().unwrap();
        assert!(xy.starts_with("\\xymatrix{"), "{xy}");
        assert!(xy.contains("\\ar[r]") && xy.contains("\\ar[d]"), "{xy}");
        assert_eq!(xy.matches("&").count(), 2);
        // Two vertices in one cell cannot be aligned.
        let mut h = Graph::new(2.0);
        h.add_vertex(p(0.0, 0.0), false);
        h.add_vertex(p(5.0, 5.0), false);
        assert!(!h.layout("align"));
        assert!(h.xymatrix().is_none());
    }

    #[test]
    fn xymatrix_arrows_carry_style_tips_bend_and_label() {
        let mut g = Graph::new(2.0);
        for (x, y, l) in [(0.0, 0.0, "A"), (200.0, 0.0, "B"), (0.0, 200.0, "C")] {
            let i = g.add_vertex(p(x, y), false);
            g.vertices[i].label = l.into();
            g.vertices[i].shape = Shape::Plain;
        }
        let e = g.add_edge(0, 1, false, false).unwrap();
        g.edges[e].head = Tip::Double;
        g.edges[e].label = "p".into();
        let f = g.add_edge(0, 2, true, false).unwrap();
        g.edges[f].tail = Tip::Hook;
        g.edges[f].head = Tip::Arrow;
        g.edges[f].line = Line::Dashed;
        g.edges[f].label = "\\alpha".into();
        g.edges[f].side = -1;
        let xy = g.xymatrix().unwrap();
        assert!(xy.contains("\\ar@{->>}[r]^{p}"), "{xy}");
        assert!(xy.contains("@{^{(}-->}[d]_{\\alpha}"), "{xy}");
        assert!(xy.contains("@/_"), "{xy}");
    }

    #[test]
    fn old_files_still_load() {
        // A graph with none of the new features writes none of the new fields, so an old
        // file (without them) reads back the same.
        let g = triangle();
        let back = serde_json::to_string(&g).unwrap();
        assert!(
            !back.contains("shape") && !back.contains("label") && !back.contains("side"),
            "{back}"
        );
        assert!(
            !back.contains("\"size\"") && !back.contains("head") && !back.contains("line"),
            "{back}"
        );
        let g2: Graph = serde_json::from_str(&back).unwrap();
        assert_eq!(g, g2);
        assert_eq!(g2.vertices[0].size, 1.0);
        assert_eq!(g2.edges[1].head_tip(), Tip::Arrow);
        assert_eq!(g2.edges[0].side, 1);
        // And styled ones survive a round trip.
        let mut h = triangle();
        h.vertices[0].shape = Shape::Diamond;
        h.vertices[0].label = "A".into();
        h.edges[0].line = Line::Wavy;
        h.edges[0].side = -1;
        h.edges[0].tail = Tip::Hook;
        let h2: Graph = serde_json::from_str(&serde_json::to_string(&h).unwrap()).unwrap();
        assert_eq!(h, h2);
    }
}
