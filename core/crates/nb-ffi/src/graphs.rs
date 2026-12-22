//! Graph mode (graph theory): graphs of vertices and edges, built and edited on the page.
//! The graph engine (model, drawing, layouts, ready graphs, TikZ) is `nb_recog::figure::graph`;
//! a graph is stored like any drawn figure (a stroke whose ink is its drawing, see `shapes.rs`),
//! so the basic app shows, moves and exports graphs, and the optional module "Graphs" (Android)
//! is what builds and edits them through the calls here.
//!
//! Vertices are numbered from 0 in the order they were added; a graph's handles (for
//! `figure_drag` / `figure_drop` and `graph_drag`) are its vertices, then its edges.

use crate::shapes::{figure_item, snapper, stroke_of};
use crate::{item_key, new_id, render_stroke, GeometryKind, InkTool, PageDoc, RenderItem, State};
use nb_ink::Point;
use nb_model::{Content, Dash, DashScale, Interp, Item, Op, Stroke};
use nb_recog::figure::graph::{Brush, Graph, Line, Shape, Tip, DEFAULT_BEND};
use nb_recog::figure::Figure;
use nb_recog::snap::SnapKind;

/// A vertex as the graph mode shows it.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct GraphVertex {
    pub x: f32,
    pub y: f32,
    pub hollow: bool,
    pub degree: u32,
    /// `round`, `square`, `diamond` or `plain` (the label alone).
    pub shape: String,
    /// Size relative to the graph's vertices (1 = normal).
    pub size: f32,
    pub label: String,
}

/// An edge as the graph mode shows it; (hx, hy) is its handle (the middle, or a loop's tip).
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct GraphEdge {
    pub u: u32,
    pub v: u32,
    pub hx: f32,
    pub hy: f32,
    pub curved: bool,
    /// There is a tip at the second vertex (`head` is not `none`).
    pub directed: bool,
    pub is_loop: bool,
    /// `solid`, `dashed`, `dotted`, `double` or `wavy`.
    pub line: String,
    /// `none`, `arrow`, `filled`, `double`, `hook`, `bar` or `circle`.
    pub head: String,
    pub tail: String,
    pub label: String,
    /// The side of the edge its label is on: 1 left of the direction on screen, -1 right.
    pub side: i32,
}

/// What new vertices and edges of the graph mode get: the keys are those of [`GraphVertex`]
/// and [`GraphEdge`]. A `head` other than `none` makes new edges directed with that tip.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct GraphBrush {
    pub shape: String,
    pub size: f32,
    pub line: String,
    pub head: String,
    pub tail: String,
}

impl GraphBrush {
    fn core(&self, hollow: bool) -> Brush {
        Brush {
            hollow,
            shape: Shape::from_key(&self.shape).unwrap_or_default(),
            size: (self.size as f64).clamp(0.4, 4.0),
            line: Line::from_key(&self.line).unwrap_or_default(),
            head: Tip::from_key(&self.head).unwrap_or_default(),
            tail: Tip::from_key(&self.tail).unwrap_or_default(),
        }
    }
}

/// A graph on the page (or as it would be during a drag).
#[derive(uniffi::Record, Clone, Debug)]
pub struct GraphView {
    pub item: RenderItem,
    pub vertices: Vec<GraphVertex>,
    pub edges: Vec<GraphEdge>,
    /// Radius of every vertex, page units.
    pub radius: f32,
}

/// What is under a point: a graph, and one of its vertices or edges (-1: none).
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct GraphHit {
    pub id: String,
    pub vertex: i32,
    pub edge: i32,
}

fn graph_stroke(g: Graph, tool: nb_model::Tool, color: u32, width: f64) -> Stroke {
    // Graphs are always drawn solid: a dashed pen would cut vertices into pieces.
    stroke_of(Figure::Graph(g), tool, color, width, Dash::Solid, DashScale::default())
}

