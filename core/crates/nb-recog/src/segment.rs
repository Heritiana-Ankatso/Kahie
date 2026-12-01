//! Groups the strokes of a handwritten line into glyphs (one symbol each).
//!
//! Port of `group()` in Mikajy's `web/core_main.js` (relicensed GPL-3.0-or-later by its owner).
//! Strokes are taken in writing order. A stroke joins the previous glyph when its centre lies
//! over that glyph (crossing strokes of `x`, `+`, `=`), when it is a dot over or under a stem
//! (`i`, `!`, `÷`), or when it starts on a tall stem (a crossbar on `t`). The y axis points down.

use nb_ink::Point;

/// Axis-aligned bounding box.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct BBox {
    pub x0: f64,
    pub y0: f64,
    pub x1: f64,
    pub y1: f64,
}

impl BBox {
    pub fn w(&self) -> f64 {
        self.x1 - self.x0
    }
    pub fn h(&self) -> f64 {
        self.y1 - self.y0
    }
    pub fn cx(&self) -> f64 {
        (self.x0 + self.x1) / 2.0
    }
    pub fn cy(&self) -> f64 {
        (self.y0 + self.y1) / 2.0
    }
    pub fn union(&self, o: &BBox) -> BBox {
        BBox {
            x0: self.x0.min(o.x0),
            y0: self.y0.min(o.y0),
            x1: self.x1.max(o.x1),
            y1: self.y1.max(o.y1),
        }
    }
    /// Box of a non-empty point list.
    pub fn of(points: &[Point]) -> Option<BBox> {
        let first = points.first()?;
        let mut b = BBox {
            x0: first.x,
            y0: first.y,
            x1: first.x,
            y1: first.y,
        };
        for p in points {
            b.x0 = b.x0.min(p.x);
            b.x1 = b.x1.max(p.x);
            b.y0 = b.y0.min(p.y);
            b.y1 = b.y1.max(p.y);
        }
        Some(b)
    }
}

/// One group of strokes.
#[derive(Clone, Debug, PartialEq)]
pub struct Group {
    /// Indices into the stroke list passed to [`group`].
    pub strokes: Vec<usize>,
    pub bbox: BBox,
    /// Small compared with the largest stroke of the line (a dot, a point).
    pub tiny: bool,
}

/// Splits the strokes of a line into independent sets for [`group`]: every fraction bar with
/// strokes above and below it becomes its own set, its numerator and denominator are split
/// again (nested fractions), and the rest forms one set. Without this, the denominator would
/// be absorbed into the bar's glyph because its centre lies under the bar.
/// Returns sets of stroke indices; empty strokes are dropped.
pub fn split_fractions(strokes: &[Vec<Point>]) -> Vec<Vec<usize>> {
    let all: Vec<usize> = (0..strokes.len()).filter(|&i| !strokes[i].is_empty()).collect();
    let boxes: Vec<Option<BBox>> = strokes.iter().map(|s| BBox::of(s)).collect();
    split_set(&boxes, &all, 0)
}

