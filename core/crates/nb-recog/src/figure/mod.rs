//! Drawn shapes ("figures"): exact geometric objects made with the shape tool, as opposed to
//! the shapes [`crate::recognize`] reads from hand-drawn ink.
//!
//! A figure is stored as the interpretation of a stroke (`Shape::Figure`) whose raw ink is the
//! figure's sampled outline, so an app that does not know figures still shows the drawing.
//! Every figure is defined by a few points (vertices, centre, control points) and lengths, so
//! a similarity (move, scale, turn) maps it exactly, and each defining point is a handle the
//! user can drag ([`Figure::drag`]). Values (lengths in centimetres, angles in degrees) can be
//! read and typed in ([`Figure::info`], [`Figure::set_value`]).
//!
//! The conics beyond the circle and ellipse (parabola, hyperbola) and the extra parameters of
//! every conic (foci, eccentricity, equation, directrices) live in [`conic`], behind the
//! `advanced-shapes` feature, so that part can be shipped as an optional module.

#[cfg(feature = "advanced-shapes")]
pub mod conic;
pub mod graph;
pub mod strokefont;

use nb_ink::Point;
use serde::{Deserialize, Serialize};
use std::f64::consts::PI;

/// Page units per centimetre (A4 is 794 units wide, 21 cm).
pub const UNITS_PER_CM: f64 = 794.0 / 21.0;

pub(crate) type V = (f64, f64);

pub(crate) fn pt(x: f64, y: f64) -> Point {
    Point::xy(x, y)
}
pub(crate) fn sub(b: Point, a: Point) -> V {
    (b.x - a.x, b.y - a.y)
}
pub(crate) fn at(a: Point, d: V, k: f64) -> Point {
    pt(a.x + d.0 * k, a.y + d.1 * k)
}
pub(crate) fn norm(d: V) -> f64 {
    d.0.hypot(d.1)
}
pub(crate) fn unit(d: V) -> Option<V> {
    let l = norm(d);
    (l > 1e-9).then(|| (d.0 / l, d.1 / l))
}
pub(crate) fn dot(a: V, b: V) -> f64 {
    a.0 * b.0 + a.1 * b.1
}
/// `d` turned by +90° in page coordinates (x right, y down: clockwise on screen).
pub(crate) fn perp(d: V) -> V {
    (-d.1, d.0)
}
pub(crate) fn rot(d: V, a: f64) -> V {
    let (s, c) = a.sin_cos();
    (d.0 * c - d.1 * s, d.0 * s + d.1 * c)
}
pub(crate) fn mid(a: Point, b: Point) -> Point {
    pt((a.x + b.x) / 2.0, (a.y + b.y) / 2.0)
}

/// Arrowheads of a segment or a curve.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Heads {
    #[default]
    None,
    /// At the end point.
    End,
    /// At both ends.
    Both,
}

/// A drawn shape. Lengths are in page units.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(tag = "fig", rename_all = "snake_case")]
pub enum Figure {
    /// A segment, or an arrow with [`Heads`].
    Segment {
        a: Point,
        b: Point,
        #[serde(default)]
        heads: Heads,
    },
    /// Any triangle; each vertex is a handle.
    Triangle { a: Point, b: Point, c: Point },
    /// Rectangle with corners a, b, b + n·h, a + n·h where n is the unit normal of a→b
    /// ([`perp`]); a square keeps |h| = |ab|.
    Rectangle {
        a: Point,
        b: Point,
        h: f64,
        #[serde(default)]
        square: bool,
    },
    /// Regular polygon of `n` sides, centre `c`, one vertex `v`.
    RegularPolygon { c: Point, v: Point, n: u32 },
    /// Circle of centre `c` through `rim` (the radius handle stays where it was put).
    Circle { c: Point, rim: Point },
    /// Ellipse of centre `c`, semi-axes `rx` (along `angle`) and `ry`.
    Ellipse { c: Point, rx: f64, ry: f64, angle: f64 },
    /// Cubic Bézier curve from `p0` to `p1` with control points `c0`, `c1`.
    Bezier {
        p0: Point,
        c0: Point,
        c1: Point,
        p1: Point,
        #[serde(default)]
        heads: Heads,
    },
    /// Quadratic Bézier curve (a parabola arc) from `p0` to `p1`, control point `c`.
    Quadratic { p0: Point, c: Point, p1: Point },
    /// Any polygon (`closed`) or polyline, drawn point by point; each point is a handle.
    Polygon { points: Vec<Point>, closed: bool },
    /// A marked point, drawn as a small cross (the tidy maths mode reads a dot as one).
    Point { p: Point },
    /// A graph (vertices and edges), drawn with the graph mode; see [`graph`].
    Graph(graph::Graph),
    /// A smooth curve through its points (a centripetal Catmull–Rom spline), each point a
    /// handle: the tidy maths mode makes one from a curve with several bends, such as the
    /// graph of a function with a few maxima and minima.
    Spline { points: Vec<Point> },
    #[cfg(feature = "advanced-shapes")]
    Parabola(conic::Parabola),
    #[cfg(feature = "advanced-shapes")]
    Hyperbola(conic::Hyperbola),
}

/// What dragging a handle does (for drawing it).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum HandleKind {
    /// A vertex or an end point: the figure follows it.
    Vertex,
    /// The centre: dragging it moves the whole figure.
    Centre,
    /// A size handle (radius, axis, extent).
    Size,
    /// A control point of a curve, or a focus.
    Control,
}

impl HandleKind {
    pub fn name(self) -> &'static str {
        match self {
            HandleKind::Vertex => "vertex",
            HandleKind::Centre => "centre",
            HandleKind::Size => "size",
            HandleKind::Control => "control",
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Handle {
    pub p: Point,
    pub kind: HandleKind,
}

/// Unit of a [`Value`].
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Unit {
    Cm,
    /// Square centimetres.
    Cm2,
    Deg,
    /// A whole number (sides of a polygon).
    Count,
    /// No unit (eccentricity).
    None,
}

impl Unit {
    pub fn name(self) -> &'static str {
        match self {
            Unit::Cm => "cm",
            Unit::Cm2 => "cm2",
            Unit::Deg => "deg",
            Unit::Count => "count",
            Unit::None => "",
        }
    }
}

/// One measure of a figure. `key` names it for the app (`radius`, `side_a`, …).
#[derive(Clone, Debug, PartialEq)]
pub struct Value {
    pub key: &'static str,
    pub value: f64,
    pub unit: Unit,
    /// Whether [`Figure::set_value`] takes it.
    pub editable: bool,
}

/// A construction line or point shown while a figure is edited (not stored).
#[derive(Clone, Debug, PartialEq)]
pub enum Guide {
    /// A marked point with a label (`A`, `F`, `O`).
    Point { p: Point, label: String },
    /// A dashed line from `a` to `b` with an optional label.
    Line { a: Point, b: Point, label: String },
}

/// Measures, equation and guides of a figure.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Info {
    pub values: Vec<Value>,
    /// Equation in the figure's own axes (centre or vertex at the origin, centimetres), if any.
    pub equation: String,
    pub guides: Vec<Guide>,
}

