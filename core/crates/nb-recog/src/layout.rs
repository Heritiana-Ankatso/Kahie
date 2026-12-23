//! Page layout: from raw strokes to regions in reading order.
//!
//! A page of notes is not one column of text. It has several columns, boxed results
//! (`Rappel`, a framed final answer), rules and braces that separate a side computation from the
//! main one, tables of signs or variations, and figures. Reading such a page line by line from
//! top to bottom scrambles it, so before any recognition the strokes are split into regions:
//!
//! 1. **Rules**: long, straight, thin strokes. Horizontal and vertical rules that cross form a
//!    **table** together with the strokes inside them. The other rules are **separators**.
//! 2. **Frames**: large closed strokes that enclose other strokes make a **boxed** region
//!    (a framed result, or a circled group in a figure).
//! 3. The remaining strokes are clustered by proximity; a separator between two strokes keeps
//!    them apart. A cluster dominated by long strokes is a **figure**, the rest is **text**
//!    (words and formulas; telling them apart is the recogniser's job).
//! 4. Regions are put in reading order with a recursive XY-cut (a gap across the whole width
//!    splits top from bottom first, then a gap across the whole height splits left from right).
//!
//! Everything is plain geometry in page units (y down) and needs no model. Thresholds are
//! relative to the size of the handwriting on the page ([`text_height`]), so they hold for
//! small and large writing alike.

use crate::segment::BBox;
use nb_ink::{dist, dist_to_segment, path_length, Point};

/// What a region contains.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RegionKind {
    /// Words and formulas.
    Text,
    /// A drawing: curves, arrows, axes, graphs, shapes.
    Figure,
    /// A table (signs, variations, values): ruled cells with text inside.
    Table,
}

/// A part of the page to be read on its own.
#[derive(Clone, Debug, PartialEq)]
pub struct Region {
    pub kind: RegionKind,
    /// The strokes of the region (indices into the page's strokes), in input order.
    pub strokes: Vec<usize>,
    pub bbox: BBox,
    /// The region is inside a frame (a box or a circle) drawn around it.
    pub boxed: bool,
}

/// The result of [`analyse`].
#[derive(Clone, Debug, PartialEq)]
pub struct Layout {
    /// Regions in reading order.
    pub regions: Vec<Region>,
    /// Strokes that are separators between regions (rules, braces): not part of any region.
    pub separators: Vec<usize>,
    /// Strokes of frames that enclose a boxed region.
    pub frames: Vec<usize>,
}

struct Info {
    bb: BBox,
    len: f64,
    /// Total turning (radians) per text height of path, once the pen jitter is smoothed away.
    /// Cursive writing loops all the time (several radians per height); a line, an arc or an
    /// axis hardly turns. Set by [`analyse`] once the text height is known.
    turning: f64,
    /// A long, smooth stroke: part of a drawing (an axis, a curve, an arrow shaft, a big loop).
    figure: bool,
}

fn info(s: &[Point]) -> Option<Info> {
    Some(Info {
        bb: BBox::of(s)?,
        len: path_length(s),
        turning: 0.0,
        figure: false,
    })
}

/// Total absolute turning of a path per `h` of its length, measured on points `h / 4` apart.
fn turning_per_h(s: &[Point], h: f64) -> f64 {
    let step = (h / 4.0).max(1.0);
    let mut pts: Vec<Point> = vec![s[0]];
    for &p in &s[1..] {
        if dist(*pts.last().unwrap(), p) >= step {
            pts.push(p);
        }
    }
    if pts.len() < 3 {
        return 0.0;
    }
    let mut total = 0.0;
    for w in pts.windows(3) {
        let a = (w[1].y - w[0].y).atan2(w[1].x - w[0].x);
        let b = (w[2].y - w[1].y).atan2(w[2].x - w[1].x);
        let mut d = (b - a).abs();
        if d > std::f64::consts::PI {
            d = 2.0 * std::f64::consts::PI - d;
        }
        total += d;
    }
    total / ((pts.len() - 1) as f64 * step / h).max(1e-9)
}

