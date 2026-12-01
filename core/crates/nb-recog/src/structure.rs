//! From recognised glyphs to a linear expression string (`sin(30)+x^(2)`, `(1)/(2)`).
//!
//! `assign_sup` and `word_fix` are ports of `assignSup` and `wordfix` in Mikajy's
//! `web/recognizer.js` (relicensed GPL-3.0-or-later by its owner). Fraction stacking and the
//! linear writer are new: Mikajy's versions are tied to its page layout code. The output syntax
//! is what `nb_math::parse` accepts. y axis points down.

use crate::segment::BBox;

/// One reading of a glyph.
#[derive(Clone, Debug, PartialEq)]
pub struct Cand {
    pub c: char,
    pub p: f64,
}

/// A recognised symbol with its candidates (best first) and layout facts.
#[derive(Clone, Debug)]
pub struct Glyph {
    pub cands: Vec<Cand>,
    /// Index into `cands` of the current reading.
    pub chosen: usize,
    pub bbox: BBox,
    /// Fixed by the user: never re-read.
    pub locked: bool,
    /// Written raised and small (exponent).
    pub sup: bool,
    /// Part of a function word (sin, ln ...).
    pub word: bool,
    /// For `√`: number of following glyphs under its cover bar.
    pub cover: usize,
}

impl Glyph {
    pub fn new(cands: Vec<Cand>, bbox: BBox) -> Glyph {
        Glyph {
            cands,
            chosen: 0,
            bbox,
            locked: false,
            sup: false,
            word: false,
            cover: 0,
        }
    }
    pub fn ch(&self) -> char {
        self.cands[self.chosen].c
    }
}

fn is_letter(c: char) -> bool {
    c.is_ascii_lowercase()
}

/// Height of a glyph relative to its font size (x-height letters are short).
fn height_ratio(c: char) -> Option<f64> {
    Some(match c {
        '(' | ')' => 0.88,
        'a' | 'c' | 'e' | 'x' => 0.38,
        'n' | 'r' | 'u' => 0.34,
        'o' => 0.37,
        's' => 0.43,
        'g' | 'p' | 'q' => 0.6,
        'l' => 0.67,
        'i' => 0.53,
        't' => 0.56,
        'π' => 0.4,
        '!' => 0.6,
        _ => return None,
    })
}

const DIGIT_H: f64 = 0.55;

fn nominal_height(g: &Glyph) -> f64 {
    match height_ratio(g.ch()) {
        Some(r) if r < 0.5 => g.bbox.h().max(g.bbox.h() / r * DIGIT_H),
        _ => g.bbox.h(),
    }
}

fn baseline(g: &Glyph) -> f64 {
    if matches!(g.ch(), 'g' | 'p' | 'q' | 'y' | 'j') {
        g.bbox.y1 - 0.3 * g.bbox.h()
    } else {
        g.bbox.y1
    }
}

/// Marks `sup` on glyphs written as raised, smaller text (powers, `e^x`, `sin²`, `10⁻³`).
pub fn assign_sup(a: &mut [Glyph]) {
    let mut base: Option<usize> = None;
    let mut in_sup = false;
    for k in 0..a.len() {
        let c = a[k].ch();
        a[k].sup = false;
        if c == '.' {
            continue;
        }
        let b = a[k].bbox;
        let is_op = "+-*/=()".contains(c);
        let mut sup = false;
        if let Some(bi) = base {
            let bg = &a[bi];
            let nh = nominal_height(bg).max(20.0);
            let foot = (baseline(bg) - b.y1) / nh;
            let centre = (bg.bbox.cy() - b.cy()) / nh;
            if in_sup {
                sup = (foot > 0.25 || centre > 0.3) && c != '=' && b.h() < 0.9 * nh;
            } else if c == '-' {
                sup = b.y1 < bg.bbox.y0 + 0.25 * nh && b.w() < 0.6 * nh;
            } else if c == '*' {
                sup = foot > 0.3 && centre > 0.35 && b.h() < 0.7 * nh;
            } else if !is_op || c == '(' {
                sup = (foot > 0.3 || (centre > 0.3 && foot > 0.12)) && b.h() < 0.85 * nh;
            }
        }
        if sup {
            a[k].sup = true;
            in_sup = true;
        } else {
            in_sup = false;
            base = if (is_op && c != ')') || c == '√' {
                None
            } else {
                Some(k)
            };
        }
    }
}