fn view(key: &str, s: &Stroke) -> Option<GraphView> {
    let Some(Figure::Graph(g)) = s.interp.as_ref()?.shape.figure() else {
        return None;
    };
    let mut item = render_stroke(key.to_string(), s);
    item.kind = GeometryKind::Line;
    let deg = g.degrees();
    Some(GraphView {
        item,
        vertices: g
            .vertices
            .iter()
            .zip(deg)
            .map(|(v, d)| GraphVertex {
                x: v.p.x as f32,
                y: v.p.y as f32,
                hollow: v.hollow,
                degree: d as u32,
                shape: v.shape.key().into(),
                size: v.size as f32,
                label: v.label.clone(),
            })
            .collect(),
        edges: g
            .edges
            .iter()
            .enumerate()
            .map(|(i, e)| {
                let h = g.edge_handle(i);
                GraphEdge {
                    u: e.u as u32,
                    v: e.v as u32,
                    hx: h.x as f32,
                    hy: h.y as f32,
                    curved: e.bend != 0.0,
                    directed: e.head_tip() != Tip::None,
                    is_loop: e.is_loop(),
                    line: e.line.key().into(),
                    head: e.head_tip().key().into(),
                    tail: e.tail.key().into(),
                    label: e.label.clone(),
                    side: e.side as i32,
                }
            })
            .collect(),
        radius: g.r as f32,
    })
}

/// The graph `id` with its stroke.
fn graph_item<'a>(st: &'a State, id: &str) -> Option<(&'a Stroke, &'a Graph)> {
    let (_, s, f) = figure_item(st, id)?;
    match f {
        Figure::Graph(g) => Some((s, g)),
        _ => None,
    }
}

/// Graphs on the page that can be edited, topmost first.
fn graphs(st: &State) -> Vec<(String, &Graph)> {
    let page = st.doc.page();
    page.drawing_order()
        .into_iter()
        .rev()
        .filter(|it| page.is_editable(&it.id))
        .filter_map(|it| match &it.content {
            Content::Stroke(Stroke {
                interp: Some(Interp { shape, show: true }),
                ..
            }) => match shape.figure() {
                Some(Figure::Graph(g)) => Some((it.id.clone(), g)),
                _ => None,
            },
            _ => None,
        })
        .collect()
}

fn snapped(st: &State, skip: Option<&str>, p: Point, snap: bool, radius: f64) -> Point {
    if !snap {
        return p;
    }
    match snapper(st, skip, radius).point(p) {
        (q, SnapKind::Point | SnapKind::Grid) => Point::xy(q.x, q.y),
        _ => p,
    }
}

fn write(st: &mut State, id: &str, s: &Stroke, g: Graph) -> bool {
    let item = Item {
        id: id.to_string(),
        content: Content::Stroke(graph_stroke(g, s.tool, s.color, s.width)),
    };
    let op = Op::update(st.doc.page(), vec![item]);
    st.commit(op)
}

fn add_new(st: &mut State, g: Graph, tool: InkTool, color: u32, width: f64) -> Option<String> {
    st.seq += 1;
    let id = new_id(st.seq);
    let item = Item {
        id: id.clone(),
        content: Content::Stroke(graph_stroke(g, tool.model(), color, width)),
    };
    let op = Op::add(st.doc.page(), vec![item]);
    st.commit(op).then_some(id)
}

/// Change graph `id` with `f` (one undo step); a graph left without vertices is removed.
fn edit(st: &mut State, id: &str, f: impl FnOnce(&mut Graph) -> bool) -> bool {
    let Some((s, g)) = graph_item(st, id) else {
        return false;
    };
    let (s, mut g) = (s.clone(), g.clone());
    let before = g.clone();
    if !f(&mut g) || g == before {
        // Nothing changed: no undo step.
        return false;
    }
    if g.vertices.is_empty() {
        let op = Op::remove(st.doc.page(), &[id]);
        return st.commit(op);
    }
    write(st, id, &s, g)
}

