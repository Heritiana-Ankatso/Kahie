//! Line styles: solid, dashed or dotted ink and shapes. The style is kept on the stroke
//! (`nb_model::Dash`); dashes are cut here, along the centre line, so every renderer (tiles,
//! export, SVG) draws them as ordinary polylines whose pieces are separated by pen-ups (NaN
//! points, see `nb_render::is_break`).

use crate::PageDoc;
use nb_ink::Point;
use nb_model::{Content, Dash, DashScale, Item, Op};

/// How a stroke's line is drawn.
#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum LineStyle {
    Solid,
    Dashed,
    Dotted,
}

impl From<LineStyle> for Dash {
    fn from(s: LineStyle) -> Dash {
        match s {
            LineStyle::Solid => Dash::Solid,
            LineStyle::Dashed => Dash::Dashed,
            LineStyle::Dotted => Dash::Dotted,
        }
    }
}

impl From<Dash> for LineStyle {
    fn from(d: Dash) -> LineStyle {
        match d {
            Dash::Solid => LineStyle::Solid,
            Dash::Dashed => LineStyle::Dashed,
            Dash::Dotted => LineStyle::Dotted,
        }
    }
}

fn brk() -> Point {
    Point::xy(f64::NAN, f64::NAN)
}

fn is_break(p: &Point) -> bool {
    p.x.is_nan() || p.y.is_nan()
}

/// Length of one dash and of one gap for a line of `width` page units. Dots are drawn as very
/// short dashes with round caps, so a dot is as wide as the line.
/// `scale` stretches the dashes (`len`, not the dots) and the gaps (`gap`).
pub(crate) fn pattern(dash: Dash, width: f64, scale: DashScale) -> (f64, f64) {
    let w = width.max(0.5);
    let scale = DashScale::new(scale.len, scale.gap);
    match dash {
        Dash::Solid => (f64::INFINITY, 0.0),
        Dash::Dashed => ((3.5 * w).max(4.0) * scale.len, (2.2 * w).max(3.0) * scale.gap),
        Dash::Dotted => (0.01, (2.0 * w).max(2.5) * scale.gap),
    }
}

/// The polyline `pts` (pieces separated by NaN points) cut into dashes or dots for a line of
/// `width`; solid lines come back unchanged. The pattern runs on across corners, so a dashed
/// rectangle looks even, and starts again on each piece.
pub(crate) fn dashed(pts: &[Point], width: f64, dash: Dash, scale: DashScale) -> Vec<Point> {
    if dash == Dash::Solid {
        return pts.to_vec();
    }
    let (on, off) = pattern(dash, width, scale);
    let mut out: Vec<Point> = vec![];
    for piece in pts.split(is_break).filter(|p| !p.is_empty()) {
        if piece.len() == 1 {
            // A single point: one dot (a zero-length line draws nothing on some canvases).
            let p = piece[0];
            push_dash(&mut out, vec![p, Point::xy(p.x + 0.01, p.y)]);
            continue;
        }
        // Walk the piece; `drawing` says whether we are in a dash, `left` how much of the
        // current dash or gap remains.
        let mut drawing = true;
        let mut left = on;
        let mut cur: Vec<Point> = vec![Point::xy(piece[0].x, piece[0].y)];
        for w in piece.windows(2) {
            let (a, b) = (Point::xy(w[0].x, w[0].y), Point::xy(w[1].x, w[1].y));
            let len = (b.x - a.x).hypot(b.y - a.y);
            if len < 1e-9 {
                continue;
            }
            let mut t = 0.0; // distance done along a→b
            while len - t > left {
                t += left;
                let q = Point::xy(a.x + (b.x - a.x) * t / len, a.y + (b.y - a.y) * t / len);
                if drawing {
                    cur.push(q);
                    push_dash(&mut out, std::mem::take(&mut cur));
                    left = off;
                } else {
                    cur = vec![q];
                    left = on;
                }
                drawing = !drawing;
            }
            left -= len - t;
            if drawing {
                cur.push(b);
            }
        }
        if drawing && cur.len() > 1 {
            push_dash(&mut out, cur);
        }
    }
    out
}

fn push_dash(out: &mut Vec<Point>, dash: Vec<Point>) {
    if dash.len() < 2 {
        return;
    }
    if !out.is_empty() {
        out.push(brk());
    }
    out.extend(dash);
}

#[uniffi::export]
impl PageDoc {
    /// The line style of the strokes and shapes drawn from now on in this view (not saved;
    /// the app keeps the choice per tool).
    pub fn set_line_style(&self, style: LineStyle) {
        self.set_line_style_scaled(style, 1.0, 1.0);
    }

    /// Like [`set_line_style`](Self::set_line_style), with the dashes stretched by `dash_len`
    /// and the gaps (or the space between dots) by `gap` (1 is the usual pattern; values are
    /// kept between 0.25 and 4). The advanced line settings.
    pub fn set_line_style_scaled(&self, style: LineStyle, dash_len: f64, gap: f64) {
        let mut st = self.state.lock().unwrap();
        st.line_style = style.into();
        st.line_scale = DashScale::new(dash_len, gap);
    }