impl Info {
    fn val(&mut self, key: &'static str, value: f64, unit: Unit, editable: bool) {
        self.values.push(Value {
            key,
            value,
            unit,
            editable,
        });
    }
    fn cm(&mut self, key: &'static str, units: f64, editable: bool) {
        self.val(key, units / UNITS_PER_CM, Unit::Cm, editable);
    }
    fn cm2(&mut self, key: &'static str, units2: f64) {
        self.val(key, units2 / (UNITS_PER_CM * UNITS_PER_CM), Unit::Cm2, false);
    }
    fn point(&mut self, p: Point, label: &str) {
        self.guides.push(Guide::Point { p, label: label.into() });
    }
    fn line(&mut self, a: Point, b: Point, label: &str) {
        self.guides.push(Guide::Line {
            a,
            b,
            label: label.into(),
        });
    }
}

/// A centripetal Catmull–Rom spline through `points` (no overshoot or loops between close
/// points), sampled finely; the ends get a mirrored neighbour.
pub(crate) fn spline_path(points: &[Point]) -> Vec<Point> {
    let n = points.len();
    if n < 3 {
        return points.to_vec();
    }
    let at = |i: isize| -> Point {
        if i < 0 {
            let (a, b) = (points[0], points[1]);
            pt(2.0 * a.x - b.x, 2.0 * a.y - b.y)
        } else if i as usize >= n {
            let (a, b) = (points[n - 1], points[n - 2]);
            pt(2.0 * a.x - b.x, 2.0 * a.y - b.y)
        } else {
            points[i as usize]
        }
    };
    let mut out = vec![points[0]];
    for k in 0..n - 1 {
        let (p0, p1, p2, p3) = (
            at(k as isize - 1),
            at(k as isize),
            at(k as isize + 1),
            at(k as isize + 2),
        );
        let dt = |a: Point, b: Point| norm(sub(b, a)).sqrt().max(1e-6);
        let t0 = 0.0;
        let t1 = t0 + dt(p0, p1);
        let t2 = t1 + dt(p1, p2);
        let t3 = t2 + dt(p2, p3);
        let lerp = |a: Point, b: Point, ta: f64, tb: f64, t: f64| {
            let w = (t - ta) / (tb - ta);
            pt(a.x + (b.x - a.x) * w, a.y + (b.y - a.y) * w)
        };
        let steps = ((norm(sub(p2, p1)) / 3.0).ceil() as usize).clamp(8, 64);
        for j in 1..=steps {
            let t = t1 + (t2 - t1) * j as f64 / steps as f64;
            let a1 = lerp(p0, p1, t0, t1, t);
            let a2 = lerp(p1, p2, t1, t2, t);
            let a3 = lerp(p2, p3, t2, t3, t);
            let b1 = lerp(a1, a2, t0, t2, t);
            let b2 = lerp(a2, a3, t1, t3, t);
            out.push(lerp(b1, b2, t1, t2, t));
        }
    }
    out
}

/// A point's mark: a small × (about a millimetre across), two pieces.
fn point_cross(p: Point) -> Vec<Vec<Point>> {
    let r = 0.11 * UNITS_PER_CM;
    vec![
        vec![pt(p.x - r, p.y - r), pt(p.x + r, p.y + r)],
        vec![pt(p.x - r, p.y + r), pt(p.x + r, p.y - r)],
    ]
}

/// The shape kinds the tool can draw, in menu order. Advanced kinds come last.
pub fn kinds() -> Vec<(&'static str, bool)> {
    #[allow(unused_mut)]
    let mut v = vec![
        ("segment", false),
        ("arrow", false),
        ("double_arrow", false),
        ("triangle", false),
        ("right_triangle", false),
        ("square", false),
        ("rectangle", false),
        ("polygon", false),
        ("free_polygon", false),
        ("polyline", false),
        ("circle", false),
        ("ellipse", false),
        ("bezier", false),
        ("quadratic", false),
    ];
    #[cfg(feature = "advanced-shapes")]
    v.extend([("parabola", true), ("hyperbola", true)]);
    v
}

/// Angle of `d` in degrees, counter-clockwise from the x axis as on paper (y up).
fn paper_angle(d: V) -> f64 {
    (-d.1).atan2(d.0).to_degrees()
}

/// Interior angle at `p` of the corner q–p–r, in degrees.
fn corner(q: Point, p: Point, r: Point) -> f64 {
    let (u, v) = (sub(q, p), sub(r, p));
    let (lu, lv) = (norm(u), norm(v));
    if lu < 1e-9 || lv < 1e-9 {
        return 0.0;
    }
    (dot(u, v) / (lu * lv)).clamp(-1.0, 1.0).acos().to_degrees()
}

/// Arrowhead at `tip` coming from direction `from` (unit vector pointing along the line).
fn head(tip: Point, dir: V, size: f64) -> Vec<Point> {
    let back = (-dir.0, -dir.1);
    let w = 28f64.to_radians();
    vec![at(tip, rot(back, w), size), tip, at(tip, rot(back, -w), size)]
}

fn closed_path(mut v: Vec<Point>) -> Vec<Vec<Point>> {
    if let Some(f) = v.first().copied() {
        v.push(f);
    }
    vec![v]
}

fn head_size(len: f64) -> f64 {
    (len * 0.25).clamp(4.0, 16.0)
}

fn cubic(p0: Point, c0: Point, c1: Point, p1: Point, t: f64) -> Point {
    let u = 1.0 - t;
    let (a, b, c, d) = (u * u * u, 3.0 * u * u * t, 3.0 * u * t * t, t * t * t);
    pt(
        a * p0.x + b * c0.x + c * c1.x + d * p1.x,
        a * p0.y + b * c0.y + c * c1.y + d * p1.y,
    )
}