/// Typical height of the handwriting: the median height of the small strokes (letters, digits,
/// symbols), which are the large majority on a page of notes.
pub fn text_height(strokes: &[Vec<Point>]) -> f64 {
    let mut h: Vec<f64> = strokes
        .iter()
        .filter_map(|s| BBox::of(s))
        .map(|b| b.h().max(b.w()))
        .filter(|&d| d > 1.0)
        .collect();
    if h.is_empty() {
        return 20.0;
    }
    h.sort_by(f64::total_cmp);
    // The median of all strokes; letters are small, so this is the height of a letter.
    let m = h[h.len() / 2];
    // Handwriting letters are about a line height; a line is about 1.6 letters tall.
    (m * 1.6).clamp(8.0, 200.0)
}

#[derive(Clone, Copy, PartialEq)]
enum Rule {
    Horizontal,
    Vertical,
}

/// A long, straight, thin stroke.
fn rule(i: &Info, s: &[Point], h: f64) -> Option<Rule> {
    let (w, hh) = (i.bb.w(), i.bb.h());
    let (long, thin) = if w >= hh { (w, hh) } else { (hh, w) };
    if long < 6.0 * h || i.len > 1.1 * long.max(1.0) + h || thin > 0.07 * long + 0.3 * h {
        return None;
    }
    // Not closed.
    if dist(s[0], s[s.len() - 1]) < 0.5 * i.len {
        // A long stroke that comes back on itself is not a rule.
        return None;
    }
    Some(if w >= hh { Rule::Horizontal } else { Rule::Vertical })
}

fn inflate(b: &BBox, dx: f64, dy: f64) -> BBox {
    BBox {
        x0: b.x0 - dx,
        y0: b.y0 - dy,
        x1: b.x1 + dx,
        y1: b.y1 + dy,
    }
}

fn overlaps(a: &BBox, b: &BBox) -> bool {
    a.x0 <= b.x1 && b.x0 <= a.x1 && a.y0 <= b.y1 && b.y0 <= a.y1
}

fn contains_centre(outer: &BBox, inner: &BBox) -> bool {
    inner.cx() >= outer.x0 && inner.cx() <= outer.x1 && inner.cy() >= outer.y0 && inner.cy() <= outer.y1
}

struct Dsu(Vec<usize>);
impl Dsu {
    fn new(n: usize) -> Dsu {
        Dsu((0..n).collect())
    }
    fn find(&mut self, x: usize) -> usize {
        let mut r = x;
        while self.0[r] != r {
            r = self.0[r];
        }
        let mut c = x;
        while self.0[c] != r {
            let n = self.0[c];
            self.0[c] = r;
            c = n;
        }
        r
    }
    fn union(&mut self, a: usize, b: usize) {
        let (a, b) = (self.find(a), self.find(b));
        if a != b {
            self.0[b] = a;
        }
    }
}

/// Does the straight line from `a` to `b` cross the box `r`?
fn segment_hits(a: (f64, f64), b: (f64, f64), r: &BBox) -> bool {
    // Liang–Barsky.
    let (dx, dy) = (b.0 - a.0, b.1 - a.1);
    let (mut t0, mut t1) = (0.0f64, 1.0f64);
    for (p, q) in [(-dx, a.0 - r.x0), (dx, r.x1 - a.0), (-dy, a.1 - r.y0), (dy, r.y1 - a.1)] {
        if p == 0.0 {
            if q < 0.0 {
                return false;
            }
        } else {
            let t = q / p;
            if p < 0.0 {
                t0 = t0.max(t);
            } else {
                t1 = t1.min(t);
            }
            if t0 > t1 {
                return false;
            }
        }
    }
    true
}

/// A horizontal rule with writing right above and right below it, across its width.
fn is_fraction_bar(i: usize, infos: &[Option<Info>], h: f64) -> bool {
    let Some(b) = infos[i].as_ref().map(|x| x.bb) else {
        return false;
    };
    let side = |above: bool| {
        infos.iter().enumerate().any(|(j, o)| {
            j != i
                && o.as_ref().is_some_and(|o| {
                    let near = if above { b.y0 - o.bb.y1 } else { o.bb.y0 - b.y1 };
                    let across = o.bb.cx() >= b.x0 && o.bb.cx() <= b.x1;
                    across && (-0.3 * h..0.7 * h).contains(&near) && o.bb.w() < 0.6 * b.w().max(1.0)
                })
        })
    };
    side(true) && side(false)
}