const WORDS: [&str; 17] = [
    "sinh", "cosh", "tanh", "asin", "acos", "atan", "sqrt", "sin", "cos", "tan", "cot", "sec", "csc", "exp", "log",
    "ln", "abs",
];
const KNOWN: &str = "acegilnostbh";
const FUZZY_P: f64 = 0.25;

fn lookalikes(l: char) -> &'static [char] {
    match l {
        's' => &['5', '$'],
        'i' => &['1', 'l', '!', '7'],
        'l' => &['1', 'i', '!', '/'],
        'n' => &['h', 'm'],
        'o' => &['0', 'a', 'c'],
        'a' => &['o', '9', 'g'],
        'c' => &['e', '(', 'o'],
        't' => &['+', 'f'],
        'e' => &['c', 'o', 'a'],
        'g' => &['9'],
        'h' => &['n', 'b', '4'],
        'b' => &['6', 'h'],
        'x' => &['*'],
        'p' => &['g', '9', 'o'],
        'q' => &['g', '9'],
        'r' => &['n', 'i', '1', 's'],
        'u' => &['n', 'o', 'a'],
        _ => &[],
    }
}

/// Probability that `g` is the letter `l`, and whether this is a look-alike reading.
fn letter_score(g: &Glyph, l: char) -> Option<(f64, bool)> {
    if let Some(o) = g.cands.iter().find(|o| o.c == l && o.p > 0.002) {
        return Some((o.p, false));
    }
    let mut best = 0.0f64;
    for &alt in lookalikes(l) {
        if let Some(o) = g.cands.iter().find(|q| q.c == alt && q.p > 0.03) {
            best = best.max(o.p);
        }
    }
    (best > 0.0).then(|| (best * FUZZY_P, KNOWN.contains(l)))
}

/// Re-reads runs of glyphs as function names (`sin`, `ln`, `exp` ...) when the candidates allow it.
pub fn word_fix(a: &mut [Glyph]) {
    let n = a.len();
    let mut used = vec![false; n];
    let mut i = 0;
    while i < n {
        let mut best: Option<(&str, f64)> = None;
        for w in WORDS {
            let wc: Vec<char> = w.chars().collect();
            if i + wc.len() > n {
                continue;
            }
            let (mut score, mut fuzzy, mut ok) = (1.0f64, 0usize, true);
            let budget = usize::from(wc.len() >= 3);
            for (j, &l) in wc.iter().enumerate() {
                let g = &a[i + j];
                if g.locked || used[i + j] {
                    ok = false;
                    break;
                }
                let s = letter_score(g, l);
                let top = &g.cands[0];
                let Some((p, fz)) = s else {
                    ok = false;
                    break;
                };
                if top.p > 0.9 && top.c != l && !is_letter(top.c) && !(l == 'x' && top.c == '*') {
                    ok = false;
                    break;
                }
                score *= p;
                if fz {
                    fuzzy += 1;
                    if fuzzy > budget {
                        ok = false;
                        break;
                    }
                }
            }
            if ok && best.is_none_or(|(bw, bs)| w.len() > bw.len() || (w.len() == bw.len() && score > bs)) {
                best = Some((w, score));
            }
        }
        if let Some((w, score)) = best.filter(|(_, s)| *s > 1e-6) {
            for (j, l) in w.chars().enumerate() {
                let g = &mut a[i + j];
                let k = match g.cands.iter().position(|o| o.c == l) {
                    Some(k) => k,
                    None => {
                        let p = letter_score(g, l).map_or(0.002, |s| s.0).max(0.002);
                        g.cands.push(Cand { c: l, p });
                        g.cands.len() - 1
                    }
                };
                g.chosen = k;
                g.word = true;
                used[i + j] = true;
            }
            let _ = score;
            i += w.len();
        } else {
            i += 1;
        }
    }
    // A lone letter: the only one that means something is the constant e.
    for k in 0..n {
        let g = &mut a[k];
        if used[k] || g.locked {
            continue;
        }
        let c = g.ch();
        if !is_letter(c) {
            continue;
        }
        let cur_p = g.cands[g.chosen].p;
        if let Some(ei) = g.cands.iter().position(|o| o.c == 'e') {
            let ep = g.cands[ei].p;
            if c != 'e' && ep >= 0.12 && ep >= 0.25 * cur_p {
                g.chosen = ei;
                continue;
            }
        }
        if c == 'e' && cur_p > 0.5 {
            continue;
        }
        if let Some(j) = g.cands.iter().position(|o| !is_letter(o.c) && o.p > 0.01) {
            g.chosen = j;
        }
    }
    // The base of an exponent is a number, a bracket or a constant: a lone o/c/a there is a cursive e.
    for k in 0..n.saturating_sub(1) {
        if a[k].locked || a[k].word || !a[k + 1].sup || a[k].sup {
            continue;
        }
        if "coa".contains(a[k].ch()) {
            if let Some(ei) = a[k].cands.iter().position(|o| o.c == 'e' && o.p > 0.02) {
                a[k].chosen = ei;
            }
        }
    }
}