/// The graph kinds `insert_graph` takes, in menu order, and whether each needs a second count.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct GraphPreset {
    /// `complete`, `cycle`, `path`, `complete_bipartite`, `star`, `wheel`, `cube`, `petersen`.
    pub key: String,
    /// The default count(s): `n` for K_n, C_n, P_n, a star's leaves, a wheel's spokes;
    /// `m` for K_{n,m}. 0: the graph has no count.
    pub n: u32,
    pub m: u32,
}

#[uniffi::export]
pub fn graph_presets() -> Vec<GraphPreset> {
    [
        ("complete", 5, 0),
        ("cycle", 6, 0),
        ("path", 5, 0),
        ("complete_bipartite", 3, 3),
        ("star", 5, 0),
        ("wheel", 6, 0),
        ("cube", 0, 0),
        ("petersen", 0, 0),
    ]
    .into_iter()
    .map(|(k, n, m)| GraphPreset { key: k.into(), n, m })
    .collect()
}

#[uniffi::export]
impl PageDoc {
    /// The graph `id` with its vertices and edges, or nothing when it is not a graph.
    pub fn graph_view(&self, id: String) -> Option<GraphView> {
        let st = self.state.lock().unwrap();
        let (i, s, _) = figure_item(&st, &id)?;
        view(&item_key(&st.doc.page().items[i]), s)
    }

    /// The topmost graph with a vertex within `radius` of (x, y), else with an edge (its line
    /// or its handle) there. Vertices of any graph come before edges.
    pub fn graph_at(&self, x: f64, y: f64, radius: f64) -> Option<GraphHit> {
        let st = self.state.lock().unwrap();
        let p = Point::xy(x, y);
        let all = graphs(&st);
        all.iter()
            .find_map(|(id, g)| {
                g.vertex_at(p, radius).map(|v| GraphHit {
                    id: id.clone(),
                    vertex: v as i32,
                    edge: -1,
                })
            })
            .or_else(|| {
                all.iter().find_map(|(id, g)| {
                    g.edge_at(p, radius).map(|e| GraphHit {
                        id: id.clone(),
                        vertex: -1,
                        edge: e as i32,
                    })
                })
            })
    }

    /// A vertex at (x, y), snapped to the grid and other shapes' points with `snap`, added to
    /// graph `id`, or to a new graph drawn with this pen when `id` is none or not a graph.
    /// One undo step. Returns the graph and the new vertex.
    #[allow(clippy::too_many_arguments)]
    pub fn graph_add_vertex(
        &self,
        id: Option<String>,
        x: f64,
        y: f64,
        hollow: bool,
        brush: GraphBrush,
        snap: bool,
        snap_radius: f64,
        tool: InkTool,
        color: u32,
        width: f64,
    ) -> Option<GraphHit> {
        let mut st = self.state.lock().unwrap();
        let brush = brush.core(hollow);
        let id = id.filter(|i| graph_item(&st, i).is_some());
        let p = snapped(&st, None, Point::xy(x, y), snap, snap_radius);
        match id {
            Some(id) => {
                let mut v = 0;
                edit(&mut st, &id, |g| {
                    v = g.add_vertex_with(p, &brush);
                    true
                })
                .then_some(GraphHit {
                    id,
                    vertex: v as i32,
                    edge: -1,
                })
            }
            None => {
                let mut g = Graph::new(width);
                g.add_vertex_with(p, &brush);
                let id = add_new(&mut st, g, tool, color, width)?;
                Some(GraphHit {
                    id,
                    vertex: 0,
                    edge: -1,
                })
            }
        }
    }