/// Splits the strokes of a page into regions in reading order.
pub fn analyse(strokes: &[Vec<Point>]) -> Layout {
    let h = text_height(strokes);
    let infos: Vec<Option<Info>> = strokes
        .iter()
        .map(|s| {
            let mut i = info(s)?;
            if i.len > 4.5 * h {
                i.turning = turning_per_h(s, h);
                let closed = s.len() > 3 && dist(s[0], s[s.len() - 1]) < 0.18 * i.len;
                // An underline or a fraction bar is long but flat: it is writing. A small loop
                // around a number is an annotation, not a drawing.
                let flat = i.bb.h() < 0.25 * h && i.bb.w() < 12.0 * h;
                i.figure = i.turning < 1.5 && !flat && !(closed && i.len < 12.0 * h);
            }
            Some(i)
        })
        .collect();
    let mut infos = infos;
    // A long straight horizontal stroke with writing right above it (an underline) or right
    // above and below it (a fraction bar) is part of that writing, not a drawing.
    for i in 0..infos.len() {
        let Some(b) = infos[i]
            .as_ref()
            .filter(|x| x.figure && x.bb.w() > 6.0 * x.bb.h())
            .map(|x| x.bb)
        else {
            continue;
        };
        let count = |above: bool| {
            infos
                .iter()
                .enumerate()
                .filter(|&(j, o)| {
                    j != i
                        && o.as_ref().is_some_and(|o| {
                            let gap = if above { b.y0 - o.bb.y1 } else { o.bb.y0 - b.y1 };
                            !o.figure && o.bb.cx() >= b.x0 && o.bb.cx() <= b.x1 && (-0.3 * h..0.7 * h).contains(&gap)
                        })
                })
                .count()
        };
        let (up, down) = (count(true), count(false));
        if up >= 3 || (up >= 1 && down >= 1) {
            infos[i].as_mut().unwrap().figure = false;
        }
    }
    let n = strokes.len();
    let mut taken = vec![false; n];
    let mut regions: Vec<Region> = Vec::new();
    let mut separators = Vec::new();
    let mut frames = Vec::new();

    // 1. Rules, tables and separators.
    let rules: Vec<(usize, Rule)> = (0..n)
        .filter_map(|i| {
            let inf = infos[i].as_ref()?;
            rule(inf, &strokes[i], h).map(|r| (i, r))
        })
        .collect();
    let mut dsu = Dsu::new(rules.len());
    for a in 0..rules.len() {
        for b in a + 1..rules.len() {
            if rules[a].1 != rules[b].1 {
                let (ba, bb) = (
                    infos[rules[a].0].as_ref().unwrap().bb,
                    infos[rules[b].0].as_ref().unwrap().bb,
                );
                // The rules cross or meet in a T: the vertical one spans the height of the
                // horizontal one, and the horizontal one spans the position of the vertical.
                let (hz, vt) = if rules[a].1 == Rule::Horizontal {
                    (ba, bb)
                } else {
                    (bb, ba)
                };
                let m = 0.7 * h;
                if vt.cx() >= hz.x0 - m && vt.cx() <= hz.x1 + m && hz.cy() >= vt.y0 - m && hz.cy() <= vt.y1 + m {
                    dsu.union(a, b);
                }
            }
        }
    }
    let mut groups: Vec<Vec<usize>> = Vec::new();
    {
        let mut idx: Vec<Option<usize>> = vec![None; rules.len()];
        for r in 0..rules.len() {
            let root = dsu.find(r);
            let g = *idx[root].get_or_insert_with(|| {
                groups.push(Vec::new());
                groups.len() - 1
            });
            groups[g].push(r);
        }
    }
    for g in groups {
        let has_h = g.iter().any(|&r| rules[r].1 == Rule::Horizontal);
        let has_v = g.iter().any(|&r| rules[r].1 == Rule::Vertical);
        let (nh, nv) = (
            g.iter().filter(|&&r| rules[r].1 == Rule::Horizontal).count(),
            g.iter().filter(|&&r| rules[r].1 == Rule::Vertical).count(),
        );
        // Two axes cross too; a table has at least a third rule (a header line, a second row).
        if has_h && has_v && nh + nv >= 3 {
            let bb = g
                .iter()
                .map(|&r| infos[rules[r].0].as_ref().unwrap().bb)
                .reduce(|a, b| a.union(&b))
                .unwrap();
            // The table also holds the text beside its rules (a row label is left of the vertical
            // rule, the last column may stick out of the horizontal rules).
            let area = inflate(&bb, 0.5 * h, 0.3 * h);
            let mut st: Vec<usize> = g.iter().map(|&r| rules[r].0).collect();
            for i in 0..n {
                if taken[i] || st.contains(&i) {
                    continue;
                }
                if infos[i].as_ref().is_some_and(|inf| contains_centre(&area, &inf.bb)) {
                    st.push(i);
                }
            }
            st.sort_unstable();
            for &i in &st {
                taken[i] = true;
            }
            let full = st
                .iter()
                .filter_map(|&i| infos[i].as_ref().map(|x| x.bb))
                .reduce(|a, b| a.union(&b))
                .unwrap_or(bb);
            regions.push(Region {
                kind: RegionKind::Table,
                strokes: st,
                bbox: full,
                boxed: false,
            });
        } else {
            for &r in &g {
                let i = rules[r].0;
                // A bar with writing right above and right below it is a fraction bar: it stays
                // in its text.
                if rules[r].1 == Rule::Horizontal && is_fraction_bar(i, &infos, h) {
                    continue;
                }
                separators.push(i);
                taken[i] = true;
            }
        }
    }

    // 2. Frames: a large closed stroke around other strokes.
    let mut frame_ids: Vec<usize> = Vec::new();
    for i in 0..n {
        if taken[i] {
            continue;
        }
        let Some(inf) = infos[i].as_ref() else { continue };
        let closed = strokes[i].len() > 3 && dist(strokes[i][0], strokes[i][strokes[i].len() - 1]) < 0.18 * inf.len;
        if !closed || inf.bb.w() < 4.0 * h || inf.bb.h() < 1.6 * h {
            continue;
        }
        let inside = (0..n)
            .filter(|&j| j != i && !taken[j])
            .filter(|&j| {
                infos[j]
                    .as_ref()
                    .is_some_and(|o| contains_centre(&inf.bb, &o.bb) && o.bb.w() < inf.bb.w() && o.bb.h() < inf.bb.h())
            })
            .collect::<Vec<_>>();
        // A loop around a drawing (a circled group of vertices) is part of the drawing.
        let drawing = inside.iter().any(|&j| infos[j].as_ref().is_some_and(|o| o.figure));
        if inside.len() >= 2 && !drawing {
            frame_ids.push(i);
        }
    }
    // A frame inside another frame is kept apart; assign each stroke to the smallest frame
    // that holds it.
    frame_ids.sort_by(|&a, &b| {
        let (x, y) = (infos[a].as_ref().unwrap().bb, infos[b].as_ref().unwrap().bb);
        (x.w() * x.h()).total_cmp(&(y.w() * y.h()))
    });
    let mut frame_members: Vec<Vec<usize>> = vec![Vec::new(); frame_ids.len()];
    for j in 0..n {
        if taken[j] || frame_ids.contains(&j) {
            continue;
        }
        let Some(o) = infos[j].as_ref() else { continue };
        if let Some(f) = frame_ids
            .iter()
            .position(|&f| contains_centre(&infos[f].as_ref().unwrap().bb, &o.bb))
        {
            frame_members[f].push(j);
        }
    }
    for (k, &f) in frame_ids.iter().enumerate() {
        frames.push(f);
        taken[f] = true;
        let members = std::mem::take(&mut frame_members[k]);
        for &j in &members {
            taken[j] = true;
        }
        // The members are clustered below like the rest of the page, then marked boxed.
        let before = regions.len();
        cluster(strokes, &infos, &members, &separators, h, &mut regions);
        for r in &mut regions[before..] {
            r.boxed = true;
        }
    }

    // 3. Cluster what is left.
    let rest: Vec<usize> = (0..n).filter(|&i| !taken[i]).collect();
    cluster(strokes, &infos, &rest, &separators, h, &mut regions);

    merge_drawings(&mut regions);
    // A frame drawn around (part of) a drawing is part of that drawing.
    let mut loose = Vec::new();
    for f in frames {
        let c = infos[f].as_ref().map(|x| x.bb);
        match regions
            .iter_mut()
            .find(|r| r.kind == RegionKind::Figure && c.is_some_and(|c| contains_centre(&r.bbox, &c)))
        {
            Some(r) => {
                r.strokes.push(f);
                r.strokes.sort_unstable();
                if let Some(c) = c {
                    r.bbox = r.bbox.union(&c);
                }
            }
            None => loose.push(f),
        }
    }
    let frames = loose;

    // 4. Reading order.
    let order = reading_order(&regions.iter().map(|r| r.bbox).collect::<Vec<_>>());
    let mut sorted: Vec<Option<Region>> = regions.into_iter().map(Some).collect();
    let regions = order.into_iter().filter_map(|i| sorted[i].take()).collect();
    Layout {
        regions,
        separators,
        frames,
    }
}

