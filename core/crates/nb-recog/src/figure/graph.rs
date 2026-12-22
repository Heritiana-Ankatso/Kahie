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

use super::{at, dot, mid, norm, perp, pt, rot, sub, unit, Handle, HandleKind, Info, Unit, UNITS_PER_CM};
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

/// A vertex: its centre, and whether it is drawn as a ring (hollow) or a dot (filled).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Vertex {
    pub p: Point,
    #[serde(default, skip_serializing_if = "is_false")]
    pub hollow: bool,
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
}

impl Edge {
    pub fn is_loop(&self) -> bool {
        self.u == self.v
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
        });
        self.vertices.len() - 1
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

    /// Distance from the rim at which lines end: they touch the ring's outer edge.
    fn rim(&self) -> f64 {
        self.r + self.w / 2.0
    }

    /// Size of every arrowhead of the graph.
    fn head_size(&self) -> f64 {
        (2.2 * self.r).max(3.0 * self.w)
    }

    /// The edge cut where it leaves its vertices, as a polyline (empty when the vertices
    /// overlap), and the direction at its end.
    fn edge_path(&self, e: &Edge) -> (Vec<Point>, Option<(f64, f64)>) {
        let c = self.course(e);
        let a = self.vertices[e.u].p;
        let b = self.vertices[e.v].p;
        let rim = self.rim();
        let (t0, t1) = if e.is_loop() {
            if e.reach <= rim * 1.2 {
                return (vec![], None);
            }
            let t0 = cross(0.0, 0.5, |t| dist(c.at(t), a) - rim);
            let t1 = cross(0.5, 1.0, |t| rim - dist(c.at(t), a));
            (t0, t1)
        } else {
            if dist(a, b) <= 2.0 * rim + 1e-6 {
                return (vec![], None);
            }
            let t0 = cross(0.0, 0.5, |t| dist(c.at(t), a) - rim);
            let t1 = cross(0.5, 1.0, |t| rim - dist(c.at(t), b));
            (t0, t1)
        };
        let pts = c.sample(t0, t1);
        let end = pts.len().checked_sub(2).and_then(|i| unit(sub(pts[i + 1], pts[i])));
        (pts, end)
    }

    /// A vertex's drawing: a ring, or a disc filled with a spiral that ends on the same ring.
    fn vertex_paths(&self, v: &Vertex) -> Vec<Point> {
        let (c, r) = (v.p, self.r);
        let ring = |rad: f64, n: usize, start: f64| -> Vec<Point> {
            (0..=n)
                .map(|i| {
                    let a = start + 2.0 * PI * i as f64 / n as f64;
                    pt(c.x + rad * a.cos(), c.y + rad * a.sin())
                })
                .collect()
        };
        if v.hollow {
            return ring(r, 48, 0.0);
        }
        // Spiral from the centre out to the ring, turns closer than the line is wide.
        let turns = (r / (0.8 * self.w)).ceil().max(1.0);
        let n = (turns * 32.0) as usize;
        let mut out: Vec<Point> = (0..=n)
            .map(|i| {
                let k = i as f64 / n as f64;
                let a = 2.0 * PI * turns * k;
                pt(c.x + r * k * a.cos(), c.y + r * k * a.sin())
            })
            .collect();
        out.extend(ring(r, 48, 2.0 * PI * turns).into_iter().skip(1));
        out
    }

    /// The drawing, piece by piece: vertices, then edges with their arrowheads.
    pub fn paths(&self) -> Vec<Vec<Point>> {
        let mut out: Vec<Vec<Point>> = self.vertices.iter().map(|v| self.vertex_paths(v)).collect();
        let hs = self.head_size();
        for e in &self.edges {
            let (path, end) = self.edge_path(e);
            if path.len() < 2 {
                continue;
            }
            let tip = *path.last().unwrap();
            out.push(path);
            if e.directed {
                if let Some(d) = end {
                    out.push(head(tip, d, hs));
                }
            }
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
            .filter(|(_, d)| *d <= self.r + slop)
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
    /// (`v1`, `v2`, …), edges with their bends, loops and arrows.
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
        let size = f(2.0 * cm(self.r));
        let mut out = String::new();
        let _ = writeln!(
            out,
            "\\begin{{tikzpicture}}[vertex/.style={{circle, draw, fill=black, inner sep=0pt, minimum size={size}cm}}, hollow/.style={{vertex, fill=white}}]"
        );
        for (i, v) in self.vertices.iter().enumerate() {
            let style = if v.hollow { "hollow" } else { "vertex" };
            let _ = writeln!(
                out,
                "  \\node[{style}] (v{}) at ({}, {}) {{}};",
                i + 1,
                f(cm(v.p.x - c.x)),
                f(cm(c.y - v.p.y))
            );
        }
        for e in &self.edges {
            let arrow = if e.directed { "->" } else { "" };
            let (a, b) = (e.u + 1, e.v + 1);
            if e.is_loop() {
                // Page angles turn clockwise (y down); TikZ's turn counter-clockwise.
                let t = -e.angle.to_degrees();
                let d = f(cm(e.reach) * 1.2);
                let _ = writeln!(
                    out,
                    "  \\draw[{arrow}] (v{a}) to[out={}, in={}, min distance={d}cm] (v{a});",
                    f(t + 30.0),
                    f(t - 30.0)
                );
            } else if e.bend == 0.0 {
                let opts = if e.directed { "[->]" } else { "" };
                let _ = writeln!(out, "  \\draw{opts} (v{a}) -- (v{b});");
            } else {
                // A positive bend goes to the right of u→v on screen: TikZ's bend right.
                let side = if e.bend > 0.0 { "right" } else { "left" };
                let deg = (2.0 * e.bend.abs()).atan().to_degrees();
                let sep = if arrow.is_empty() { "" } else { ", " };
                let _ = writeln!(
                    out,
                    "  \\draw[{arrow}{sep}] (v{a}) to[bend {side}={}] (v{b});",
                    f(deg.round())
                );
            }
        }
        out.push_str("\\end{tikzpicture}\n");
        out.replace("\\draw[] ", "\\draw ").replace("[->, ]", "[->]")
    }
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
        let (path, _) = g.edge_path(&g.edges[0]);
        assert!((dist(path[0], g.vertices[0].p) - rim).abs() < 0.01);
        assert!((dist(*path.last().unwrap(), g.vertices[1].p) - rim).abs() < 0.01);
        // Move vertex 1: edge 0 still ends on its rim.
        assert!(g.drag(1, p(320.0, 40.0)));
        let (path, _) = g.edge_path(&g.edges[0]);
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
        assert!(t.contains("\\node[hollow] (v2)"));
        assert!(t.contains("\\draw (v1) -- (v2);"), "{t}");
        assert!(t.contains("\\draw[->] (v2) -- (v3);"), "{t}");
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
}