    /// An edge from vertex `u` of graph `id` to vertex `to_vertex` of graph `to_id` (the same
    /// graph, or another one, which then joins this one), or, with `to_vertex` -1, to a new
    /// vertex at (x, y) (snapped with `snap`). `u` to itself is a loop. Straight unless
    /// `curved`; parallel edges spread apart by themselves. One undo step. Returns the graph
    /// and the new edge (with `vertex` the edge's far end).
    #[allow(clippy::too_many_arguments)]
    pub fn graph_connect(
        &self,
        id: String,
        u: u32,
        to_id: Option<String>,
        to_vertex: i32,
        x: f64,
        y: f64,
        hollow: bool,
        curved: bool,
        directed: bool,
        brush: GraphBrush,
        snap: bool,
        snap_radius: f64,
    ) -> Option<GraphHit> {
        let mut st = self.state.lock().unwrap();
        let brush = brush.core(hollow);
        let (s, g) = graph_item(&st, &id)?;
        let (s, mut g) = (s.clone(), g.clone());
        let u = u as usize;
        if u >= g.vertices.len() {
            return None;
        }
        let other = to_id.filter(|t| *t != id && to_vertex >= 0);
        let mut remove: Option<String> = None;
        let v = if let Some(t) = other {
            let (_, h) = graph_item(&st, &t)?;
            if to_vertex as usize >= h.vertices.len() {
                return None;
            }
            let off = g.merge(h);
            remove = Some(t);
            off + to_vertex as usize
        } else if to_vertex >= 0 {
            to_vertex as usize
        } else {
            let p = snapped(&st, Some(&id), Point::xy(x, y), snap, snap_radius);
            g.add_vertex_with(p, &brush)
        };
        let e = g.add_edge(u, v, curved, directed)?;
        g.style_edge(e, &brush);
        let item = Item {
            id: id.clone(),
            content: Content::Stroke(graph_stroke(g, s.tool, s.color, s.width)),
        };
        let update = Op::update(st.doc.page(), vec![item]);
        let op = match remove {
            Some(t) => Op::Batch(vec![update, Op::remove(st.doc.page(), &[t.as_str()])]),
            None => update,
        };
        st.commit(op).then_some(GraphHit {
            id,
            vertex: v as i32,
            edge: e as i32,
        })
    }

    /// While handle `handle` of graph `id` is dragged to (x, y) (a vertex: moved, its edges
    /// following; an edge: bent, or a loop turned): the graph as it would be. Vertices snap
    /// with `snap`; edges straighten when dragged back near the straight line.
    pub fn graph_drag(
        &self,
        id: String,
        handle: u32,
        x: f64,
        y: f64,
        snap: bool,
        snap_radius: f64,
    ) -> Option<GraphView> {
        let st = self.state.lock().unwrap();
        let (s, g) = graph_item(&st, &id)?;
        let mut g = g.clone();
        let mut q = Point::xy(x, y);
        if (handle as usize) < g.vertices.len() {
            q = snapped(&st, Some(&id), q, snap, snap_radius);
        }
        if !g.drag(handle as usize, q) {
            return None;
        }
        view("graph-preview", &graph_stroke(g, s.tool, s.color, s.width))
    }

    /// Drop the handle of `graph_drag` (one undo step).
    pub fn graph_drop(&self, id: String, handle: u32, x: f64, y: f64, snap: bool, snap_radius: f64) -> bool {
        let mut st = self.state.lock().unwrap();
        let mut q = Point::xy(x, y);
        let n = graph_item(&st, &id).map_or(0, |(_, g)| g.vertices.len());
        if (handle as usize) < n {
            q = snapped(&st, Some(&id), q, snap, snap_radius);
        }
        edit(&mut st, &id, |g| g.drag(handle as usize, q))
    }

    /// Make vertex `vertex` of graph `id` hollow (a ring) or filled (a dot); every vertex
    /// with `vertex` -1. One undo step.
    pub fn graph_set_hollow(&self, id: String, vertex: i32, hollow: bool) -> bool {
        let mut st = self.state.lock().unwrap();
        edit(&mut st, &id, |g| {
            if vertex < 0 {
                g.vertices.iter_mut().for_each(|v| v.hollow = hollow);
                return true;
            }
            match g.vertices.get_mut(vertex as usize) {
                Some(v) if v.hollow != hollow => {
                    v.hollow = hollow;
                    true
                }
                _ => false,
            }
        })
    }

    /// Remove a vertex and its edges (the whole graph goes with its last vertex).
    pub fn graph_remove_vertex(&self, id: String, vertex: u32) -> bool {
        let mut st = self.state.lock().unwrap();
        edit(&mut st, &id, |g| g.remove_vertex(vertex as usize))
    }