/// Sets `cover` on each `√`: how many following glyphs lie under its bar `(x0, x1)`.
pub fn assign_cover(a: &mut [Glyph], bars: &[(usize, f64, f64)]) {
    for &(k, x0, x1) in bars {
        if k >= a.len() || a[k].ch() != '√' {
            continue;
        }
        let mut n = 0;
        for g in &a[k + 1..] {
            let cx = g.bbox.cx();
            if cx >= x0 - 10.0 && cx <= x1 + 14.0 {
                n += 1;
            } else {
                break;
            }
        }
        a[k].cover = n;
    }
}

// ---- Linear writer ------------------------------------------------------------------------

fn atom(g: &Glyph) -> String {
    match g.ch() {
        'π' => "pi".into(),
        '×' => "*".into(),
        '÷' => "/".into(),
        '§' => "-".into(),
        c => c.to_string(),
    }
}

/// Writes the glyphs of one line (any order) as a linear expression, stacking fractions.
pub fn to_linear(glyphs: &[Glyph]) -> String {
    let idx: Vec<usize> = (0..glyphs.len()).collect();
    render(glyphs, &idx, 0)
}

fn is_bar(g: &Glyph, ref_h: f64) -> bool {
    g.ch() == '-' && g.bbox.w() >= 1.5 * ref_h && g.bbox.h() < 0.2 * g.bbox.w()
}

fn render(all: &[Glyph], set: &[usize], depth: usize) -> String {
    if set.is_empty() || depth > 6 {
        return String::new();
    }
    let ref_h = {
        let mut hs: Vec<f64> = set
            .iter()
            .filter(|&&i| all[i].ch() != '-')
            .map(|&i| all[i].bbox.h())
            .collect();
        hs.sort_by(f64::total_cmp);
        hs.get(hs.len() / 2).copied().unwrap_or(30.0).max(30.0)
    };
    // The widest bar that has glyphs above and below it is the main fraction line.
    let mut frac: Option<(usize, Vec<usize>, Vec<usize>)> = None;
    for &bi in set {
        let bar = &all[bi];
        if !is_bar(bar, ref_h) {
            continue;
        }
        let inside = |g: &Glyph| g.bbox.cx() >= bar.bbox.x0 - 12.0 && g.bbox.cx() <= bar.bbox.x1 + 12.0;
        let up: Vec<usize> = set
            .iter()
            .copied()
            .filter(|&i| i != bi && inside(&all[i]) && all[i].bbox.cy() < bar.bbox.cy())
            .collect();
        let dn: Vec<usize> = set
            .iter()
            .copied()
            .filter(|&i| i != bi && inside(&all[i]) && all[i].bbox.cy() > bar.bbox.cy())
            .collect();
        if !up.is_empty() && !dn.is_empty() && frac.as_ref().is_none_or(|(b, _, _)| bar.bbox.w() > all[*b].bbox.w()) {
            frac = Some((bi, up, dn));
        }
    }
    let mut units: Vec<(f64, String)> = Vec::new();
    let mut taken: Vec<usize> = Vec::new();
    if let Some((bi, up, dn)) = &frac {
        taken.push(*bi);
        taken.extend(up);
        taken.extend(dn);
        let text = format!("({})/({})", render(all, up, depth + 1), render(all, dn, depth + 1));
        units.push((all[*bi].bbox.cx(), text));
    }
    let mut rest: Vec<usize> = set.iter().copied().filter(|i| !taken.contains(i)).collect();
    rest.sort_by(|&a, &b| all[a].bbox.cx().total_cmp(&all[b].bbox.cx()));
    let line = linear_run(all, &rest);
    // The fraction is placed among the other glyphs by its centre; glyphs are already a run, so
    // split the run at the fraction's x.
    match units.pop() {
        None => line,
        Some((fx, text)) => {
            let (l, r): (Vec<usize>, Vec<usize>) = rest.iter().partition(|&&i| all[i].bbox.cx() < fx);
            format!("{}{}{}", linear_run(all, &l), text, linear_run(all, &r))
        }
    }
}