fn split_set(boxes: &[Option<BBox>], set: &[usize], depth: usize) -> Vec<Vec<usize>> {
    let b = |i: usize| boxes[i].expect("non-empty stroke");
    if set.len() < 3 || depth > 4 {
        return vec![set.to_vec()];
    }
    let mut hs: Vec<f64> = set
        .iter()
        .filter(|&&i| b(i).h() >= 0.2 * b(i).w())
        .map(|&i| b(i).h())
        .collect();
    hs.sort_by(f64::total_cmp);
    let ref_h = hs.get(hs.len() / 2).copied().unwrap_or(30.0).max(30.0);
    let is_bar = |i: usize| b(i).w() >= 1.5 * ref_h && b(i).h() < 0.2 * b(i).w();
    // Widest bar that has strokes both above and below it.
    let mut bars: Vec<usize> = set.iter().copied().filter(|&i| is_bar(i)).collect();
    bars.sort_by(|&x, &y| b(y).w().total_cmp(&b(x).w()));
    for bar in bars {
        let bb = b(bar);
        let inside = |i: usize| i != bar && b(i).cx() >= bb.x0 - 12.0 && b(i).cx() <= bb.x1 + 12.0;
        let up: Vec<usize> = set
            .iter()
            .copied()
            .filter(|&i| inside(i) && b(i).cy() < bb.cy() - 4.0)
            .collect();
        let dn: Vec<usize> = set
            .iter()
            .copied()
            .filter(|&i| inside(i) && b(i).cy() > bb.cy() + 4.0)
            .collect();
        if up.is_empty() || dn.is_empty() {
            continue;
        }
        let rest: Vec<usize> = set
            .iter()
            .copied()
            .filter(|i| *i != bar && !up.contains(i) && !dn.contains(i))
            .collect();
        let mut out = vec![vec![bar]];
        out.extend(split_set(boxes, &up, depth + 1));
        out.extend(split_set(boxes, &dn, depth + 1));
        if !rest.is_empty() {
            out.extend(split_set(boxes, &rest, depth + 1));
        }
        return out;
    }
    vec![set.to_vec()]
}