    /// Give the strokes and drawn shapes among `ids` the line style `style`, as one undo step.
    /// Items on hidden or locked layers, other items and strokes already in that style are
    /// left alone. Returns how many changed.
    pub fn set_items_line_style(&self, ids: Vec<String>, style: LineStyle) -> u32 {
        let dash: Dash = style.into();
        let mut st = self.state.lock().unwrap();
        let page = st.doc.page();
        let changed: Vec<Item> = page
            .items
            .iter()
            .filter(|it| ids.contains(&it.id) && page.is_editable(&it.id))
            .filter_map(|it| match &it.content {
                Content::Stroke(s) if s.dash != dash => {
                    let mut it = it.clone();
                    if let Content::Stroke(s) = &mut it.content {
                        s.dash = dash;
                    }
                    Some(it)
                }
                _ => None,
            })
            .collect();
        let n = changed.len() as u32;
        if n > 0 {
            let op = Op::update(st.doc.page(), changed);
            st.commit(op);
        }
        n
    }

    /// The line style shared by the strokes among `ids`, or nothing when there are none or
    /// they differ (for the selection menu).
    pub fn items_line_style(&self, ids: Vec<String>) -> Option<LineStyle> {
        let st = self.state.lock().unwrap();
        let mut styles = st
            .doc
            .page()
            .items
            .iter()
            .filter(|it| ids.contains(&it.id))
            .filter_map(|it| match &it.content {
                Content::Stroke(s) => Some(s.dash),
                _ => None,
            });
        let first = styles.next()?;
        styles.all(|d| d == first).then(|| first.into())
    }