/// Drawings whose boxes overlap are one drawing, and a few stray strokes inside a drawing's
/// box (the dots of vertices, a label) belong to it.
fn merge_drawings(regions: &mut Vec<Region>) {
    loop {
        let mut merged = false;
        'search: for a in 0..regions.len() {
            for b in 0..regions.len() {
                if a == b || regions[a].kind != RegionKind::Figure {
                    continue;
                }
                let (ba, bb) = (regions[a].bbox, regions[b].bbox);
                let join = match regions[b].kind {
                    RegionKind::Figure => overlaps(&ba, &bb),
                    RegionKind::Text => regions[b].strokes.len() <= 12 && contains_centre(&ba, &bb),
                    RegionKind::Table => false,
                };
                if join {
                    let other = regions.remove(b);
                    let a = if b < a { a - 1 } else { a };
                    let r = &mut regions[a];
                    r.strokes.extend(other.strokes);
                    r.strokes.sort_unstable();
                    r.bbox = r.bbox.union(&other.bbox);
                    r.boxed = false;
                    merged = true;
                    break 'search;
                }
            }
        }
        if !merged {
            return;
        }
    }
}

/// Is any point of `a` within `d` of the path `b`?
fn near(a: &[Point], b: &[Point], d: f64) -> bool {
    let step = (a.len() / 40).max(1);
    a.iter()
        .step_by(step)
        .any(|&p| b.windows(2).any(|w| dist_to_segment(p, w[0], w[1]) <= d) || (b.len() == 1 && dist(p, b[0]) <= d))
}