/// Groups `strokes` (writing order). `vin[i]` marks the √ stroke whose cover bar was split off
/// by the caller; such a glyph never absorbs strokes by horizontal overlap. Empty strokes are ignored.
pub fn group(strokes: &[Vec<Point>], vin: &[bool]) -> Vec<Group> {
    let boxes: Vec<Option<BBox>> = strokes.iter().map(|s| BBox::of(s)).collect();
    let reference = boxes.iter().flatten().fold(40.0f64, |m, b| m.max(b.w().max(b.h())));
    let is_tiny = |b: &BBox| b.w() < 0.2 * reference && b.h() < 0.2 * reference;
    let mut groups: Vec<Group> = Vec::new();
    for (i, s) in strokes.iter().enumerate() {
        let Some(b) = boxes[i] else { continue };
        let tiny = is_tiny(&b);
        let cx = b.cx();
        if let Some(g) = groups.last_mut() {
            let first_vin = vin.get(g.strokes[0]).copied().unwrap_or(false);
            let m = if first_vin {
                0.0
            } else {
                0.18 * g.bbox.h().max(g.bbox.w()).max(30.0)
            };
            let bar = g.bbox.w() > 2.5 * g.bbox.h().max(1.0);
            let stem = g.bbox.h() > 1.3 * g.bbox.w() && g.bbox.h() > 25.0;
            let cy = b.cy();
            let dot_a = tiny && stem && cy < g.bbox.y0 && g.bbox.y0 - cy < 0.7 * g.bbox.h();
            let dot_b = tiny && stem && cy > g.bbox.y1 + 0.1 * g.bbox.h() && cy - g.bbox.y1 < 0.6 * g.bbox.h();
            let p0 = &s[0];
            let h = g.bbox.h();
            let touch = stem
                && !tiny
                && b.w() > 0.2 * h
                && p0.x >= g.bbox.x0 - 0.1 * h
                && p0.x <= g.bbox.x1 + 0.1 * h
                && p0.y >= g.bbox.y0 - 0.1 * h
                && p0.y <= g.bbox.y1 + 0.1 * h;
            // A tiny stroke whose centre lies inside the glyph's box is ink on that glyph (the tail
            // or end of a stroke), not a dot: dots sit beside, above or below.
            let inside = tiny
                && cx >= g.bbox.x0
                && cx <= g.bbox.x1
                && cy >= g.bbox.y0 - 0.1 * h
                && cy <= g.bbox.y1 + 0.1 * h
                && !bar;
            if touch
                || inside
                || (cx >= g.bbox.x0 - m && cx <= g.bbox.x1 + m && (!tiny || bar || g.tiny || dot_a || dot_b))
            {
                g.strokes.push(i);
                g.bbox = g.bbox.union(&b);
                g.tiny = g.tiny && tiny;
                continue;
            }
        }
        groups.push(Group {
            strokes: vec![i],
            bbox: b,
            tiny,
        });
    }
    for g in &mut groups {
        g.tiny = is_tiny(&g.bbox);
    }
    groups
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    pub fn p(x: f64, y: f64) -> Point {
        Point { x, y, p: 0.5, t: 0.0 }
    }
    pub fn line(a: (f64, f64), b: (f64, f64)) -> Vec<Point> {
        vec![p(a.0, a.1), p((a.0 + b.0) / 2.0, (a.1 + b.1) / 2.0), p(b.0, b.1)]
    }

    #[test]
    fn plus_and_equals_are_one_glyph_each() {
        // "+" then "=" : plus = vertical + horizontal, equals = two bars.
        let s = vec![
            line((100.0, 70.0), (100.0, 130.0)),
            line((70.0, 100.0), (130.0, 100.0)),
            line((200.0, 85.0), (260.0, 85.0)),
            line((200.0, 115.0), (260.0, 115.0)),
        ];
        let g = group(&s, &[]);
        assert_eq!(g.len(), 2);
        assert_eq!(g[0].strokes, vec![0, 1]);
        assert_eq!(g[1].strokes, vec![2, 3]);
    }

    #[test]
    fn dot_over_stem_joins_i() {
        let s = vec![line((100.0, 90.0), (100.0, 140.0)), line((100.0, 70.0), (101.0, 72.0))];
        let g = group(&s, &[]);
        assert_eq!(g.len(), 1);
        assert!(!g[0].tiny);
    }

    #[test]
    fn separate_symbols_stay_separate() {
        // x (two crossing strokes) + 1: three glyphs would be wrong, two is right.
        let s = vec![
            line((50.0, 70.0), (90.0, 130.0)),
            line((90.0, 70.0), (50.0, 130.0)),
            line((200.0, 70.0), (200.0, 130.0)),
        ];
        let g = group(&s, &[]);
        assert_eq!(g.len(), 2);
        assert_eq!(g[0].strokes, vec![0, 1]);
        assert_eq!(g[1].strokes, vec![2]);
    }

    #[test]
    fn fraction_parts_are_split_before_grouping() {
        // 1 over 2, bar between them.
        let s = vec![
            line((50.0, 0.0), (50.0, 50.0)),
            line((10.0, 62.0), (100.0, 62.0)),
            line((40.0, 80.0), (60.0, 80.0)),
            line((60.0, 80.0), (60.0, 130.0)),
        ];
        let sets = split_fractions(&s);
        assert_eq!(sets.len(), 3);
        assert!(sets.iter().any(|x| x == &vec![1]));
        // Without the split the bar swallows the denominator.
        assert!(group(&s, &[]).len() < 3);
        // An equals sign is not a fraction.
        let eq = vec![
            line((0.0, 85.0), (60.0, 85.0)),
            line((0.0, 115.0), (60.0, 115.0)),
            line((200.0, 60.0), (200.0, 130.0)),
        ];
        assert_eq!(split_fractions(&eq).len(), 1);
    }

    #[test]
    fn tiny_stroke_inside_a_glyph_belongs_to_it() {
        let s = vec![line((92.0, 60.0), (108.0, 140.0)), line((100.0, 120.0), (101.0, 121.0))];
        assert_eq!(group(&s, &[]).len(), 1);
    }

    #[test]
    fn t_crossbar_touches_stem() {
        let s = vec![line((100.0, 60.0), (100.0, 140.0)), line((80.0, 80.0), (125.0, 80.0))];
        assert_eq!(group(&s, &[]).len(), 1);
    }

    #[test]
    fn stray_dot_far_from_a_glyph_is_alone() {
        let s = vec![
            line((100.0, 60.0), (100.0, 140.0)),
            line((300.0, 130.0), (301.0, 131.0)),
        ];
        let g = group(&s, &[]);
        assert_eq!(g.len(), 2);
        assert!(g[1].tiny);
    }

    #[test]
    fn empty_strokes_are_skipped() {
        let s = vec![vec![], line((0.0, 0.0), (0.0, 50.0))];
        let g = group(&s, &[]);
        assert_eq!(g.len(), 1);
        assert_eq!(g[0].strokes, vec![1]);
    }
}