    pub fn graph_remove_edge(&self, id: String, edge: u32) -> bool {
        let mut st = self.state.lock().unwrap();
        edit(&mut st, &id, |g| g.remove_edge(edge as usize))
    }

    /// Make edge `edge` straight or curved (a gentle bend; a curved edge keeps its own) and
    /// directed or not. One undo step.
    pub fn graph_set_edge(&self, id: String, edge: u32, curved: bool, directed: bool) -> bool {
        let mut st = self.state.lock().unwrap();
        edit(&mut st, &id, |g| {
            let Some(e) = g.edges.get_mut(edge as usize) else {
                return false;
            };
            if !e.is_loop() {
                if !curved {
                    e.bend = 0.0;
                } else if e.bend == 0.0 {
                    e.bend = DEFAULT_BEND;
                }
            }
            if !directed {
                e.set_head(Tip::None);
                e.tail = Tip::None;
            } else if e.head_tip() == Tip::None {
                e.set_head(Tip::Arrow);
            }
            true
        })
    }

    /// Change the shape (`round`, `square`, `diamond`, `plain`) and/or size (0.4 to 4, 1 is
    /// normal) of vertex `vertex` of graph `id`; every vertex with `vertex` -1. One undo step.
    pub fn graph_set_vertex_style(&self, id: String, vertex: i32, shape: Option<String>, size: Option<f32>) -> bool {
        let shape = match shape.map(|k| Shape::from_key(&k)) {
            Some(None) => return false,
            Some(Some(s)) => Some(s),
            None => None,
        };
        let mut st = self.state.lock().unwrap();
        edit(&mut st, &id, |g| {
            let mut changed = false;
            for (i, v) in g.vertices.iter_mut().enumerate() {
                if vertex >= 0 && i != vertex as usize {
                    continue;
                }
                if let Some(s) = shape {
                    changed |= v.shape != s;
                    v.shape = s;
                }
                if let Some(z) = size {
                    let z = (z as f64).clamp(0.4, 4.0);
                    changed |= (v.size - z).abs() > 1e-9;
                    v.size = z;
                }
            }
            changed
        })
    }

    /// Set the label of vertex `vertex` (empty: none). Labels are drawn as ink with a built-in
    /// stroke font; `_` and `^` make subscripts and superscripts and `\alpha`, `\to`, … give
    /// Greek letters and arrows.
    pub fn graph_set_vertex_label(&self, id: String, vertex: i32, label: String) -> bool {
        let label: String = label.chars().take(40).collect();
        let mut st = self.state.lock().unwrap();
        edit(&mut st, &id, |g| {
            match g.vertices.get_mut(usize::try_from(vertex).unwrap_or(usize::MAX)) {
                Some(v) if v.label != label => {
                    v.label = label;
                    true
                }
                _ => false,
            }
        })
    }

    /// Change the line (`solid`, `dashed`, `dotted`, `double`, `wavy`), tail and head tips
    /// (`none`, `arrow`, `filled`, `double`, `hook`, `bar`, `circle`) of edge `edge` of graph
    /// `id`; every edge with `edge` -1. A value left out stays. One undo step.
    pub fn graph_set_edge_style(
        &self,
        id: String,
        edge: i32,
        line: Option<String>,
        tail: Option<String>,
        head: Option<String>,
    ) -> bool {
        let (Ok(line), Ok(tail), Ok(head)) = (
            line.map(|k| Line::from_key(&k).ok_or(())).transpose(),
            tail.map(|k| Tip::from_key(&k).ok_or(())).transpose(),
            head.map(|k| Tip::from_key(&k).ok_or(())).transpose(),
        ) else {
            return false;
        };
        let mut st = self.state.lock().unwrap();
        edit(&mut st, &id, |g| {
            let mut changed = false;
            for (i, e) in g.edges.iter_mut().enumerate() {
                if edge >= 0 && i != edge as usize {
                    continue;
                }
                let before = e.clone();
                if let Some(l) = line {
                    e.line = l;
                }
                if let Some(t) = tail {
                    e.tail = t;
                }
                if let Some(h) = head {
                    e.set_head(h);
                }
                changed |= *e != before;
            }
            changed
        })
    }