/// Glyphs left to right, no fractions: powers, roots, function words.
fn linear_run(all: &[Glyph], order: &[usize]) -> String {
    let mut out = String::new();
    let mut k = 0;
    while k < order.len() {
        let g = &all[order[k]];
        let c = g.ch();
        if g.sup {
            // Collect the whole raised run.
            let mut j = k;
            let mut e = String::new();
            while j < order.len() && all[order[j]].sup {
                e.push_str(&atom(&all[order[j]]));
                j += 1;
            }
            out.push_str(&format!("^({e})"));
            k = j;
        } else if g.word {
            let mut name = String::new();
            let mut j = k;
            while j < order.len() && all[order[j]].word && !all[order[j]].sup {
                name.push(all[order[j]].ch());
                j += 1;
            }
            // The argument: what follows up to an operator, unless already in brackets.
            let mut arg = String::new();
            let opened = j < order.len() && all[order[j]].ch() == '(';
            if !opened {
                while j < order.len() && !all[order[j]].word {
                    let q = &all[order[j]];
                    if q.sup {
                        break;
                    }
                    let qc = q.ch();
                    if "+*/=)".contains(qc) || (qc == '-' && !arg.is_empty()) {
                        break;
                    }
                    arg.push_str(&atom(q));
                    j += 1;
                }
                out.push_str(&format!("{name}({arg})"));
            } else {
                out.push_str(&name);
            }
            k = j;
        } else if c == '√' {
            let n = g.cover.min(order.len() - k - 1);
            let inner: Vec<usize> = order[k + 1..k + 1 + n].to_vec();
            out.push_str(&format!("sqrt({})", linear_run(all, &inner)));
            k += 1 + n;
        } else if c == '*' && !is_times(all, order, k) {
            out.push('x');
            k += 1;
        } else {
            out.push_str(&atom(g));
            k += 1;
        }
    }
    out
}

/// A ×-shaped glyph is a multiplication between two operands, otherwise the variable `x`
/// (the model has no `x` class; this is Mikajy's "variable position" rule).
fn is_times(all: &[Glyph], order: &[usize], k: usize) -> bool {
    let operand_end = k > 0 && {
        let p = &all[order[k - 1]];
        let c = p.ch();
        c.is_ascii_digit()
            || matches!(c, ')' | '.' | 'π' | '!')
            || (is_letter(c) && !p.word)
            || (p.sup && !matches!(c, '+' | '-' | '*' | '/' | '='))
    };
    let operand_start = k + 1 < order.len() && {
        let n = &all[order[k + 1]];
        let c = n.ch();
        !n.sup && (c.is_ascii_digit() || matches!(c, '(' | '.' | 'π' | '√') || is_letter(c))
    };
    operand_end && operand_start
}

#[cfg(test)]
mod tests {
    use super::*;

    fn g(c: char, x: f64, y: f64, w: f64, h: f64) -> Glyph {
        Glyph::new(
            vec![Cand { c, p: 0.95 }],
            BBox {
                x0: x,
                y0: y,
                x1: x + w,
                y1: y + h,
            },
        )
    }

    #[test]
    fn exponent_is_marked_and_written() {
        // x² : base 60 high, exponent small and raised.
        let mut a = vec![g('x', 0.0, 40.0, 30.0, 30.0), g('2', 40.0, 10.0, 16.0, 24.0)];
        // a base digit-like reading so heights are comparable
        a[0].cands = vec![Cand { c: '3', p: 0.9 }];
        a[0].bbox = BBox {
            x0: 0.0,
            y0: 40.0,
            x1: 30.0,
            y1: 100.0,
        };
        assign_sup(&mut a);
        assert!(!a[0].sup && a[1].sup);
        assert_eq!(to_linear(&a), "3^(2)");
    }