fn sample(n: usize, f: impl Fn(f64) -> Point) -> Vec<Point> {
    (0..=n).map(|i| f(i as f64 / n as f64)).collect()
}

fn polyline_len(pts: &[Point]) -> f64 {
    pts.windows(2).map(|w| norm(sub(w[1], w[0]))).sum()
}

/// Shoelace area of a closed polygon (absolute value).
fn area(pts: &[Point]) -> f64 {
    let n = pts.len();
    let s: f64 = (0..n)
        .map(|i| {
            let (a, b) = (pts[i], pts[(i + 1) % n]);
            a.x * b.y - b.x * a.y
        })
        .sum();
    s.abs() / 2.0
}

/// A, B, …, Z, then A1, B1, …
fn vertex_name(i: usize) -> String {
    let l = (b'A' + (i % 26) as u8) as char;
    if i < 26 {
        l.to_string()
    } else {
        format!("{l}{}", i / 26)
    }
}

/// Format a length in centimetres for an equation: two decimals, trailing zeros dropped.
pub(crate) fn num(cm: f64) -> String {
    let s = format!("{cm:.2}");
    let s = s.trim_end_matches('0').trim_end_matches('.');
    if s == "-0" {
        "0".into()
    } else {
        s.into()
    }
}

impl Figure {
    /// A polygon (`free_polygon`, at least 3 points) or polyline (`polyline`, at least 2)
    /// through `points` placed one by one. Points closer than 1 unit to the previous one
    /// are dropped.
    pub fn from_points(kind: &str, points: &[Point]) -> Option<Figure> {
        let mut pts: Vec<Point> = vec![];
        for p in points {
            let q = pt(p.x, p.y);
            if pts.last().is_none_or(|l| norm(sub(q, *l)) >= 1.0) {
                pts.push(q);
            }
        }
        let closed = match kind {
            "free_polygon" => true,
            "polyline" => false,
            _ => return None,
        };
        if closed && pts.len() > 3 && norm(sub(pts[0], pts[pts.len() - 1])) < 1.0 {
            pts.pop();
        }
        (pts.len() >= if closed { 3 } else { 2 }).then_some(Figure::Polygon { points: pts, closed })
    }

    /// Whether `kind` is drawn point by point ([`Figure::from_points`]) rather than by a drag.
    pub fn by_points(kind: &str) -> bool {
        matches!(kind, "free_polygon" | "polyline")
    }

    /// A figure drawn by dragging from `a` to `b` with the tool `kind` (one of [`kinds`]).
    /// `sides` is used by `polygon`. None when the drag is too short or the kind unknown.
    pub fn from_drag(kind: &str, a: Point, b: Point, sides: u32) -> Option<Figure> {
        let (a, b) = (pt(a.x, a.y), pt(b.x, b.y));
        let d = sub(b, a);
        if norm(d) < 2.0 {
            return None;
        }
        let (x0, x1, y0, y1) = (a.x.min(b.x), a.x.max(b.x), a.y.min(b.y), a.y.max(b.y));
        let sgn = |v: f64| if v < 0.0 { -1.0 } else { 1.0 };
        Some(match kind {
            "segment" => Figure::Segment {
                a,
                b,
                heads: Heads::None,
            },
            "arrow" => Figure::Segment {
                a,
                b,
                heads: Heads::End,
            },
            "double_arrow" => Figure::Segment {
                a,
                b,
                heads: Heads::Both,
            },
            "triangle" => {
                if x1 - x0 < 2.0 || y1 - y0 < 2.0 {
                    return None;
                }
                Figure::Triangle {
                    a: pt(x0, y1),
                    b: pt(x1, y1),
                    c: pt((x0 + x1) / 2.0, y0),
                }
            }
            "right_triangle" => {
                if d.0.abs() < 2.0 || d.1.abs() < 2.0 {
                    return None;
                }
                Figure::Triangle {
                    a,
                    b: pt(b.x, a.y),
                    c: pt(a.x, b.y),
                }
            }
            "rectangle" | "square" => {
                let square = kind == "square";
                let (mut w, mut h) = (d.0, d.1);
                if square {
                    let s = w.abs().max(h.abs());
                    (w, h) = (sgn(w) * s, sgn(h) * s);
                }
                if w.abs() < 2.0 || h.abs() < 2.0 {
                    return None;
                }
                // Side a→(a.x + w, a.y); the normal of that side is (0, sgn(w)).
                Figure::Rectangle {
                    a,
                    b: pt(a.x + w, a.y),
                    h: h * sgn(w),
                    square,
                }
            }
            "polygon" => Figure::RegularPolygon {
                c: a,
                v: b,
                n: sides.clamp(3, 24),
            },
            "circle" => Figure::Circle { c: a, rim: b },
            "ellipse" => {
                if x1 - x0 < 2.0 || y1 - y0 < 2.0 {
                    return None;
                }
                Figure::Ellipse {
                    c: mid(a, b),
                    rx: (x1 - x0) / 2.0,
                    ry: (y1 - y0) / 2.0,
                    angle: 0.0,
                }
            }
            "bezier" => {
                let n = perp(d);
                Figure::Bezier {
                    p0: a,
                    c0: at(at(a, d, 1.0 / 3.0), n, -1.0 / 3.0),
                    c1: at(at(a, d, 2.0 / 3.0), n, 1.0 / 3.0),
                    p1: b,
                    heads: Heads::None,
                }
            }
            "quadratic" => Figure::Quadratic {
                p0: a,
                c: at(mid(a, b), perp(d), -0.5),
                p1: b,
            },
            #[cfg(feature = "advanced-shapes")]
            "parabola" => Figure::Parabola(conic::Parabola::from_drag(a, b)?),
            #[cfg(feature = "advanced-shapes")]
            "hyperbola" => Figure::Hyperbola(conic::Hyperbola::from_drag(a, b)?),
            _ => return None,
        })
    }