/// Groups `ids` into drawing and text regions.
///
/// Drawings come first: the long smooth strokes that touch each other form one drawing, and the
/// small strokes touching it (ticks, arrowheads, labels written on the axes) join it. What is
/// left is clustered by proximity into text blocks, which a drawing never joins.
fn cluster(
    strokes: &[Vec<Point>],
    infos: &[Option<Info>],
    ids: &[usize],
    separators: &[usize],
    h: f64,
    out: &mut Vec<Region>,
) {
    if ids.is_empty() {
        return;
    }
    let bb = |i: usize| infos[i].as_ref().unwrap().bb;
    // 1. Drawings.
    let near_to = |x: usize, y: usize| {
        overlaps(&inflate(&bb(x), 0.6 * h, 0.6 * h), &bb(y)) && near(&strokes[x], &strokes[y], 0.6 * h)
    };
    let mut figs: Vec<usize> = ids
        .iter()
        .copied()
        .filter(|&i| infos[i].as_ref().is_some_and(|x| x.figure))
        .collect();
    // A closed loop that no line touches is an annotation (a circled number), not a drawing.
    let closed = |i: usize| {
        strokes[i].len() > 3
            && dist(strokes[i][0], strokes[i][strokes[i].len() - 1]) < 0.18 * infos[i].as_ref().unwrap().len
    };
    let all = figs.clone();
    figs.retain(|&f| !closed(f) || all.iter().any(|&g| g != f && near_to(f, g)));
    // Strokes and the drawing they touch form one component; a small stroke touching two
    // drawings (a vertex where edges meet) joins them.
    let pool: Vec<usize> = ids.to_vec();
    let mut dd = Dsu::new(pool.len());
    let pos = |i: usize| pool.iter().position(|&x| x == i).unwrap();
    for (ai, &a) in figs.iter().enumerate() {
        for &b in &figs[ai + 1..] {
            if near_to(a, b) {
                dd.union(pos(a), pos(b));
            }
        }
        for &c in &pool {
            if !figs.contains(&c) && near_to(c, a) {
                dd.union(pos(a), pos(c));
            }
        }
    }
    let mut drawings: Vec<Vec<usize>> = Vec::new();
    let mut left: Vec<usize> = Vec::new();
    {
        let mut roots: Vec<(usize, usize)> = Vec::new(); // (dsu root, drawing index)
        for &f in &figs {
            let r = dd.find(pos(f));
            if !roots.iter().any(|&(x, _)| x == r) {
                roots.push((r, drawings.len()));
                drawings.push(Vec::new());
            }
        }
        for &i in &pool {
            let r = dd.find(pos(i));
            match roots.iter().find(|&&(x, _)| x == r) {
                Some(&(_, g)) => drawings[g].push(i),
                None => left.push(i),
            }
        }
    }
    for members in drawings {
        out.push(region_of(infos, members, RegionKind::Figure));
    }
    // 2. Text blocks.
    let seps: Vec<BBox> = separators
        .iter()
        .filter_map(|&s| infos[s].as_ref().map(|i| inflate(&i.bb, 0.3 * h, 0.3 * h)))
        .collect();
    let mut dsu = Dsu::new(left.len());
    for a in 0..left.len() {
        let ia = infos[left[a]].as_ref().unwrap();
        // Words spread more than lines stack: wider reach sideways.
        let ra = inflate(&ia.bb, 2.6 * h, 1.0 * h);
        for b in a + 1..left.len() {
            let ib = infos[left[b]].as_ref().unwrap();
            if !overlaps(&ra, &ib.bb) {
                continue;
            }
            let (ca, cb) = ((ia.bb.cx(), ia.bb.cy()), (ib.bb.cx(), ib.bb.cy()));
            if seps
                .iter()
                .any(|s| segment_hits(ca, cb, s) && !overlaps(s, &ia.bb) && !overlaps(s, &ib.bb))
            {
                continue;
            }
            dsu.union(a, b);
        }
    }
    let mut by_root: Vec<(usize, Vec<usize>)> = Vec::new();
    for (k, &id) in left.iter().enumerate() {
        let r = dsu.find(k);
        match by_root.iter_mut().find(|(root, _)| *root == r) {
            Some((_, v)) => v.push(id),
            None => by_root.push((r, vec![id])),
        }
    }
    for (_, members) in by_root {
        out.push(region_of(infos, members, RegionKind::Text));
    }
}

