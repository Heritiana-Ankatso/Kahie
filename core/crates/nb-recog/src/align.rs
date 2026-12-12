//! Smart guides and snapping of objects that are moved or resized (E2.9).
//!
//! A moving selection has a bounding box; its left, centre and right edges (and top, middle
//! and bottom) are *anchors*, as are the key points of its tidied shapes. They snap to the
//! anchors of the other objects on the page (their boxes and the key points of tidied shapes)
//! when they are closer than the capture radius, and otherwise to the paper grid. For every
//! alignment found, a guide line is returned so the UI can show it while the finger is down.
//!
//! Only the placement of a selection is computed here; moving it is the document's business
//! (ADR-0003: ink keeps its stored points, the move is a stored translation).

use nb_ink::Point;

/// An axis-aligned box.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Box2 {
    pub x0: f64,
    pub y0: f64,
    pub x1: f64,
    pub y1: f64,
}

impl Box2 {
    pub fn new(x0: f64, y0: f64, x1: f64, y1: f64) -> Self {
        Self {
            x0: x0.min(x1),
            y0: y0.min(y1),
            x1: x0.max(x1),
            y1: y0.max(y1),
        }
    }

    pub fn shifted(&self, dx: f64, dy: f64) -> Self {
        Self::new(self.x0 + dx, self.y0 + dy, self.x1 + dx, self.y1 + dy)
    }

    pub fn cx(&self) -> f64 {
        (self.x0 + self.x1) / 2.0
    }

    pub fn cy(&self) -> f64 {
        (self.y0 + self.y1) / 2.0
    }

    /// Left, centre and right.
    fn xs(&self) -> [f64; 3] {
        [self.x0, self.cx(), self.x1]
    }

    /// Top, middle and bottom.
    fn ys(&self) -> [f64; 3] {
        [self.y0, self.cy(), self.y1]
    }
}

/// What the moving selection can snap to.
#[derive(Clone, Debug, Default)]
pub struct Targets {
    /// Bounding boxes of the other objects.
    pub boxes: Vec<Box2>,
    /// Key points of the other tidied shapes (ends, corners, centres).
    pub points: Vec<Point>,
    /// Grid spacing of the paper, if it has a grid.
    pub grid: Option<f64>,
}

/// An alignment line to draw: `x = at` from `y = from` to `y = to` when `vertical`, else
/// `y = at` from `x = from` to `x = to`.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Guide {
    pub vertical: bool,
    pub at: f64,
    pub from: f64,
    pub to: f64,
}

/// Result of [`snap_move`].
#[derive(Clone, Debug, PartialEq)]
pub struct Moved {
    pub dx: f64,
    pub dy: f64,
    pub guides: Vec<Guide>,
}

/// Result of [`snap_scale`].
#[derive(Clone, Debug, PartialEq)]
pub struct Scaled {
    pub scale: f64,
    pub guides: Vec<Guide>,
}

/// Two positions count as aligned when they differ by less than this (page units).
const SAME: f64 = 0.5;

/// Smallest shift (by absolute value) that brings one of `src` onto one of `dst`, if it is
/// within `radius`.
fn best_shift(src: &[f64], dst: &[f64], radius: f64) -> Option<f64> {
    let mut best: Option<f64> = None;
    for s in src {
        for d in dst {
            let sh = d - s;
            if sh.abs() <= radius && best.is_none_or(|b| sh.abs() < b.abs()) {
                best = Some(sh);
            }
        }
    }
    best
}

/// Shift that puts one of `src` on a multiple of `g`, if within `radius`.
fn grid_shift(src: &[f64], g: f64, radius: f64) -> Option<f64> {
    if g <= 0.0 {
        return None;
    }
    let mut best: Option<f64> = None;
    for s in src {
        let sh = (s / g).round() * g - s;
        if sh.abs() <= radius && best.is_none_or(|b| sh.abs() < b.abs()) {
            best = Some(sh);
        }
    }
    best
}