    /// Set the label of edge `edge` and the side it is on (1: left of the edge's direction on
    /// screen, above a rightward edge; -1: right). See `graph_set_vertex_label`.
    pub fn graph_set_edge_label(&self, id: String, edge: u32, label: String, side: i32) -> bool {
        let label: String = label.chars().take(40).collect();
        let side: i8 = if side < 0 { -1 } else { 1 };
        let mut st = self.state.lock().unwrap();
        edit(&mut st, &id, |g| match g.edges.get_mut(edge as usize) {
            Some(e) if e.label != label || e.side != side => {
                e.label = label;
                e.side = side;
                true
            }
            _ => false,
        })
    }

    /// Graph `id` as an xymatrix for LaTeX (its vertices as the entries of a matrix), or
    /// nothing when two vertices share a row and a column: lay it out with `align` first.
    pub fn graph_xymatrix(&self, id: String) -> Option<String> {
        let st = self.state.lock().unwrap();
        graph_item(&st, &id).and_then(|(_, g)| g.xymatrix())
    }

    /// Turn edge `edge` round (its arrow points the other way; a bend stays on the same side).
    pub fn graph_reverse_edge(&self, id: String, edge: u32) -> bool {
        let mut st = self.state.lock().unwrap();
        edit(&mut st, &id, |g| {
            let Some(e) = g.edges.get_mut(edge as usize) else {
                return false;
            };
            std::mem::swap(&mut e.u, &mut e.v);
            e.bend = -e.bend;
            true
        })
    }

    /// Lay graph `id` out again: `circle`, `grid`, `tidy`, `tree`, `bipartite` (false when
    /// the graph is not bipartite) or `align` (vertices into straight rows and columns, as in
    /// a matrix; false when two would share a cell). One undo step.
    pub fn graph_layout(&self, id: String, kind: String) -> bool {
        let mut st = self.state.lock().unwrap();
        edit(&mut st, &id, |g| g.layout(&kind))
    }

    /// Insert a ready graph (`graph_presets`) centred on (cx, cy), about `size` page units
    /// across, with this pen; returns its id.
    #[allow(clippy::too_many_arguments)]
    pub fn insert_graph(
        &self,
        kind: String,
        n: u32,
        m: u32,
        cx: f64,
        cy: f64,
        size: f64,
        hollow: bool,
        tool: InkTool,
        color: u32,
        width: f64,
    ) -> Option<String> {
        let g = Graph::preset(&kind, n, m, Point::xy(cx, cy), size, hollow, width)?;
        let mut st = self.state.lock().unwrap();
        add_new(&mut st, g, tool, color, width)
    }

