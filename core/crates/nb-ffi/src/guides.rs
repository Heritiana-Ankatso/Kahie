//! Smart guides and snapping while moving or resizing a selection (E2.9). The geometry is in
//! `nb_recog::align`; this module gathers what is on the page.

use crate::PageDoc;
use nb_ink::Point;
use nb_model::{Content, Interp, Stroke};
use nb_recog::align::{snap_move, snap_scale, Box2, Guide, Targets};
use nb_recog::snap::{grid_step, key_points};

/// An alignment line for the UI to draw while a selection is dragged: `x = at` from `y = from`
/// to `y = to` when `vertical`, else `y = at` from `x = from` to `x = to`.
#[derive(uniffi::Record, Clone, Copy, Debug, PartialEq)]
pub struct GuideLine {
    pub vertical: bool,
    pub at: f32,
    pub from: f32,
    pub to: f32,
}

/// Where a moved or resized selection should go.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct SnapResult {
    /// Move to apply (`snap_move`; the input unchanged for `snap_scale`).
    pub dx: f64,
    pub dy: f64,
    /// Uniform scale about the selection's centre (`snap_scale`; 1 for `snap_move`).
    pub scale: f64,
    pub guides: Vec<GuideLine>,
}

fn lines(g: Vec<Guide>) -> Vec<GuideLine> {
    g.into_iter()
        .map(|g| GuideLine {
            vertical: g.vertical,
            at: g.at as f32,
            from: g.from as f32,
            to: g.to as f32,
        })
        .collect()
}

impl PageDoc {
    /// Box and own key points of the items `ids`, and the targets made of every other item
    /// on a shown layer. `None` if nothing is selected.
    fn snap_context(&self, ids: &[String]) -> Option<(Box2, Vec<Point>, Targets)> {
        let st = self.state.lock().unwrap();
        let page = st.doc.page();
        let mut moving: Option<Box2> = None;
        let mut own = vec![];
        let mut t = Targets {
            grid: grid_step(st.doc.template()),
            ..Default::default()
        };
        for it in &page.items {
            if page.is_hidden(&it.id) {
                continue;
            }
            let r = it.bounds();
            let b = Box2::new(r.x, r.y, r.x + r.w, r.y + r.h);
            let keys = match &it.content {
                Content::Stroke(Stroke {
                    interp: Some(Interp { shape, show: true }),
                    ..
                }) => key_points(shape),
                _ => vec![],
            };
            if ids.contains(&it.id) {
                moving = Some(match moving {
                    None => b,
                    Some(m) => Box2::new(m.x0.min(b.x0), m.y0.min(b.y0), m.x1.max(b.x1), m.y1.max(b.y1)),
                });
                own.extend(keys);
            } else {
                // Empty items (a stroke with no points) have no place to align with.
                if r.w > 0.0 || r.h > 0.0 {
                    t.boxes.push(b);
                }
                t.points.extend(keys);
            }
        }
        moving.map(|m| (m, own, t))
    }
}

#[uniffi::export]
impl PageDoc {
    /// Where the selection `ids` should go when dragged by (`dx`, `dy`): its edges and centre
    /// (and the key points of its tidied shapes) snap to those of the other objects within
    /// `radius` page units, else to the paper grid. `guides` are the alignment lines to show.
    pub fn snap_move(&self, ids: Vec<String>, dx: f64, dy: f64, radius: f64) -> SnapResult {
        match self.snap_context(&ids) {
            Some((b, own, t)) => {
                let m = snap_move(b, &own, &t, dx, dy, radius.max(0.0));
                SnapResult {
                    dx: m.dx,
                    dy: m.dy,
                    scale: 1.0,
                    guides: lines(m.guides),
                }
            }
            None => SnapResult {
                dx,
                dy,
                scale: 1.0,
                guides: vec![],
            },
        }
    }