    /// How many of `ids` are strokes or drawn shapes, which a line style applies to (the
    /// selection menu offers *Line style* only when there is one).
    pub fn items_stroke_count(&self, ids: Vec<String>) -> u32 {
        let st = self.state.lock().unwrap();
        st.doc
            .page()
            .items
            .iter()
            .filter(|it| ids.contains(&it.id) && matches!(it.content, Content::Stroke(_)))
            .count() as u32
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::InkTool;

    fn line(n: usize) -> Vec<Point> {
        (0..=n).map(|i| Point::xy(i as f64, 0.0)).collect()
    }

    fn pieces(v: &[Point]) -> Vec<Vec<Point>> {
        v.split(is_break).map(|p| p.to_vec()).collect()
    }

    #[test]
    fn solid_is_unchanged_and_dashes_follow_the_pattern() {
        let pts = line(100);
        assert_eq!(dashed(&pts, 2.0, Dash::Solid, DashScale::default()), pts);
        let d = dashed(&pts, 2.0, Dash::Dashed, DashScale::default());
        let (on, off) = pattern(Dash::Dashed, 2.0, DashScale::default());
        let ps = pieces(&d);
        assert_eq!(ps.len(), (100.0 / (on + off)).ceil() as usize);
        for p in &ps[..ps.len() - 1] {
            let len = p.last().unwrap().x - p[0].x;
            assert!((len - on).abs() < 1e-9, "dash length {len}");
        }
        for w in ps.windows(2) {
            let gap = w[1][0].x - w[0].last().unwrap().x;
            assert!((gap - off).abs() < 1e-9, "gap {gap}");
        }
    }

    #[test]
    fn the_scale_stretches_dashes_and_gaps_and_is_kept_in_range() {
        let base = pattern(Dash::Dashed, 2.0, DashScale::default());
        let (on, off) = pattern(Dash::Dashed, 2.0, DashScale::new(2.0, 0.5));
        assert!((on - base.0 * 2.0).abs() < 1e-9 && (off - base.1 * 0.5).abs() < 1e-9);
        // Dots keep their size; only the space changes.
        let dot = pattern(Dash::Dotted, 2.0, DashScale::default());
        let wide = pattern(Dash::Dotted, 2.0, DashScale::new(3.0, 3.0));
        assert_eq!(wide.0, dot.0);
        assert!((wide.1 - dot.1 * 3.0).abs() < 1e-9);
        // Out of range or not a number: clamped, or the usual value.
        assert_eq!(DashScale::new(100.0, 0.0), DashScale { len: 4.0, gap: 0.25 });
        assert_eq!(DashScale::new(f64::NAN, 1.0).len, 1.0);
        assert_eq!(
            DashScale::from_text(&DashScale::new(1.5, 2.0).to_text()),
            DashScale::new(1.5, 2.0)
        );
        assert_eq!(DashScale::from_text("junk"), DashScale::default());
    }

    #[test]
    fn the_exchange_format_names_match_the_web_app() {
        let mut s = nb_model::Stroke {
            tool: nb_model::Tool::Pen,
            color: 0,
            width: 2.0,
            dash: Dash::Dashed,
            dash_scale: DashScale::new(2.0, 1.0),
            points: vec![],
            interp: None,
            frame: nb_model::IDENTITY,
        };
        let j = serde_json::to_value(&s).unwrap();
        assert_eq!(j["dashLen"], 2.0);
        s.dash_scale = DashScale::default();
        let j = serde_json::to_value(&s).unwrap();
        assert!(j.get("dashLen").is_none() && j.get("dashGap").is_none());
        let back: nb_model::Stroke = serde_json::from_str(
            r#"{"tool":"pen","color":0,"width":2,"dash":"dotted","dashGap":3,"points":[],"interp":null}"#,
        )
        .unwrap();
        assert_eq!(back.dash_scale, DashScale { len: 1.0, gap: 3.0 });
    }

    #[test]
    fn dots_are_evenly_spaced_and_corners_keep_the_rhythm() {
        // An L: 0,0 → 40,0 → 40,40.
        let mut pts = line(40);
        pts.extend((1..=40).map(|i| Point::xy(40.0, i as f64)));
        let d = dashed(&pts, 2.0, Dash::Dotted, DashScale::default());
        let ps = pieces(&d);
        let (_, off) = pattern(Dash::Dotted, 2.0, DashScale::default());
        assert!(ps.len() >= 80 / ((off + 0.01).ceil() as usize));
        // Every dot is tiny.
        for p in &ps {
            let (a, b) = (p[0], *p.last().unwrap());
            assert!((b.x - a.x).hypot(b.y - a.y) < 0.02 + 1e-9);
        }
    }

    #[test]
    fn breaks_restart_the_pattern_and_single_points_become_dots() {
        let mut pts = line(10);
        pts.push(brk());
        pts.push(Point::xy(50.0, 50.0));
        let d = dashed(&pts, 1.0, Dash::Dashed, DashScale::default());
        let ps = pieces(&d);
        assert_eq!(ps.last().unwrap()[0].x, 50.0);
        assert!(d.iter().any(is_break));
    }

    #[test]
    fn styles_apply_to_new_ink_and_shapes_and_to_a_selection() {
        let doc = PageDoc::new_in_memory();
        doc.set_line_style(LineStyle::Dashed);
        doc.begin_stroke(InkTool::Pen, 0, 2.0, 0.0, 0.0, 0.5);
        for i in 1..30 {
            doc.add_point(i as f64 * 4.0, 0.0, 0.5);
        }
        doc.end_stroke(1.0, false);
        let pen = doc.layout()[0].split(':').next().unwrap().to_string();
        doc.set_line_style(LineStyle::Dotted);
        let shape = doc
            .add_shape(
                "circle".into(),
                200.0,
                200.0,
                240.0,
                200.0,
                0,
                false,
                8.0,
                InkTool::Pen,
                0,
                2.0,
            )
            .unwrap();
        assert_eq!(doc.items_line_style(vec![pen.clone()]), Some(LineStyle::Dashed));
        assert_eq!(doc.items_line_style(vec![shape.clone()]), Some(LineStyle::Dotted));
        assert_eq!(doc.items_line_style(vec![pen.clone(), shape.clone()]), None);
        assert_eq!(
            doc.items_stroke_count(vec![pen.clone(), shape.clone(), "nope".into()]),
            2
        );
        // Dashed ink is drawn as a broken line, not a filled outline.
        for key in doc.layout() {
            let r = doc.geometry(key).unwrap();
            assert!(r.kind == crate::GeometryKind::Line && !r.closed);
            assert!(r.coords.iter().any(|c| c.is_nan()));
        }
        // Restyle both as one undo step.
        assert_eq!(
            doc.set_items_line_style(vec![pen.clone(), shape.clone()], LineStyle::Solid),
            2
        );
        assert_eq!(
            doc.items_line_style(vec![pen.clone(), shape.clone()]),
            Some(LineStyle::Solid)
        );
        assert!(doc.undo());
        assert_eq!(doc.items_line_style(vec![shape]), Some(LineStyle::Dotted));
        assert_eq!(doc.items_line_style(vec![pen]), Some(LineStyle::Dashed));
    }

    #[test]
    fn the_style_survives_a_reload() {
        let dir = std::env::temp_dir().join(format!("kahie-dash-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("p.kpage").to_string_lossy().to_string();
        let _ = std::fs::remove_file(&path);
        {
            let doc = PageDoc::open(path.clone()).unwrap();
            doc.set_line_style_scaled(LineStyle::Dotted, 1.0, 2.5);
            doc.add_shape(
                "segment".into(),
                0.0,
                0.0,
                100.0,
                0.0,
                0,
                false,
                8.0,
                InkTool::Pen,
                0,
                2.0,
            )
            .unwrap();
            doc.save().unwrap();
        }
        let again = PageDoc::open(path).unwrap();
        let id = again.layout()[0].split(':').next().unwrap().to_string();
        assert_eq!(again.items_line_style(vec![id.clone()]), Some(LineStyle::Dotted));
        let st = again.state.lock().unwrap();
        let scale = st.doc.page().items.iter().find_map(|it| match &it.content {
            Content::Stroke(s) if it.id == id => Some(s.dash_scale),
            _ => None,
        });
        assert_eq!(scale, Some(DashScale { len: 1.0, gap: 2.5 }));
    }
}