    /// Graph `id` as a TikZ picture for LaTeX.
    pub fn graph_tikz(&self, id: String) -> Option<String> {
        let st = self.state.lock().unwrap();
        graph_item(&st, &id).map(|(_, g)| g.tikz())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn plain() -> GraphBrush {
        GraphBrush {
            shape: "round".into(),
            size: 1.0,
            line: "solid".into(),
            head: "none".into(),
            tail: "none".into(),
        }
    }

    fn doc_with_edge() -> (std::sync::Arc<PageDoc>, String) {
        let doc = PageDoc::new_in_memory();
        let a = doc
            .graph_add_vertex(None, 100.0, 100.0, false, plain(), false, 0.0, InkTool::Pen, 0, 2.0)
            .unwrap();
        let hit = doc
            .graph_connect(
                a.id.clone(),
                0,
                None,
                -1,
                300.0,
                100.0,
                true,
                false,
                false,
                plain(),
                false,
                0.0,
            )
            .unwrap();
        assert_eq!((hit.vertex, hit.edge), (1, 0));
        (doc, a.id)
    }

    #[test]
    fn vertices_and_edges_are_added_and_found() {
        let (doc, id) = doc_with_edge();
        let v = doc.graph_view(id.clone()).unwrap();
        assert_eq!(v.vertices.len(), 2);
        assert!(v.vertices[1].hollow && !v.vertices[0].hollow);
        assert_eq!(v.edges.len(), 1);
        let hit = doc.graph_at(301.0, 101.0, 4.0).unwrap();
        assert_eq!((hit.id.as_str(), hit.vertex), (id.as_str(), 1));
        let hit = doc.graph_at(200.0, 101.0, 4.0).unwrap();
        assert_eq!((hit.vertex, hit.edge), (-1, 0));
        // It is a figure too (lasso, measures).
        assert_eq!(doc.figure_info(id, false).unwrap().kind, "graph");
    }

    #[test]
    fn moving_a_vertex_brings_its_edge_and_undo_puts_it_back() {
        let (doc, id) = doc_with_edge();
        let before = doc.graph_view(id.clone()).unwrap();
        let preview = doc.graph_drag(id.clone(), 1, 300.0, 250.0, false, 0.0).unwrap();
        assert!((preview.vertices[1].y - 250.0).abs() < 1e-3);
        assert!(doc.graph_drop(id.clone(), 1, 300.0, 250.0, false, 0.0));
        let after = doc.graph_view(id.clone()).unwrap();
        assert!((after.edges[0].hy - 175.0).abs() < 1e-3, "{:?}", after.edges[0]);
        assert!(doc.undo());
        assert_eq!(doc.graph_view(id).unwrap().vertices, before.vertices);
    }

    #[test]
    fn joining_two_graphs_makes_one() {
        let (doc, id) = doc_with_edge();
        let b = doc
            .graph_add_vertex(None, 600.0, 400.0, false, plain(), false, 0.0, InkTool::Pen, 0, 2.0)
            .unwrap();
        assert_ne!(b.id, id);
        let hit = doc
            .graph_connect(
                id.clone(),
                1,
                Some(b.id.clone()),
                0,
                0.0,
                0.0,
                false,
                true,
                true,
                plain(),
                false,
                0.0,
            )
            .unwrap();
        assert_eq!(hit.vertex, 2);
        assert!(
            doc.graph_view(b.id.clone()).is_none(),
            "the other graph joined this one"
        );
        let v = doc.graph_view(id.clone()).unwrap();
        assert_eq!((v.vertices.len(), v.edges.len()), (3, 2));
        assert!(v.edges[1].curved && v.edges[1].directed);
        // One undo brings both graphs back as they were.
        assert!(doc.undo());
        assert!(doc.graph_view(b.id).is_some());
        assert_eq!(doc.graph_view(id).unwrap().vertices.len(), 2);
    }

    #[test]
    fn edges_and_vertices_change_and_go() {
        let (doc, id) = doc_with_edge();
        assert!(doc.graph_set_edge(id.clone(), 0, true, true));
        let e = &doc.graph_view(id.clone()).unwrap().edges[0];
        assert!(e.curved && e.directed);
        assert!(doc.graph_reverse_edge(id.clone(), 0));
        assert_eq!(doc.graph_view(id.clone()).unwrap().edges[0].u, 1);
        assert!(doc.graph_set_hollow(id.clone(), -1, true));
        assert!(doc.graph_view(id.clone()).unwrap().vertices.iter().all(|v| v.hollow));
        assert!(doc.graph_remove_vertex(id.clone(), 0));
        let v = doc.graph_view(id.clone()).unwrap();
        assert_eq!((v.vertices.len(), v.edges.len()), (1, 0));
        assert!(doc.graph_remove_vertex(id.clone(), 0));
        assert!(doc.graph_view(id).is_none(), "the last vertex takes the graph with it");
    }

    #[test]
    fn ready_graphs_layouts_and_tikz() {
        let doc = PageDoc::new_in_memory();
        for p in graph_presets() {
            let id = doc
                .insert_graph(
                    p.key.clone(),
                    p.n,
                    p.m,
                    400.0,
                    400.0,
                    200.0,
                    false,
                    InkTool::Pen,
                    0,
                    2.0,
                )
                .unwrap_or_else(|| panic!("{}", p.key));
            assert!(doc.graph_layout(id.clone(), "tidy".into()), "{}", p.key);
            assert!(doc.graph_tikz(id).unwrap().contains("\\node"));
        }
        let id = doc
            .insert_graph("cycle".into(), 5, 0, 400.0, 400.0, 200.0, false, InkTool::Pen, 0, 2.0)
            .unwrap();
        assert!(!doc.graph_layout(id, "bipartite".into()));
        // Drawn on screen like any stroke.
        let tile = doc.ink_tile(0.0, 0.0, 800.0, 800.0, 1.0, vec![]);
        assert!(!tile.is_empty());
    }

    #[test]
    fn graphs_survive_reopening() {
        let dir = std::env::temp_dir().join(format!("kahie-graphs-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("p.kahie").to_string_lossy().to_string();
        let id = {
            let doc = PageDoc::open(path.clone()).unwrap();
            doc.insert_graph("petersen".into(), 0, 0, 400.0, 400.0, 200.0, true, InkTool::Pen, 0, 2.0)
                .unwrap()
        };
        let doc = PageDoc::open(path).unwrap();
        let v = doc.graph_view(id).unwrap();
        assert_eq!((v.vertices.len(), v.edges.len()), (10, 15));
        assert!(v.vertices.iter().all(|x| x.hollow));
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn styles_labels_brush_and_xymatrix_through_the_document() {
        let (doc, id) = doc_with_edge();
        let brush = GraphBrush {
            shape: "square".into(),
            size: 2.0,
            line: "dashed".into(),
            head: "double".into(),
            tail: "hook".into(),
        };
        let hit = doc
            .graph_connect(
                id.clone(),
                1,
                None,
                -1,
                300.0,
                300.0,
                false,
                false,
                false,
                brush,
                false,
                0.0,
            )
            .unwrap();
        let v = doc.graph_view(id.clone()).unwrap();
        assert_eq!(v.vertices[hit.vertex as usize].shape, "square");
        assert_eq!(v.vertices[hit.vertex as usize].size, 2.0);
        let e = &v.edges[hit.edge as usize];
        assert_eq!(
            (e.line.as_str(), e.head.as_str(), e.tail.as_str()),
            ("dashed", "double", "hook")
        );
        assert!(e.directed);
        // Edit one thing at a time; a bad key changes nothing.
        assert!(!doc.graph_set_edge_style(id.clone(), 0, Some("zigzag".into()), None, None));
        assert!(doc.graph_set_edge_style(id.clone(), 0, Some("wavy".into()), None, Some("filled".into())));
        assert!(doc.graph_set_vertex_style(id.clone(), -1, Some("diamond".into()), None));
        assert!(doc.graph_set_vertex_label(id.clone(), 0, "A_1".into()));
        assert!(doc.graph_set_edge_label(id.clone(), 0, "f".into(), -1));
        let v = doc.graph_view(id.clone()).unwrap();
        assert_eq!(
            (
                v.edges[0].line.as_str(),
                v.edges[0].head.as_str(),
                v.edges[0].label.as_str(),
                v.edges[0].side
            ),
            ("wavy", "filled", "f", -1)
        );
        assert!(v.vertices.iter().all(|x| x.shape == "diamond") && v.vertices[0].label == "A_1");
        assert!(doc.undo());
        assert_eq!(doc.graph_view(id.clone()).unwrap().edges[0].label, "");
        // Labels are ink: the drawing grew.
        assert!(!doc.ink_tile(0.0, 0.0, 800.0, 800.0, 1.0, vec![]).is_empty());
        // Vertices at (100,100), (300,100), (300,300) are in a matrix of two rows already: nothing to do.
        assert!(!doc.graph_layout(id.clone(), "align".into()));
        assert!(doc.graph_set_vertex_style(id.clone(), -1, Some("round".into()), None));
        let xy = doc.graph_xymatrix(id).unwrap();
        assert!(xy.starts_with("\\xymatrix{"), "{xy}");
    }
}