impl Targets {
    fn xs(&self) -> Vec<f64> {
        self.boxes
            .iter()
            .flat_map(|b| b.xs())
            .chain(self.points.iter().map(|p| p.x))
            .collect()
    }

    fn ys(&self) -> Vec<f64> {
        self.boxes
            .iter()
            .flat_map(|b| b.ys())
            .chain(self.points.iter().map(|p| p.y))
            .collect()
    }

    /// Guides for the anchors `xs` (vertical lines) and `ys` (horizontal lines) of `moving`:
    /// one per position that another object shares, as long as the objects involved.
    fn guides(&self, moving: Box2, own: &[Point]) -> Vec<Guide> {
        let mut out: Vec<Guide> = vec![];
        let mut push = |g: Guide| {
            if let Some(o) = out
                .iter_mut()
                .find(|o| o.vertical == g.vertical && (o.at - g.at).abs() < SAME)
            {
                o.from = o.from.min(g.from);
                o.to = o.to.max(g.to);
            } else {
                out.push(g);
            }
        };
        let own_x = moving
            .xs()
            .into_iter()
            .chain(own.iter().map(|p| p.x))
            .collect::<Vec<_>>();
        let own_y = moving
            .ys()
            .into_iter()
            .chain(own.iter().map(|p| p.y))
            .collect::<Vec<_>>();
        for x in own_x {
            let mut span: Option<(f64, f64)> = None;
            let mut grow = |a: f64, b: f64| span = Some(span.map_or((a, b), |(p, q)| (p.min(a), q.max(b))));
            for b in &self.boxes {
                if b.xs().iter().any(|v| (v - x).abs() < SAME) {
                    grow(b.y0, b.y1);
                }
            }
            for p in &self.points {
                if (p.x - x).abs() < SAME {
                    grow(p.y, p.y);
                }
            }
            if let Some((a, b)) = span {
                push(Guide {
                    vertical: true,
                    at: x,
                    from: a.min(moving.y0),
                    to: b.max(moving.y1),
                });
            }
        }
        for y in own_y {
            let mut span: Option<(f64, f64)> = None;
            let mut grow = |a: f64, b: f64| span = Some(span.map_or((a, b), |(p, q)| (p.min(a), q.max(b))));
            for b in &self.boxes {
                if b.ys().iter().any(|v| (v - y).abs() < SAME) {
                    grow(b.x0, b.x1);
                }
            }
            for p in &self.points {
                if (p.y - y).abs() < SAME {
                    grow(p.x, p.x);
                }
            }
            if let Some((a, b)) = span {
                push(Guide {
                    vertical: false,
                    at: y,
                    from: a.min(moving.x0),
                    to: b.max(moving.x1),
                });
            }
        }
        out
    }
}

/// Snap a selection that is being moved by (`dx`, `dy`). `moving` is its box before the
/// move and `own` the key points of its tidied shapes (before the move). Each axis snaps on
/// its own: to the nearest anchor of another object within `radius`, else to the grid.
pub fn snap_move(moving: Box2, own: &[Point], t: &Targets, dx: f64, dy: f64, radius: f64) -> Moved {
    let mb = moving.shifted(dx, dy);
    let own_now: Vec<Point> = own.iter().map(|p| Point::xy(p.x + dx, p.y + dy)).collect();
    let src_x: Vec<f64> = mb.xs().into_iter().chain(own_now.iter().map(|p| p.x)).collect();
    let src_y: Vec<f64> = mb.ys().into_iter().chain(own_now.iter().map(|p| p.y)).collect();
    let sx = best_shift(&src_x, &t.xs(), radius)
        .or_else(|| t.grid.and_then(|g| grid_shift(&[mb.x0, mb.x1], g, radius)))
        .unwrap_or(0.0);
    let sy = best_shift(&src_y, &t.ys(), radius)
        .or_else(|| t.grid.and_then(|g| grid_shift(&[mb.y0, mb.y1], g, radius)))
        .unwrap_or(0.0);
    let placed = mb.shifted(sx, sy);
    let own_placed: Vec<Point> = own_now.iter().map(|p| Point::xy(p.x + sx, p.y + sy)).collect();
    Moved {
        dx: dx + sx,
        dy: dy + sy,
        guides: t.guides(placed, &own_placed),
    }
}