    /// The scale to use when the selection `ids` is resized by `scale` about its centre: an
    /// edge of the scaled box snaps to another object's anchor (or the grid) within `radius`.
    pub fn snap_scale(&self, ids: Vec<String>, scale: f64, radius: f64) -> SnapResult {
        match self.snap_context(&ids) {
            Some((b, _, t)) => {
                let s = snap_scale(b, &t, scale, radius.max(0.0));
                SnapResult {
                    dx: 0.0,
                    dy: 0.0,
                    scale: s.scale,
                    guides: lines(s.guides),
                }
            }
            None => SnapResult {
                dx: 0.0,
                dy: 0.0,
                scale,
                guides: vec![],
            },
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::InkTool;

    fn line(doc: &PageDoc, a: (f64, f64), b: (f64, f64)) -> String {
        doc.begin_stroke(InkTool::Pen, 0, 2.0, a.0, a.1, 0.5);
        doc.add_point((a.0 + b.0) / 2.0, (a.1 + b.1) / 2.0, 0.5);
        doc.add_point(b.0, b.1, 0.5);
        doc.end_stroke(1.0, false);
        doc.select_rect(
            a.0.min(b.0) - 1.0,
            a.1.min(b.1) - 1.0,
            a.0.max(b.0) + 1.0,
            a.1.max(b.1) + 1.0,
        )
        .pop()
        .unwrap()
    }

    #[test]
    fn dragging_a_selection_aligns_it_with_the_others_and_resizing_keeps_proportions() {
        let doc = PageDoc::new_in_memory();
        doc.set_template("blank".into());
        let fixed = line(&doc, (300.0, 100.0), (400.0, 100.0));
        let moving = line(&doc, (40.0, 300.0), (140.0, 340.0));
        let b = doc.bounds_of(vec![moving.clone()]);
        // Drag so its left edge is 3 units from the fixed stroke's left edge.
        let fb = doc.bounds_of(vec![fixed]);
        let want_dx = fb[0] as f64 - b[0] as f64;
        let r = doc.snap_move(vec![moving.clone()], want_dx - 3.0, 0.0, 8.0);
        assert!((r.dx - want_dx).abs() < 1e-3, "left edges aligned: {r:?}");
        assert!(
            r.guides
                .iter()
                .any(|g| g.vertical && (g.at as f64 - fb[0] as f64).abs() < 0.01),
            "a guide on the shared edge: {r:?}"
        );
        // A far drag leaves the move alone.
        let far = doc.snap_move(vec![moving.clone()], 40.0, 0.0, 8.0);
        assert_eq!((far.dx, far.dy), (40.0, 0.0));
        assert!(far.guides.is_empty());
        // Resize: the moving stroke is 100 wide about its centre.
        let s = doc.snap_scale(vec![moving.clone()], 1.0, 8.0);
        assert!(s.scale > 0.0);
        // Scale up until the right edge is 3 units short of the fixed stroke's right edge.
        let (cx, w) = (b[0] as f64 + b[2] as f64 / 2.0, b[2] as f64);
        let target = fb[0] as f64 + fb[2] as f64;
        let near = (target - 3.0 - cx) / (w / 2.0);
        let s = doc.snap_scale(vec![moving], near, 8.0);
        assert!(
            (cx + w / 2.0 * s.scale - target).abs() < 1e-3,
            "right edge on the target: {s:?}"
        );
        // Nothing selected: the input comes back.
        let none = doc.snap_move(vec![], 5.0, 6.0, 8.0);
        assert_eq!((none.dx, none.dy, none.scale), (5.0, 6.0, 1.0));
    }

    #[test]
    fn hidden_layers_are_not_snap_targets() {
        let doc = PageDoc::new_in_memory();
        doc.set_template("blank".into());
        let l = doc.add_layer("Hidden".into());
        doc.set_active_layer(l.clone());
        line(&doc, (300.0, 100.0), (400.0, 100.0));
        doc.set_active_layer("base".into());
        let moving = line(&doc, (40.0, 300.0), (140.0, 340.0));
        doc.set_layer_visible(l, false);
        let b = doc.bounds_of(vec![moving.clone()]);
        let dx = 300.0 - b[0] as f64 - 3.0;
        let r = doc.snap_move(vec![moving], dx, 0.0, 8.0);
        assert_eq!(r.dx, dx, "nothing to align with");
    }
}