    /// The tool kind that draws this figure (one of [`kinds`]).
    pub fn kind(&self) -> &'static str {
        match self {
            Figure::Segment { heads: Heads::None, .. } => "segment",
            Figure::Segment { heads: Heads::End, .. } => "arrow",
            Figure::Segment { heads: Heads::Both, .. } => "double_arrow",
            Figure::Triangle { .. } => "triangle",
            Figure::Rectangle { square: true, .. } => "square",
            Figure::Rectangle { .. } => "rectangle",
            Figure::RegularPolygon { .. } => "polygon",
            Figure::Circle { .. } => "circle",
            Figure::Ellipse { .. } => "ellipse",
            Figure::Bezier { .. } => "bezier",
            Figure::Quadratic { .. } => "quadratic",
            Figure::Polygon { closed: true, .. } => "free_polygon",
            Figure::Polygon { .. } => "polyline",
            Figure::Point { .. } => "point",
            Figure::Graph(_) => "graph",
            Figure::Spline { .. } => "spline",
            #[cfg(feature = "advanced-shapes")]
            Figure::Parabola(_) => "parabola",
            #[cfg(feature = "advanced-shapes")]
            Figure::Hyperbola(_) => "hyperbola",
        }
    }

    fn rect_corners(a: Point, b: Point, h: f64) -> [Point; 4] {
        let n = unit(perp(sub(b, a))).unwrap_or((0.0, 1.0));
        [a, b, at(b, n, h), at(a, n, h)]
    }

    fn polygon_vertices(c: Point, v: Point, n: u32) -> Vec<Point> {
        let r = sub(v, c);
        (0..n.max(3))
            .map(|k| at(c, rot(r, 2.0 * PI * k as f64 / n.max(3) as f64), 1.0))
            .collect()
    }

    fn ellipse_point(c: Point, rx: f64, ry: f64, angle: f64, t: f64) -> Point {
        let (s, co) = angle.sin_cos();
        let (ex, ey) = (rx * t.cos(), ry * t.sin());
        pt(c.x + ex * co - ey * s, c.y + ex * s + ey * co)
    }

    /// Corners of a triangle, rectangle or polygon (in order), else empty.
    pub fn vertices(&self) -> Vec<Point> {
        match self {
            Figure::Triangle { a, b, c } => vec![*a, *b, *c],
            Figure::Rectangle { a, b, h, .. } => Self::rect_corners(*a, *b, *h).to_vec(),
            Figure::RegularPolygon { c, v, n } => Self::polygon_vertices(*c, *v, *n),
            Figure::Polygon { points, closed: true } => points.clone(),
            _ => vec![],
        }
    }

    /// The outline as polylines (a figure can have several pieces: an arrow's heads, the two
    /// branches of a hyperbola). Closed outlines repeat their first point.
    pub fn paths(&self) -> Vec<Vec<Point>> {
        let closed = closed_path;
        match self {
            Figure::Segment { a, b, heads } => {
                let mut out = vec![vec![*a, *b]];
                if let Some(u) = unit(sub(*b, *a)) {
                    let s = head_size(norm(sub(*b, *a)));
                    if *heads != Heads::None {
                        out.push(head(*b, u, s));
                    }
                    if *heads == Heads::Both {
                        out.push(head(*a, (-u.0, -u.1), s));
                    }
                }
                out
            }
            Figure::Triangle { .. } | Figure::Rectangle { .. } | Figure::RegularPolygon { .. } => {
                closed(self.vertices())
            }
            Figure::Circle { c, rim } => {
                let r = norm(sub(*rim, *c));
                vec![sample(96, |t| Self::ellipse_point(*c, r, r, 0.0, t * 2.0 * PI))]
            }
            Figure::Ellipse { c, rx, ry, angle } => {
                vec![sample(96, |t| Self::ellipse_point(*c, *rx, *ry, *angle, t * 2.0 * PI))]
            }
            Figure::Bezier { p0, c0, c1, p1, heads } => {
                let curve = sample(64, |t| cubic(*p0, *c0, *c1, *p1, t));
                let s = head_size(polyline_len(&curve));
                let mut out = vec![curve];
                // Tangents at the ends (a control point on its end point: use the other one).
                let end_dir = unit(sub(*p1, *c1))
                    .or_else(|| unit(sub(*p1, *c0)))
                    .or_else(|| unit(sub(*p1, *p0)));
                let start_dir = unit(sub(*p0, *c0))
                    .or_else(|| unit(sub(*p0, *c1)))
                    .or_else(|| unit(sub(*p0, *p1)));
                if *heads != Heads::None {
                    if let Some(u) = end_dir {
                        out.push(head(*p1, u, s));
                    }
                }
                if *heads == Heads::Both {
                    if let Some(u) = start_dir {
                        out.push(head(*p0, u, s));
                    }
                }
                out
            }
            Figure::Quadratic { p0, c, p1 } => vec![sample(48, |t| {
                let u = 1.0 - t;
                pt(
                    u * u * p0.x + 2.0 * u * t * c.x + t * t * p1.x,
                    u * u * p0.y + 2.0 * u * t * c.y + t * t * p1.y,
                )
            })],
            Figure::Polygon { points, closed } => {
                if *closed {
                    closed_path(points.clone())
                } else {
                    vec![points.clone()]
                }
            }
            Figure::Point { p } => point_cross(*p),
            Figure::Graph(g) => g.paths(),
            Figure::Spline { points } => vec![spline_path(points)],
            #[cfg(feature = "advanced-shapes")]
            Figure::Parabola(p) => p.paths(),
            #[cfg(feature = "advanced-shapes")]
            Figure::Hyperbola(h) => h.paths(),
        }
    }

    /// The handles the user can drag, in the order [`Figure::drag`] numbers them.
    pub fn handles(&self) -> Vec<Handle> {
        let h = |p: Point, kind: HandleKind| Handle { p, kind };
        match self {
            Figure::Segment { a, b, .. } => vec![h(*a, HandleKind::Vertex), h(*b, HandleKind::Vertex)],
            Figure::Triangle { .. } | Figure::Rectangle { .. } => {
                self.vertices().into_iter().map(|p| h(p, HandleKind::Vertex)).collect()
            }
            Figure::RegularPolygon { c, v, .. } => vec![h(*c, HandleKind::Centre), h(*v, HandleKind::Vertex)],
            Figure::Circle { c, rim } => vec![h(*c, HandleKind::Centre), h(*rim, HandleKind::Size)],
            Figure::Ellipse { c, rx, ry, angle } => {
                let u = (angle.cos(), angle.sin());
                vec![
                    h(*c, HandleKind::Centre),
                    h(at(*c, u, *rx), HandleKind::Size),
                    h(at(*c, perp(u), *ry), HandleKind::Size),
                ]
            }
            Figure::Bezier { p0, c0, c1, p1, .. } => vec![
                h(*p0, HandleKind::Vertex),
                h(*c0, HandleKind::Control),
                h(*c1, HandleKind::Control),
                h(*p1, HandleKind::Vertex),
            ],
            Figure::Quadratic { p0, c, p1 } => vec![
                h(*p0, HandleKind::Vertex),
                h(*c, HandleKind::Control),
                h(*p1, HandleKind::Vertex),
            ],
            Figure::Polygon { points, .. } => points.iter().map(|p| h(*p, HandleKind::Vertex)).collect(),
            Figure::Point { p } => vec![h(*p, HandleKind::Centre)],
            Figure::Graph(g) => g.handles(),
            Figure::Spline { points } => points.iter().map(|p| h(*p, HandleKind::Vertex)).collect(),
            #[cfg(feature = "advanced-shapes")]
            Figure::Parabola(p) => p.handles(),
            #[cfg(feature = "advanced-shapes")]
            Figure::Hyperbola(hy) => hy.handles(),
        }
    }

    /// Move handle `i` to `q`. Returns false (and leaves the figure as it was) when the handle
    /// does not exist or the figure would collapse.
    pub fn drag(&mut self, i: usize, q: Point) -> bool {
        let q = pt(q.x, q.y);
        let before = self.clone();
        let ok = match self {
            Figure::Segment { a, b, .. } => match i {
                0 => {
                    *a = q;
                    true
                }
                1 => {
                    *b = q;
                    true
                }
                _ => false,
            },
            Figure::Triangle { a, b, c } => match i {
                0 => {
                    *a = q;
                    true
                }
                1 => {
                    *b = q;
                    true
                }
                2 => {
                    *c = q;
                    true
                }
                _ => false,
            },
            Figure::Rectangle { a, b, h, square } => {
                if i > 3 {
                    false
                } else {
                    // The opposite corner stays; the sides keep their directions.
                    let corners = Self::rect_corners(*a, *b, *h);
                    let o = corners[(i + 2) % 4];
                    let u = unit(sub(*b, *a)).unwrap_or((1.0, 0.0));
                    let n = perp(u);
                    let r = sub(q, o);
                    let (mut du, mut dn) = (dot(r, u), dot(r, n));
                    if *square {
                        let s = du.abs().max(dn.abs());
                        du = if du < 0.0 { -s } else { s };
                        dn = if dn < 0.0 { -s } else { s };
                    }
                    if du.abs() < 2.0 || dn.abs() < 2.0 {
                        false
                    } else {
                        *a = o;
                        *b = at(o, u, du);
                        // Normal of a→b is n·sign(du).
                        *h = dn * du.signum();
                        true
                    }
                }
            }
            Figure::RegularPolygon { c, v, .. } => match i {
                0 => {
                    let d = sub(q, *c);
                    *c = q;
                    *v = at(*v, d, 1.0);
                    true
                }
                1 => {
                    *v = q;
                    true
                }
                _ => false,
            },
            Figure::Circle { c, rim } => match i {
                0 => {
                    let d = sub(q, *c);
                    *c = q;
                    *rim = at(*rim, d, 1.0);
                    true
                }
                1 => {
                    *rim = q;
                    true
                }
                _ => false,
            },
            Figure::Ellipse { c, rx, ry, angle } => match i {
                0 => {
                    *c = q;
                    true
                }
                1 => {
                    let d = sub(q, *c);
                    *rx = norm(d);
                    *angle = d.1.atan2(d.0);
                    true
                }
                2 => {
                    *ry = norm(sub(q, *c));
                    true
                }
                _ => false,
            },
            Figure::Bezier { p0, c0, c1, p1, .. } => {
                match i {
                    0 => *p0 = q,
                    1 => *c0 = q,
                    2 => *c1 = q,
                    3 => *p1 = q,
                    _ => return false,
                }
                true
            }
            Figure::Quadratic { p0, c, p1 } => {
                match i {
                    0 => *p0 = q,
                    1 => *c = q,
                    2 => *p1 = q,
                    _ => return false,
                }
                true
            }
            Figure::Polygon { points, .. } => match points.get_mut(i) {
                Some(p) => {
                    *p = q;
                    true
                }
                None => false,
            },
            Figure::Spline { points } => match points.get_mut(i) {
                Some(p) => {
                    *p = q;
                    true
                }
                None => false,
            },
            Figure::Point { p } => {
                if i == 0 {
                    *p = q;
                }
                i == 0
            }
            Figure::Graph(g) => g.drag(i, q),
            #[cfg(feature = "advanced-shapes")]
            Figure::Parabola(p) => p.drag(i, q),
            #[cfg(feature = "advanced-shapes")]
            Figure::Hyperbola(hy) => hy.drag(i, q),
        };
        if !ok || self.degenerate() {
            *self = before;
            return false;
        }
        true
    }

    /// True when the figure has (almost) no size and could not be grabbed again.
    pub(crate) fn degenerate(&self) -> bool {
        let tiny = |d: V| norm(d) < 1.0;
        match self {
            Figure::Segment { a, b, .. } => tiny(sub(*b, *a)),
            Figure::Triangle { a, b, c } => tiny(sub(*b, *a)) && tiny(sub(*c, *a)),
            Figure::Rectangle { a, b, h, .. } => tiny(sub(*b, *a)) || h.abs() < 1.0,
            Figure::RegularPolygon { c, v, .. } | Figure::Circle { c, rim: v } => tiny(sub(*v, *c)),
            Figure::Ellipse { rx, ry, .. } => *rx < 1.0 || *ry < 1.0,
            Figure::Bezier { p0, p1, .. } | Figure::Quadratic { p0, p1, .. } => tiny(sub(*p1, *p0)),
            Figure::Polygon { points, .. } | Figure::Spline { points } => {
                let (x0, x1) = points
                    .iter()
                    .fold((f64::MAX, f64::MIN), |(a, b), p| (a.min(p.x), b.max(p.x)));
                let (y0, y1) = points
                    .iter()
                    .fold((f64::MAX, f64::MIN), |(a, b), p| (a.min(p.y), b.max(p.y)));
                (x1 - x0).max(y1 - y0) < 1.0
            }
            Figure::Point { .. } => false,
            Figure::Graph(g) => g.degenerate(),
            #[cfg(feature = "advanced-shapes")]
            Figure::Parabola(p) => p.degenerate(),
            #[cfg(feature = "advanced-shapes")]
            Figure::Hyperbola(h) => h.degenerate(),
        }
    }

    /// Map every defining point through `f`, which must be a similarity of ratio `scale`
    /// that turns by `angle` radians (no reflection).
    pub fn map(&mut self, f: &dyn Fn(Point) -> Point, scale: f64, angle: f64) {
        let m = |p: &mut Point| *p = f(*p);
        match self {
            Figure::Segment { a, b, .. } => {
                m(a);
                m(b);
            }
            Figure::Triangle { a, b, c } => {
                m(a);
                m(b);
                m(c);
            }
            Figure::Rectangle { a, b, h, .. } => {
                m(a);
                m(b);
                *h *= scale;
            }
            Figure::RegularPolygon { c, v, .. } | Figure::Circle { c, rim: v } => {
                m(c);
                m(v);
            }
            Figure::Ellipse { c, rx, ry, angle: a } => {
                m(c);
                *rx *= scale;
                *ry *= scale;
                *a += angle;
            }
            Figure::Bezier { p0, c0, c1, p1, .. } => {
                m(p0);
                m(c0);
                m(c1);
                m(p1);
            }
            Figure::Quadratic { p0, c, p1 } => {
                m(p0);
                m(c);
                m(p1);
            }
            Figure::Polygon { points, .. } => points.iter_mut().for_each(m),
            Figure::Point { p } => m(p),
            Figure::Graph(g) => g.map(f, scale, angle),
            Figure::Spline { points } => points.iter_mut().for_each(m),
            #[cfg(feature = "advanced-shapes")]
            Figure::Parabola(p) => p.map(f, scale),
            #[cfg(feature = "advanced-shapes")]
            Figure::Hyperbola(h) => h.map(f, scale, angle),
        }
    }

    pub fn translate(&mut self, dx: f64, dy: f64) {
        self.map(&|p| pt(p.x + dx, p.y + dy), 1.0, 0.0);
    }

    /// Points other shapes snap to: vertices, ends, centres and side midpoints.
    pub fn key_points(&self) -> Vec<Point> {
        let mut v: Vec<Point> = match self {
            Figure::Bezier { p0, p1, .. } | Figure::Quadratic { p0, p1, .. } => vec![*p0, *p1],
            Figure::Graph(g) => return g.vertices.iter().map(|v| v.p).collect(),
            _ => self
                .handles()
                .into_iter()
                .filter(|h| h.kind != HandleKind::Size)
                .map(|h| h.p)
                .collect(),
        };
        let vs = self.vertices();
        for i in 0..vs.len() {
            v.push(mid(vs[i], vs[(i + 1) % vs.len()]));
        }
        if let Figure::Segment { a, b, .. } = self {
            v.push(mid(*a, *b));
        }
        if let Figure::Polygon { points, closed: false } = self {
            for w in points.windows(2) {
                v.push(mid(w[0], w[1]));
            }
        }
        if let Figure::Rectangle { .. } = self {
            v.push(mid(vs[0], vs[2]));
        }
        v
    }

    /// The circle of a circle figure: centre and radius.
    pub fn as_circle(&self) -> Option<(Point, f64)> {
        match self {
            Figure::Circle { c, rim } => Some((*c, norm(sub(*rim, *c)))),
            _ => None,
        }
    }

    /// Measures, and with `advanced` (and the `advanced-shapes` feature) the parameters of
    /// conics: foci, eccentricity, equation and directrices.
    pub fn info(&self, advanced: bool) -> Info {
        let mut i = Info::default();
        let label_vertices = |i: &mut Info, vs: &[Point], names: &[&str]| {
            for (p, name) in vs.iter().zip(names) {
                i.point(*p, name);
            }
        };
        match self {
            Figure::Segment { a, b, .. } => {
                i.cm("length", norm(sub(*b, *a)), true);
                i.val("angle", paper_angle(sub(*b, *a)), Unit::Deg, true);
                i.point(*a, "A");
                i.point(*b, "B");
            }
            Figure::Triangle { a, b, c } => {
                i.cm("side_a", norm(sub(*c, *b)), false);
                i.cm("side_b", norm(sub(*a, *c)), false);
                i.cm("side_c", norm(sub(*b, *a)), false);
                i.val("angle_a", corner(*b, *a, *c), Unit::Deg, false);
                i.val("angle_b", corner(*a, *b, *c), Unit::Deg, false);
                i.val("angle_c", corner(*a, *c, *b), Unit::Deg, false);
                i.cm(
                    "perimeter",
                    norm(sub(*c, *b)) + norm(sub(*a, *c)) + norm(sub(*b, *a)),
                    false,
                );
                i.cm2("area", area(&[*a, *b, *c]));
                label_vertices(&mut i, &[*a, *b, *c], &["A", "B", "C"]);
            }
            Figure::Rectangle { a, b, h, square } => {
                let w = norm(sub(*b, *a));
                if *square {
                    i.cm("side", w, true);
                } else {
                    i.cm("width", w, true);
                    i.cm("height", h.abs(), true);
                }
                i.cm("perimeter", 2.0 * (w + h.abs()), false);
                i.cm2("area", w * h.abs());
                i.cm("diagonal", w.hypot(*h), false);
                let vs = self.vertices();
                label_vertices(&mut i, &vs, &["A", "B", "C", "D"]);
            }
            Figure::RegularPolygon { c, v, n } => {
                let r = norm(sub(*v, *c));
                let k = *n as f64;
                let side = 2.0 * r * (PI / k).sin();
                i.val("sides", k, Unit::Count, true);
                i.cm("side", side, true);
                i.cm("radius", r, true);
                i.cm("apothem", r * (PI / k).cos(), false);
                i.val("interior_angle", 180.0 * (k - 2.0) / k, Unit::Deg, false);
                i.cm("perimeter", side * k, false);
                i.cm2("area", area(&self.vertices()));
                i.point(*c, "O");
            }
            Figure::Circle { c, rim } => {
                let r = norm(sub(*rim, *c));
                i.cm("radius", r, true);
                i.cm("diameter", 2.0 * r, true);
                i.cm("circumference", 2.0 * PI * r, false);
                i.cm2("area", PI * r * r);
                i.point(*c, "O");
                if advanced {
                    i.val("eccentricity", 0.0, Unit::None, false);
                    i.equation = format!("x² + y² = {}²", num(r / UNITS_PER_CM));
                }
            }
            Figure::Ellipse { c, rx, ry, angle } => {
                i.cm("axis_a", *rx, true);
                i.cm("axis_b", *ry, true);
                // Ramanujan's approximation of the perimeter.
                let (a, b) = (*rx, *ry);
                let hh = ((a - b) / (a + b)).powi(2);
                i.cm(
                    "perimeter",
                    PI * (a + b) * (1.0 + 3.0 * hh / (10.0 + (4.0 - 3.0 * hh).sqrt())),
                    false,
                );
                i.cm2("area", PI * a * b);
                i.point(*c, "O");
                #[cfg(feature = "advanced-shapes")]
                if advanced {
                    conic::ellipse_extras(&mut i, *c, *rx, *ry, *angle);
                }
                let _ = angle;
            }
            Figure::Bezier { p0, c0, c1, p1, .. } => {
                i.cm("length", polyline_len(&self.paths()[0]), false);
                i.line(*p0, *c0, "");
                i.line(*p1, *c1, "");
            }
            Figure::Quadratic { p0, c, p1 } => {
                i.cm("length", polyline_len(&self.paths()[0]), false);
                i.line(*p0, *c, "");
                i.line(*p1, *c, "");
            }
            Figure::Polygon { points, closed } => {
                let path = &self.paths()[0];
                if *closed {
                    i.val("sides", points.len() as f64, Unit::Count, false);
                    i.cm("perimeter", polyline_len(path), false);
                    i.cm2("area", area(points));
                } else {
                    i.val("segments", (points.len() - 1) as f64, Unit::Count, false);
                    i.cm("length", polyline_len(path), false);
                }
                let names: Vec<String> = (0..points.len()).map(vertex_name).collect();
                let refs: Vec<&str> = names.iter().map(String::as_str).collect();
                label_vertices(&mut i, points, &refs);
            }
            Figure::Point { p } => i.point(*p, "A"),
            Figure::Graph(g) => g.info(&mut i),
            Figure::Spline { points } => {
                i.cm("length", polyline_len(&spline_path(points)), false);
                for p in points {
                    i.point(*p, "");
                }
            }
            #[cfg(feature = "advanced-shapes")]
            Figure::Parabola(p) => p.info(&mut i, advanced),
            #[cfg(feature = "advanced-shapes")]
            Figure::Hyperbola(h) => h.info(&mut i, advanced),
        }
        #[cfg(not(feature = "advanced-shapes"))]
        let _ = advanced;
        i
    }

    /// Set the measure `key` (as [`Figure::info`] names it, in its unit) to `value`. Returns
    /// false when the key is not editable for this figure or the value is out of range.
    pub fn set_value(&mut self, key: &str, value: f64) -> bool {
        if !value.is_finite() {
            return false;
        }
        let len = value * UNITS_PER_CM;
        let before = self.clone();
        let ok = match (&mut *self, key) {
            (Figure::Segment { a, b, .. }, "length") if len >= 1.0 => {
                let u = unit(sub(*b, *a)).unwrap_or((1.0, 0.0));
                *b = at(*a, u, len);
                true
            }
            (Figure::Segment { a, b, .. }, "angle") => {
                let l = norm(sub(*b, *a));
                let t = value.to_radians();
                *b = pt(a.x + l * t.cos(), a.y - l * t.sin());
                true
            }
            (Figure::Rectangle { a, b, h, square: false }, "width") if len >= 1.0 => {
                let u = unit(sub(*b, *a)).unwrap_or((1.0, 0.0));
                *b = at(*a, u, len);
                let _ = h;
                true
            }
            (Figure::Rectangle { h, square: false, .. }, "height") if len >= 1.0 => {
                *h = len * if *h < 0.0 { -1.0 } else { 1.0 };
                true
            }
            (Figure::Rectangle { a, b, h, square: true }, "side") if len >= 1.0 => {
                let u = unit(sub(*b, *a)).unwrap_or((1.0, 0.0));
                *b = at(*a, u, len);
                *h = len * if *h < 0.0 { -1.0 } else { 1.0 };
                true
            }
            (Figure::RegularPolygon { n, .. }, "sides") => {
                let k = value.round();
                if (3.0..=24.0).contains(&k) {
                    *n = k as u32;
                    true
                } else {
                    false
                }
            }
            (Figure::RegularPolygon { c, v, n }, "side" | "radius") if len >= 1.0 => {
                let r = if key == "side" {
                    len / (2.0 * (PI / *n as f64).sin())
                } else {
                    len
                };
                let u = unit(sub(*v, *c)).unwrap_or((0.0, -1.0));
                *v = at(*c, u, r);
                true
            }
            (Figure::Circle { c, rim }, "radius" | "diameter") if len >= 1.0 => {
                let r = if key == "diameter" { len / 2.0 } else { len };
                let u = unit(sub(*rim, *c)).unwrap_or((1.0, 0.0));
                *rim = at(*c, u, r);
                true
            }
            (Figure::Ellipse { rx, .. }, "axis_a") if len >= 1.0 => {
                *rx = len;
                true
            }
            (Figure::Ellipse { ry, .. }, "axis_b") if len >= 1.0 => {
                *ry = len;
                true
            }
            #[cfg(feature = "advanced-shapes")]
            (Figure::Parabola(p), k) => p.set_value(k, value),
            #[cfg(feature = "advanced-shapes")]
            (Figure::Hyperbola(h), k) => h.set_value(k, value),
            _ => false,
        };
        if !ok || self.degenerate() {
            *self = before;
            return false;
        }
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn close(a: f64, b: f64) -> bool {
        (a - b).abs() < 1e-6
    }

    #[test]
    fn every_kind_draws_and_round_trips_json() {
        for (k, _) in kinds() {
            if Figure::by_points(k) {
                continue;
            }
            let f = Figure::from_drag(k, pt(100.0, 100.0), pt(220.0, 180.0), 5).expect(k);
            assert_eq!(f.kind(), if k == "right_triangle" { "triangle" } else { k });
            assert!(f.paths().iter().all(|p| p.len() >= 2), "{k}");
            let json = serde_json::to_string(&f).unwrap();
            let back: Figure = serde_json::from_str(&json).unwrap();
            assert_eq!(back, f, "{k}");
            assert!(!f.handles().is_empty());
            let shape = crate::Shape::Figure(f.clone());
            let json = serde_json::to_string(&shape).unwrap();
            assert!(json.starts_with(r#"{"kind":"figure","fig":"#), "{json}");
            assert_eq!(serde_json::from_str::<crate::Shape>(&json).unwrap(), shape);
        }
        assert!(Figure::from_drag("circle", pt(0.0, 0.0), pt(0.5, 0.0), 0).is_none());
        assert!(Figure::from_drag("nope", pt(0.0, 0.0), pt(50.0, 0.0), 0).is_none());
    }

    #[test]
    fn triangle_vertex_drag_moves_only_that_vertex() {
        let mut f = Figure::from_drag("triangle", pt(0.0, 0.0), pt(100.0, 80.0), 0).unwrap();
        let before = f.vertices();
        assert!(f.drag(2, pt(10.0, -40.0)));
        let after = f.vertices();
        assert_eq!(after[0], before[0]);
        assert_eq!(after[1], before[1]);
        assert_eq!(after[2], pt(10.0, -40.0));
        let info = f.info(false);
        let sum: f64 = info
            .values
            .iter()
            .filter(|v| v.key.starts_with("angle_"))
            .map(|v| v.value)
            .sum();
        assert!(close(sum, 180.0));
    }

    #[test]
    fn square_stays_square_when_a_corner_moves() {
        let mut f = Figure::from_drag("square", pt(0.0, 0.0), pt(100.0, 60.0), 0).unwrap();
        let vs = f.vertices();
        assert!(close(norm(sub(vs[1], vs[0])), 100.0));
        assert!(close(norm(sub(vs[3], vs[0])), 100.0));
        assert!(f.drag(2, pt(150.0, 70.0)));
        let vs = f.vertices();
        let s = norm(sub(vs[1], vs[0]));
        assert!(close(norm(sub(vs[2], vs[1])), s));
        assert!(close(s, 150.0));
        // The corner opposite the dragged one did not move.
        assert!(vs.contains(&pt(0.0, 0.0)));
    }

    #[test]
    fn rectangle_corner_drag_keeps_opposite_corner_and_directions() {
        let mut f = Figure::from_drag("rectangle", pt(0.0, 0.0), pt(100.0, 50.0), 0).unwrap();
        assert!(f.drag(2, pt(120.0, 80.0)));
        let vs = f.vertices();
        assert!(vs.contains(&pt(0.0, 0.0)));
        assert!(vs.contains(&pt(120.0, 80.0)));
        assert!(vs.contains(&pt(120.0, 0.0)));
        assert!(vs.contains(&pt(0.0, 80.0)));
        // Dragged through the opposite corner: flips, still a rectangle.
        assert!(f.drag(0, pt(-30.0, -20.0)) || f.drag(1, pt(-30.0, -20.0)));
        let a = area(&f.vertices());
        assert!(a > 100.0);
    }

    #[test]
    fn regular_polygon_values() {
        let mut f = Figure::from_drag("polygon", pt(0.0, 0.0), pt(0.0, -UNITS_PER_CM * 2.0), 6).unwrap();
        let info = f.info(false);
        let side = info.values.iter().find(|v| v.key == "side").unwrap().value;
        assert!(close(side, 2.0), "hexagon side = radius");
        assert!(f.set_value("sides", 4.0));
        assert_eq!(f.vertices().len(), 4);
        assert!(f.set_value("side", 3.0));
        let vs = f.vertices();
        assert!(close(norm(sub(vs[1], vs[0])) / UNITS_PER_CM, 3.0));
        assert!(!f.set_value("sides", 2.0));
    }

    #[test]
    fn circle_and_segment_values() {
        let mut c = Figure::from_drag("circle", pt(50.0, 50.0), pt(60.0, 50.0), 0).unwrap();
        assert!(c.set_value("radius", 2.5));
        assert!(close(c.as_circle().unwrap().1 / UNITS_PER_CM, 2.5));
        assert!(c.set_value("diameter", 4.0));
        assert!(close(c.as_circle().unwrap().1 / UNITS_PER_CM, 2.0));
        assert!(!c.set_value("radius", 0.0));
        let mut s = Figure::from_drag("arrow", pt(0.0, 0.0), pt(10.0, 0.0), 0).unwrap();
        assert!(s.set_value("angle", 90.0));
        assert!(s.set_value("length", 5.0));
        let Figure::Segment { b, .. } = s else { panic!() };
        assert!(
            close(b.x, 0.0) && close(b.y, -5.0 * UNITS_PER_CM),
            "90° points up on paper"
        );
        assert_eq!(s.paths().len(), 2, "shaft and head");
    }

    #[test]
    fn similarity_maps_figures_exactly() {
        let mut e = Figure::from_drag("ellipse", pt(0.0, 0.0), pt(100.0, 50.0), 0).unwrap();
        let (s, a) = (2.0, PI / 2.0);
        let f = move |p: Point| {
            let r = rot((p.x, p.y), a);
            pt(r.0 * s, r.1 * s)
        };
        let before: Vec<Point> = e.paths()[0].iter().map(|p| f(*p)).collect();
        e.map(&f, s, a);
        for (p, q) in before.iter().zip(&e.paths()[0]) {
            assert!(norm(sub(*p, *q)) < 1e-6);
        }
    }

    #[test]
    fn free_polygon_and_polyline() {
        let pts = [
            pt(0.0, 0.0),
            pt(100.0, 0.0),
            pt(100.0, 0.5),
            pt(120.0, 80.0),
            pt(10.0, 90.0),
        ];
        let mut p = Figure::from_points("free_polygon", &pts).unwrap();
        let Figure::Polygon { points, closed } = &p else {
            panic!()
        };
        assert!(*closed);
        assert_eq!(points.len(), 4, "near-duplicate point dropped");
        assert_eq!(p.handles().len(), 4);
        assert!(p.drag(3, pt(0.0, 100.0)));
        assert_eq!(p.paths()[0].len(), 5, "closed outline repeats its start");
        let l = Figure::from_points("polyline", &pts[..2]).unwrap();
        assert_eq!(l.kind(), "polyline");
        assert!(Figure::from_points("free_polygon", &pts[..2]).is_none());
        assert!(Figure::by_points("polyline") && !Figure::by_points("triangle"));
    }

    #[test]
    fn bezier_handles_move_curve() {
        let mut b = Figure::from_drag("bezier", pt(0.0, 0.0), pt(90.0, 0.0), 0).unwrap();
        assert_eq!(b.handles().len(), 4);
        assert!(b.drag(1, pt(0.0, 90.0)));
        let p = &b.paths()[0];
        assert_eq!(p[0], pt(0.0, 0.0));
        assert_eq!(*p.last().unwrap(), pt(90.0, 0.0));
        assert!(p.iter().any(|q| q.y > 10.0));
        assert!(!b.drag(9, pt(0.0, 0.0)));
        assert!(!b.drag(3, pt(0.0, 0.0)), "collapsing the curve is refused");
    }
}