/// The scale that puts the edge at `e0` (scaled about `c`) on the nearest of `targets`, with
/// how far that edge moves on screen, if within `radius`.
fn edge_candidate(c: f64, e0: f64, targets: &[f64], scale: f64, radius: f64) -> Option<(f64, f64)> {
    let off = e0 - c;
    if off.abs() < 1e-6 {
        return None;
    }
    let now = c + off * scale;
    targets
        .iter()
        .map(|v| ((v - now).abs(), (v - c) / off))
        .filter(|(m, s)| *m <= radius && *s > 0.0)
        .min_by(|a, b| a.0.total_cmp(&b.0))
}

/// Snap a uniform scale `scale` about the centre of `bounds` (what the resize handle does):
/// the scaled left, right, top or bottom edge goes onto an anchor of another object within
/// `radius` (else onto a grid line), and the scale that achieves it is returned, so the
/// shape keeps its proportions.
pub fn snap_scale(bounds: Box2, t: &Targets, scale: f64, radius: f64) -> Scaled {
    let (cx, cy) = (bounds.cx(), bounds.cy());
    let edges_x = [bounds.x0, bounds.x1];
    let edges_y = [bounds.y0, bounds.y1];
    let (tx, ty) = (t.xs(), t.ys());
    // (movement of the edge on screen, scale that puts it on the target)
    let pick = |c: Vec<Option<(f64, f64)>>| c.into_iter().flatten().min_by(|a, b| a.0.total_cmp(&b.0));
    let mut best = pick(vec![
        edge_candidate(cx, edges_x[0], &tx, scale, radius),
        edge_candidate(cx, edges_x[1], &tx, scale, radius),
        edge_candidate(cy, edges_y[0], &ty, scale, radius),
        edge_candidate(cy, edges_y[1], &ty, scale, radius),
    ]);
    if best.is_none() {
        if let Some(g) = t.grid.filter(|g| *g > 0.0) {
            let on_grid = |c: f64, e: f64| {
                let now = c + (e - c) * scale;
                edge_candidate(c, e, &[(now / g).round() * g], scale, radius)
            };
            best = pick(vec![
                on_grid(cx, edges_x[0]),
                on_grid(cx, edges_x[1]),
                on_grid(cy, edges_y[0]),
                on_grid(cy, edges_y[1]),
            ]);
        }
    }
    let scale = best.map_or(scale, |(_, s)| s);
    let scaled = Box2::new(
        cx + (bounds.x0 - cx) * scale,
        cy + (bounds.y0 - cy) * scale,
        cx + (bounds.x1 - cx) * scale,
        cy + (bounds.y1 - cy) * scale,
    );
    Scaled {
        scale,
        guides: t.guides(scaled, &[]),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn targets() -> Targets {
        Targets {
            boxes: vec![Box2::new(200.0, 100.0, 300.0, 160.0)],
            points: vec![],
            grid: None,
        }
    }

    #[test]
    fn a_moved_box_snaps_to_edges_and_centres_of_others_and_shows_guides() {
        let moving = Box2::new(0.0, 300.0, 50.0, 340.0);
        // Left edge 4 units short of the target's left edge (x = 200); well away vertically.
        let m = snap_move(moving, &[], &targets(), 196.0, 0.0, 8.0);
        assert_eq!((m.dx, m.dy), (200.0, 0.0), "left edges aligned, y untouched");
        let g = m
            .guides
            .iter()
            .find(|g| g.vertical && (g.at - 200.0).abs() < 1e-9)
            .unwrap();
        assert_eq!((g.from, g.to), (100.0, 340.0), "the guide joins both objects");
        // Centre on centre: the target's centre is x = 250; ours is 25 + dx.
        let m = snap_move(moving, &[], &targets(), 227.0, 0.0, 8.0);
        assert_eq!(m.dx, 225.0, "centres aligned, nearest anchor wins over the right edges");
        assert!(m.guides.iter().any(|g| g.vertical && (g.at - 250.0).abs() < 1e-9));
        // Top aligned on the other axis only.
        let m = snap_move(moving, &[], &targets(), 600.0, -197.0, 8.0);
        assert_eq!((m.dx, m.dy), (600.0, -200.0));
        assert!(m.guides.iter().any(|g| !g.vertical && (g.at - 100.0).abs() < 1e-9));
        // Out of range: nothing changes, no guides.
        let m = snap_move(moving, &[], &targets(), 120.0, 10.0, 8.0);
        assert_eq!((m.dx, m.dy), (120.0, 10.0));
        assert!(m.guides.is_empty());
    }

    #[test]
    fn key_points_of_shapes_are_anchors_on_both_sides() {
        let mut t = targets();
        t.points.push(Point::xy(500.0, 40.0));
        // The moving selection has a tidied shape with a corner at (10, 20) inside its box.
        let moving = Box2::new(0.0, 0.0, 80.0, 60.0);
        let own = [Point::xy(10.0, 20.0)];
        let m = snap_move(moving, &own, &t, 488.0, 17.0, 8.0);
        // Corner x 498 → 500 (target point); corner y 37 → 40 (target point).
        assert_eq!((m.dx, m.dy), (490.0, 20.0));
        assert_eq!(m.guides.len(), 2);
    }

    #[test]
    fn the_grid_is_used_only_when_no_object_is_near() {
        let mut t = Targets {
            grid: Some(24.0),
            ..Default::default()
        };
        let moving = Box2::new(0.0, 0.0, 50.0, 40.0);
        let m = snap_move(moving, &[], &t, 98.0, 47.0, 6.0);
        assert_eq!((m.dx, m.dy), (96.0, 48.0), "left edge to 96, top edge to 48");
        assert!(m.guides.is_empty(), "grid snaps draw no guides");
        t.boxes.push(Box2::new(103.0, 300.0, 105.0, 330.0));
        let m = snap_move(moving, &[], &t, 98.0, 47.0, 6.0);
        assert_eq!(m.dx, 103.0, "an object beats the grid");
        assert_eq!(m.dy, 48.0, "the other axis still uses the grid");
    }

    #[test]
    fn resizing_puts_an_edge_on_another_object_and_keeps_proportions() {
        // A 100 × 50 box centred at (100, 100); scaling by 1.9 puts its right edge at 195.
        let b = Box2::new(50.0, 75.0, 150.0, 125.0);
        let t = Targets {
            boxes: vec![Box2::new(190.0, 0.0, 260.0, 30.0)],
            ..Default::default()
        };
        let s = snap_scale(b, &t, 1.9, 8.0);
        assert!((s.scale - 1.8).abs() < 1e-9, "right edge on x = 190: {}", s.scale);
        assert!(s.guides.iter().any(|g| g.vertical && (g.at - 190.0).abs() < 1e-6));
        // Too far: unchanged.
        let s = snap_scale(b, &t, 1.2, 8.0);
        assert_eq!(s.scale, 1.2);
        assert!(s.guides.is_empty());
        // Grid.
        let g = Targets {
            grid: Some(24.0),
            ..Default::default()
        };
        let s = snap_scale(b, &g, 1.46, 6.0);
        // Right edge: 100 + 50*1.46 = 173 → 168 (7 away) no; left: 100 - 73 = 27 → 24 (3 away) yes.
        assert!(
            (100.0 - (100.0 - 50.0 * s.scale) - 76.0).abs() < 1e-9,
            "left edge on x = 24"
        );
    }
}