fn region_of(infos: &[Option<Info>], mut members: Vec<usize>, kind: RegionKind) -> Region {
    members.sort_unstable();
    let bbox = members
        .iter()
        .filter_map(|&i| infos[i].as_ref().map(|x| x.bb))
        .reduce(|a, b| a.union(&b))
        .unwrap();
    Region {
        kind,
        strokes: members,
        bbox,
        boxed: false,
    }
}

/// Reading order of boxes: recursive XY-cut, a cut across the whole width first.
pub fn reading_order(boxes: &[BBox]) -> Vec<usize> {
    let mut out = Vec::with_capacity(boxes.len());
    let all: Vec<usize> = (0..boxes.len()).collect();
    cut(boxes, all, &mut out, 0);
    out
}

fn cut(boxes: &[BBox], ids: Vec<usize>, out: &mut Vec<usize>, depth: usize) {
    if ids.len() <= 1 || depth > 40 {
        out.extend(ids);
        return;
    }
    for horizontal in [true, false] {
        let key = |i: usize| {
            if horizontal {
                (boxes[i].y0, boxes[i].y1)
            } else {
                (boxes[i].x0, boxes[i].x1)
            }
        };
        let mut v = ids.clone();
        v.sort_by(|&a, &b| key(a).0.total_cmp(&key(b).0));
        let mut reach = key(v[0]).1;
        for k in 1..v.len() {
            let (lo, hi) = key(v[k]);
            if lo > reach {
                // A gap across everything: the parts before and after read one after the other.
                let (a, b) = v.split_at(k);
                cut(boxes, a.to_vec(), out, depth + 1);
                cut(boxes, b.to_vec(), out, depth + 1);
                return;
            }
            reach = reach.max(hi);
        }
    }
    // No clean cut: top to bottom by the top edge, then left to right.
    let mut v = ids;
    v.sort_by(|&a, &b| {
        boxes[a]
            .y0
            .total_cmp(&boxes[b].y0)
            .then(boxes[a].x0.total_cmp(&boxes[b].x0))
    });
    out.extend(v);
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pt(x: f64, y: f64) -> Point {
        Point::xy(x, y)
    }
    /// A squiggle the size of a letter.
    fn glyph(x: f64, y: f64) -> Vec<Point> {
        vec![
            pt(x, y + 12.0),
            pt(x + 5.0, y),
            pt(x + 10.0, y + 12.0),
            pt(x + 14.0, y + 2.0),
        ]
    }
    fn word(x: f64, y: f64, letters: usize) -> Vec<Vec<Point>> {
        (0..letters).map(|k| glyph(x + k as f64 * 18.0, y)).collect()
    }
    fn line_h(x0: f64, x1: f64, y: f64) -> Vec<Point> {
        vec![pt(x0, y), pt((x0 + x1) / 2.0, y + 1.0), pt(x1, y)]
    }
    fn line_v(x: f64, y0: f64, y1: f64) -> Vec<Point> {
        vec![pt(x, y0), pt(x + 1.0, (y0 + y1) / 2.0), pt(x, y1)]
    }
    fn page(parts: Vec<Vec<Vec<Point>>>) -> Vec<Vec<Point>> {
        parts.into_iter().flatten().collect()
    }

    #[test]
    fn two_columns_read_left_then_right() {
        // Three lines in the left column, three in the right, a wide gutter between.
        let mut left = Vec::new();
        let mut right = Vec::new();
        for l in 0..3 {
            left.extend(word(50.0, 100.0 + l as f64 * 22.0, 6));
            right.extend(word(400.0, 100.0 + l as f64 * 22.0, 6));
        }
        // Input order mixes the columns, as writing does.
        let s = page(vec![right, left]);
        let l = analyse(&s);
        assert_eq!(l.regions.len(), 2, "{l:?}");
        assert!(l.regions[0].bbox.x0 < l.regions[1].bbox.x0, "left column first");
        assert!(l.regions.iter().all(|r| r.kind == RegionKind::Text));
    }

    #[test]
    fn a_vertical_rule_keeps_close_text_apart() {
        let s = page(vec![
            word(50.0, 100.0, 5),
            vec![line_v(160.0, 60.0, 300.0)],
            word(170.0, 100.0, 5),
        ]);
        let l = analyse(&s);
        assert_eq!(l.separators.len(), 1);
        assert_eq!(l.regions.len(), 2, "{l:?}");
    }

    #[test]
    fn crossing_rules_make_a_table() {
        // Header rule, a vertical rule, and labels/signs around them.
        let mut st = vec![
            line_h(100.0, 400.0, 130.0),
            line_v(160.0, 90.0, 250.0),
            line_h(100.0, 400.0, 190.0),
        ];
        st.extend(word(110.0, 100.0, 1)); // x
        st.extend(word(200.0, 100.0, 3)); // values
        st.extend(word(110.0, 150.0, 2)); // f'(x)
        st.extend(word(200.0, 150.0, 1));
        st.extend(word(110.0, 210.0, 1)); // f
        st.extend(word(50.0, 20.0, 8)); // a title line above, not in the table
        let l = analyse(&st);
        let tables: Vec<&Region> = l.regions.iter().filter(|r| r.kind == RegionKind::Table).collect();
        assert_eq!(tables.len(), 1, "{l:?}");
        assert!(tables[0].strokes.len() >= 8);
        assert!(
            !tables[0].strokes.contains(&(st.len() - 1)),
            "the title is not in the table"
        );
        assert_eq!(l.regions[0].kind, RegionKind::Text, "title read first");
        assert!(l.separators.is_empty());
    }

    #[test]
    fn a_frame_around_a_result_makes_a_boxed_region() {
        let mut st = page(vec![word(60.0, 100.0, 3), word(60.0, 400.0, 6)]);
        // A rectangle drawn in one stroke around the first word.
        st.push(vec![
            pt(40.0, 85.0),
            pt(140.0, 85.0),
            pt(140.0, 125.0),
            pt(40.0, 125.0),
            pt(40.0, 86.0),
        ]);
        let l = analyse(&st);
        assert_eq!(l.frames.len(), 1, "{l:?}");
        assert_eq!(l.regions.iter().filter(|r| r.boxed).count(), 1);
        assert_eq!(l.regions.len(), 2);
    }

    #[test]
    fn long_curves_are_a_figure() {
        // An axis cross and a long curve, far from any text.
        let curve: Vec<Point> = (0..40)
            .map(|k| pt(300.0 + k as f64 * 6.0, 300.0 - (k as f64 * 0.2).sin() * 80.0))
            .collect();
        let axes = vec![line_h(280.0, 560.0, 330.0)
            .iter()
            .map(|p| pt(p.x, p.y + 2.0 * (p.x / 50.0).sin()))
            .collect::<Vec<_>>()];
        let mut st = word(50.0, 100.0, 6);
        st.push(curve);
        st.extend(axes);
        let l = analyse(&st);
        assert!(l.regions.iter().any(|r| r.kind == RegionKind::Figure), "{l:?}");
        assert!(l.regions.iter().any(|r| r.kind == RegionKind::Text));
    }

    #[test]
    fn an_underline_is_writing_not_a_separator() {
        let mut st = word(50.0, 100.0, 7);
        st.push(line_h(48.0, 170.0, 118.0));
        let l = analyse(&st);
        // 7 letters are ~126 wide = ~10 text heights... the underline is shorter than a rule.
        assert_eq!(l.regions.len(), 1, "{l:?}");
        assert!(l.separators.is_empty());
    }

    #[test]
    fn a_fraction_bar_stays_in_its_text() {
        // Numerator, a long bar, denominator: one block, no separator.
        let mut st = word(100.0, 100.0, 7);
        st.push(line_h(95.0, 240.0, 120.0));
        st.extend(word(100.0, 124.0, 7));
        let l = analyse(&st);
        assert!(l.separators.is_empty(), "{l:?}");
        assert_eq!(l.regions.len(), 1, "{l:?}");
    }

    #[test]
    fn two_axes_are_a_drawing_not_a_table() {
        let mut st = word(100.0, 400.0, 10); // writing elsewhere sets the text height
        st.extend([line_h(100.0, 300.0, 200.0), line_v(180.0, 80.0, 300.0)]);
        // A tick on each axis, and a curve through them.
        st.push(vec![pt(150.0, 196.0), pt(150.0, 204.0)]);
        st.push(
            (0..30)
                .map(|k| pt(110.0 + k as f64 * 6.0, 290.0 - (k as f64 * 0.12).sin() * 150.0))
                .collect(),
        );
        let l = analyse(&st);
        assert!(l.regions.iter().all(|r| r.kind != RegionKind::Table), "{l:?}");
        assert_eq!(
            l.regions.iter().filter(|r| r.kind == RegionKind::Figure).count(),
            1,
            "{l:?}"
        );
    }

    #[test]
    fn reading_order_full_width_title_then_columns() {
        let b = |x0, y0, x1, y1| BBox { x0, y0, x1, y1 };
        let boxes = vec![
            b(300.0, 100.0, 500.0, 300.0),
            b(0.0, 0.0, 500.0, 40.0),
            b(0.0, 100.0, 200.0, 300.0),
        ];
        assert_eq!(reading_order(&boxes), vec![1, 2, 0]);
    }
}