    #[test]
    fn plain_line_is_not_raised() {
        let mut a = vec![
            g('1', 0.0, 40.0, 20.0, 60.0),
            g('+', 40.0, 55.0, 30.0, 30.0),
            g('2', 90.0, 40.0, 30.0, 60.0),
        ];
        assign_sup(&mut a);
        assert!(a.iter().all(|g| !g.sup));
        assert_eq!(to_linear(&a), "1+2");
    }

    #[test]
    fn times_glyph_is_x_or_multiplication_by_position() {
        let mk = |cs: &str| -> Vec<Glyph> {
            cs.chars()
                .enumerate()
                .map(|(k, c)| g(c, 40.0 * k as f64, 40.0, 30.0, 40.0))
                .collect()
        };
        assert_eq!(to_linear(&mk("3*4")), "3*4");
        assert_eq!(to_linear(&mk("2*+1")), "2x+1");
        assert_eq!(to_linear(&mk("*+1")), "x+1");
        assert_eq!(to_linear(&mk("5*")), "5x");
    }

    #[test]
    fn fraction_stacks() {
        // 1 over 2
        let a = vec![
            g('1', 40.0, 0.0, 20.0, 50.0),
            g('-', 10.0, 62.0, 90.0, 6.0),
            g('2', 40.0, 80.0, 20.0, 50.0),
        ];
        assert_eq!(to_linear(&a), "(1)/(2)");
        // a short minus between two numbers is a minus
        let m = vec![
            g('5', 0.0, 40.0, 30.0, 60.0),
            g('-', 50.0, 68.0, 30.0, 5.0),
            g('3', 100.0, 40.0, 30.0, 60.0),
        ];
        assert_eq!(to_linear(&m), "5-3");
    }

    #[test]
    fn fraction_inside_a_sum() {
        let a = vec![
            g('1', 0.0, 40.0, 20.0, 60.0),
            g('+', 40.0, 60.0, 30.0, 30.0),
            g('3', 120.0, 0.0, 20.0, 50.0),
            g('-', 90.0, 62.0, 90.0, 6.0),
            g('4', 120.0, 80.0, 20.0, 50.0),
        ];
        assert_eq!(to_linear(&a), "1+(3)/(4)");
    }

    #[test]
    fn root_with_cover() {
        let mut a = vec![g('√', 0.0, 20.0, 30.0, 80.0), g('9', 40.0, 40.0, 30.0, 60.0)];
        assign_cover(&mut a, &[(0, 30.0, 90.0)]);
        assert_eq!(a[0].cover, 1);
        assert_eq!(to_linear(&a), "sqrt(9)");
    }

    #[test]
    fn word_fix_reads_sin() {
        // s, i, n read as 5, 1, h with the letters as lower-ranked candidates.
        let mut a: Vec<Glyph> = ["5", "1", "h"]
            .iter()
            .zip(["s", "i", "n"])
            .enumerate()
            .map(|(k, (top, l))| {
                Glyph::new(
                    vec![
                        Cand {
                            c: top.chars().next().unwrap(),
                            p: 0.5,
                        },
                        Cand {
                            c: l.chars().next().unwrap(),
                            p: 0.3,
                        },
                    ],
                    BBox {
                        x0: 40.0 * k as f64,
                        y0: 40.0,
                        x1: 40.0 * k as f64 + 30.0,
                        y1: 80.0,
                    },
                )
            })
            .collect();
        let mut num = g('3', 140.0, 40.0, 30.0, 40.0);
        num.cands = vec![Cand { c: '3', p: 0.99 }];
        a.push(num);
        word_fix(&mut a);
        assert!(a[..3].iter().all(|g| g.word));
        assert_eq!(to_linear(&a), "sin(3)");
    }

    #[test]
    fn confident_digits_are_not_words() {
        let mut a = vec![
            g('5', 0.0, 40.0, 30.0, 40.0),
            g('1', 40.0, 40.0, 30.0, 40.0),
            g('7', 80.0, 40.0, 30.0, 40.0),
        ];
        word_fix(&mut a);
        assert!(a.iter().all(|g| !g.word));
        assert_eq!(to_linear(&a), "517");
    }
}
