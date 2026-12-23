//! From handwritten notes to a typeset document: split ink into text lines, then turn the
//! recognised lines into paragraphs with structure (title, headings, lists) and automatic
//! numbering. The character recogniser itself is separate (ML Kit on Android, behind
//! [`crate::hwr::TextHwr`]); everything here is plain geometry and text rules, so it is
//! testable without a model.
//!
//! Structure comes from two kinds of cue, used together:
//! - **layout**: a first line that is large, centred or underlined is the title; a short line
//!   that is large or underlined is a heading, its level given by its size;
//! - **written markers**: `#`/`##`/`###`, `Chapitre 3`, `Chapter 3`, `Toko 3` (Malagasy),
//!   `Section`, `1.`, `1.2`, `I.`, `-`/`•` bullets, `1)` numbered items.
//!
//! Numbers a writer put on a heading are replaced by automatic numbering, which follows the
//! heading levels actually used in the notes.

use crate::segment::BBox;
use nb_ink::Point;

/// A text line found in the ink.
#[derive(Clone, Debug, PartialEq)]
pub struct InkLine {
    /// Indices into the stroke list, in the order the strokes were written.
    pub strokes: Vec<usize>,
    /// Box of the text strokes (without the underline).
    pub bbox: BBox,
    /// A long flat stroke under the line covers most of it.
    pub underlined: bool,
}

fn stroke_box(s: &[Point]) -> Option<BBox> {
    BBox::of(s)
}

/// Splits strokes into text lines, top to bottom. Underlines are detected and kept out of the
/// line's box (they belong to `strokes`, so converting the line removes them too).
pub fn split_lines(strokes: &[Vec<Point>]) -> Vec<InkLine> {
    let boxes: Vec<Option<BBox>> = strokes.iter().map(|s| stroke_box(s)).collect();
    let idx: Vec<usize> = (0..strokes.len()).filter(|&i| boxes[i].is_some()).collect();
    if idx.is_empty() {
        return Vec::new();
    }
    // Typical height: median of the stroke heights that are not tiny dots or long rules.
    let mut hs: Vec<f64> = idx
        .iter()
        .map(|&i| boxes[i].unwrap())
        .filter(|b| b.h() > 0.0 && b.w() < 6.0 * b.h().max(1.0))
        .map(|b| b.h())
        .collect();
    hs.sort_by(f64::total_cmp);
    let med = hs.get(hs.len() / 2).copied().unwrap_or(10.0).max(4.0);

    // Candidate rules: long, flat strokes.
    let is_rule = |b: &BBox| b.w() > 3.0 * med && b.h() < 0.2 * b.w() && b.h() < 0.6 * med;
    let mut body: Vec<usize> = Vec::new();
    let mut rules: Vec<usize> = Vec::new();
    for &i in &idx {
        if is_rule(&boxes[i].unwrap()) {
            rules.push(i);
        } else {
            body.push(i);
        }
    }
    if body.is_empty() {
        body = std::mem::take(&mut rules);
    }

    // Cluster body strokes into lines by vertical position, tallest-first reference is not
    // needed: strokes are visited top to bottom by centre and join the line they overlap.
    let mut order = body.clone();
    order.sort_by(|&a, &b| boxes[a].unwrap().cy().total_cmp(&boxes[b].unwrap().cy()));
    struct Acc {
        strokes: Vec<usize>,
        bbox: BBox,
        /// Box of the strokes that are not small marks (dots, accents), for matching.
        core: BBox,
    }
    let mut lines: Vec<Acc> = Vec::new();
    for &i in &order {
        let b = boxes[i].unwrap();
        let small = b.h() < 0.35 * med && b.w() < 0.5 * med;
        let tol = 0.35 * med;
        let target = lines.iter_mut().find(|l| {
            let overlap = b.y1.min(l.core.y1 + tol) - b.y0.max(l.core.y0 - tol);
            if small {
                overlap > 0.0 || (b.cy() - l.core.cy()).abs() < 1.0 * med
            } else {
                overlap > 0.4 * b.h().min(l.core.h()).max(1.0)
                    && (b.cy() - l.core.cy()).abs() < 0.8 * l.core.h().max(med)
            }
        });
        match target {
            Some(l) => {
                l.strokes.push(i);
                l.bbox = l.bbox.union(&b);
                if !small {
                    l.core = l.core.union(&b);
                }
            }
            None => lines.push(Acc {
                strokes: vec![i],
                bbox: b,
                core: b,
            }),
        }
    }
    lines.sort_by(|a, b| a.core.cy().total_cmp(&b.core.cy()));

    // Attach rules: just under a line and covering most of its width = underline. A rule that
    // fits no line stands as a line of its own (a bare dash, a separator).
    let mut underlined = vec![false; lines.len()];
    let mut loose: Vec<usize> = Vec::new();
    for &r in &rules {
        let rb = boxes[r].unwrap();
        let hit = lines.iter().position(|l| {
            let below = rb.cy() - l.core.y1;
            let covers = rb.x1.min(l.bbox.x1) - rb.x0.max(l.bbox.x0);
            below > -0.35 * l.core.h()
                && below < 0.9 * med.max(0.5 * l.core.h())
                && covers > 0.6 * l.bbox.w().min(rb.w())
        });
        match hit {
            Some(k) => {
                underlined[k] = true;
                lines[k].strokes.push(r);
            }
            None => loose.push(r),
        }
    }
    let mut out: Vec<InkLine> = lines
        .into_iter()
        .zip(underlined)
        .map(|(l, u)| InkLine {
            strokes: l.strokes,
            bbox: l.bbox,
            underlined: u,
        })
        .collect();
    for r in loose {
        out.push(InkLine {
            strokes: vec![r],
            bbox: boxes[r].unwrap(),
            underlined: false,
        });
    }
    out.sort_by(|a, b| a.bbox.cy().total_cmp(&b.bbox.cy()));
    for l in &mut out {
        l.strokes.sort_unstable();
    }
    out
}

/// A recognised line.
#[derive(Clone, Debug, PartialEq)]
pub struct RecLine {
    pub text: String,
    pub bbox: BBox,
    pub underlined: bool,
}

/// How headings are numbered.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Numbering {
    /// Headings keep no numbers.
    None,
    /// `1.`, `1.1`, `1.1.1`.
    Decimal,
    /// French school style: `I.`, `A.`, `1.`, `a.`.
    French,
}

impl Numbering {
    pub fn parse(s: &str) -> Numbering {
        match s {
            "decimal" => Numbering::Decimal,
            "fr" | "french" => Numbering::French,
            _ => Numbering::None,
        }
    }
}

/// Kind of a paragraph of the typeset document.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    Title,
    /// Heading of depth 1.. (before the style mapping).
    Heading(u8),
    Paragraph,
    Bullet,
    Numbered,
    /// A paragraph that opens with a label such as `Exemple 2:`, `Lemma 3:`, `Exercice 1:` or
    /// `Affirmation 4:` (see [`block_label_len`]). The text keeps its label.
    Block,
}

/// One paragraph of the result.
#[derive(Clone, Debug, PartialEq)]
pub struct Para {
    pub kind: Kind,
    /// Text without markers; headings carry their automatic number as a prefix.
    pub text: String,
}

#[derive(Clone, Debug, PartialEq)]
enum Marker {
    /// Heading with an explicit depth and the remaining text.
    Heading(u8, String),
    Bullet(String),
    /// `1.`/`1)` item, with the number as written.
    Item(String),
    None,
}

fn is_roman(s: &str) -> bool {
    !s.is_empty() && s.len() <= 5 && s.chars().all(|c| "IVXL".contains(c)) && s.chars().next().is_some_and(|c| c != 'L')
}

/// Words that open a chapter, then a section (French, English, Malagasy).
const CHAPTER: [&str; 4] = ["chapitre", "chapter", "toko", "chap"];
const SECTION: [&str; 4] = ["section", "partie", "part", "fizarana"];

/// Words that open a labelled block in school and university notes (French and English).
const BLOCK_WORDS: [&str; 30] = [
    "exercice",
    "exercise",
    "probleme",
    "problem",
    "definition",
    "theoreme",
    "theorem",
    "lemme",
    "lemma",
    "proposition",
    "propriete",
    "property",
    "corollaire",
    "corollary",
    "exemple",
    "example",
    "remarque",
    "remark",
    "preuve",
    "proof",
    "demonstration",
    "affirmation",
    "claim",
    "methode",
    "method",
    "rappel",
    "notation",
    "attention",
    "conjecture",
    "axiome",
];

/// Lowercase without the French accents that handwriting readers may or may not produce.
fn plain_lower(s: &str) -> String {
    s.chars()
        .flat_map(char::to_lowercase)
        .map(|c| match c {
            'é' | 'è' | 'ê' | 'ë' => 'e',
            'à' | 'â' | 'ä' => 'a',
            'î' | 'ï' => 'i',
            'ô' | 'ö' => 'o',
            'ù' | 'û' | 'ü' => 'u',
            'ç' => 'c',
            c => c,
        })
        .collect()
}

/// Length in bytes of the label that opens `text` when it starts a labelled block
/// (`Exemple 2:`, `Lemma 3:`, `Preuve :`, `Exercice 1`), else `None`. The label is the word, its
/// number if any, and the colon or full stop that follows. A bare word with neither a number
/// nor a colon (`Exemple de suite`) is ordinary text.
pub fn block_label_len(text: &str) -> Option<usize> {
    let t = text.trim_start();
    let lead = text.len() - t.len();
    let word: String = t.chars().take_while(|c| c.is_alphabetic()).collect();
    if !BLOCK_WORDS.contains(&plain_lower(&word).as_str()) {
        return None;
    }
    let mut end = word.len();
    let after = &t[end..];
    let spaces = after.len() - after.trim_start().len();
    let digits: String = after.trim_start().chars().take_while(char::is_ascii_digit).collect();
    let has_number = !digits.is_empty() && digits.len() <= 3;
    if has_number {
        end += spaces + digits.len();
    }
    let after = &t[end..];
    let rest = after.trim_start();
    let gap = after.len() - rest.len();
    if let Some(c) = rest.chars().next().filter(|c| matches!(c, ':' | '.')) {
        // `Exercice 1.` and `Preuve.` are labels, but a number followed by a full stop and
        // a sentence is too; a colon is always the end of the label.
        end += gap + c.len_utf8();
        return Some(lead + end);
    }
    if has_number || rest.is_empty() {
        return Some(lead + end);
    }
    None
}

fn strip_sep(s: &str) -> &str {
    s.trim_start_matches(|c: char| c.is_whitespace() || ":.-–—)".contains(c))
        .trim()
}

fn marker(line: &str, cued: bool) -> Marker {
    let t = line.trim();
    // `#`, `##`, `###`.
    let hashes = t.chars().take_while(|&c| c == '#').count();
    if (1..=3).contains(&hashes) {
        let rest = t[hashes..].trim();
        if !rest.is_empty() {
            return Marker::Heading(hashes as u8, rest.to_string());
        }
    }
    // Bullets.
    for b in ["•", "·", "–", "—", "-", "*", "●", "○"] {
        if let Some(rest) = t.strip_prefix(b) {
            if rest.starts_with(char::is_whitespace) || b != "-" || !rest.is_empty() {
                let rest = rest.trim();
                // A lone sign or a negative number is not a bullet.
                if !rest.is_empty()
                    && !(b == "-"
                        && rest.chars().next().is_some_and(|c| c.is_ascii_digit())
                        && !t[1..].starts_with(' '))
                {
                    return Marker::Bullet(rest.to_string());
                }
            }
        }
    }
    // "Chapitre 3 : Titre", "Section 2".
    let lower = t.to_lowercase();
    let first_word: String = lower.chars().take_while(|c| c.is_alphabetic()).collect();
    let depth = if CHAPTER.contains(&first_word.as_str()) {
        Some(1)
    } else if SECTION.contains(&first_word.as_str()) {
        Some(2)
    } else {
        None
    };
    if let Some(d) = depth {
        let rest = t[first_word.len()..].trim_start();
        let digits: String = rest
            .chars()
            .take_while(|c| c.is_alphanumeric() && (c.is_ascii_digit() || is_roman(&c.to_string())))
            .collect();
        let tail = strip_sep(&rest[digits.len()..]);
        if !digits.is_empty() && !tail.is_empty() {
            return Marker::Heading(d, tail.to_string());
        }
        if digits.is_empty() && !rest.is_empty() {
            return Marker::Heading(d, strip_sep(rest).to_string());
        }
    }
    // "1.2.3 Titre", "1. Titre", "1) item", "I. Titre".
    let token: String = t.chars().take_while(|c| !c.is_whitespace()).collect();
    let rest = t[token.len()..].trim();
    if !rest.is_empty() {
        let core = token.trim_end_matches(['.', ')', ':']);
        let parts: Vec<&str> = core.split('.').collect();
        let numeric = !parts.is_empty()
            && parts
                .iter()
                .all(|p| !p.is_empty() && p.len() <= 3 && p.chars().all(|c| c.is_ascii_digit()));
        if numeric
            && (token.ends_with('.') || token.ends_with(')') || parts.len() > 1 || token == core)
            && core.len() <= 12
        {
            if parts.len() > 1 {
                return Marker::Heading(parts.len().min(3) as u8, rest.to_string());
            }
            // Bare `1` followed by text is just a number at the start of a sentence.
            if token != core {
                if cued && token.ends_with('.') {
                    return Marker::Heading(1, rest.to_string());
                }
                return Marker::Item(rest.to_string());
            }
        }
        if token.ends_with('.') && is_roman(core) && core != "I" || (token == "I." && cued) {
            return Marker::Heading(1, rest.to_string());
        }
        if token.len() == 2
            && token.ends_with('.')
            && token.chars().next().is_some_and(|c| c.is_ascii_uppercase())
            && cued
        {
            return Marker::Heading(2, rest.to_string());
        }
    }
    Marker::None
}

fn median(mut v: Vec<f64>) -> f64 {
    v.sort_by(f64::total_cmp);
    v.get(v.len() / 2).copied().unwrap_or(0.0)
}

fn roman(mut n: u32) -> String {
    const T: [(u32, &str); 13] = [
        (1000, "M"),
        (900, "CM"),
        (500, "D"),
        (400, "CD"),
        (100, "C"),
        (90, "XC"),
        (50, "L"),
        (40, "XL"),
        (10, "X"),
        (9, "IX"),
        (5, "V"),
        (4, "IV"),
        (1, "I"),
    ];
    let mut s = String::new();
    for (v, r) in T {
        while n >= v {
            s.push_str(r);
            n -= v;
        }
    }
    s
}

fn letter(n: u32, upper: bool) -> String {
    let base = if upper { b'A' } else { b'a' };
    let c = (base + ((n - 1) % 26) as u8) as char;
    c.to_string()
}

/// Label of a heading from its counters (`counters[0]` is depth 1).
fn label(counters: &[u32], style: Numbering) -> String {
    match style {
        Numbering::None => String::new(),
        Numbering::Decimal => {
            let s: Vec<String> = counters.iter().map(u32::to_string).collect();
            if counters.len() == 1 {
                format!("{}.", s[0])
            } else {
                s.join(".")
            }
        }
        Numbering::French => {
            let n = *counters.last().unwrap_or(&1);
            match counters.len() {
                1 => format!("{}.", roman(n)),
                2 => format!("{}.", letter(n, true)),
                3 => format!("{}.", n),
                _ => format!("{}.", letter(n, false)),
            }
        }
    }
}

/// Turns recognised lines (top to bottom) into paragraphs.
pub fn structure(lines: &[RecLine], numbering: Numbering) -> Vec<Para> {
    let lines: Vec<&RecLine> = lines.iter().filter(|l| !l.text.trim().is_empty()).collect();
    if lines.is_empty() {
        return Vec::new();
    }
    let med_h = median(lines.iter().map(|l| l.bbox.h()).collect()).max(1.0);
    let extent = lines.iter().skip(1).fold(lines[0].bbox, |a, l| a.union(&l.bbox));
    let left = extent.x0;
    let width = extent.w().max(1.0);
    let many = lines.len() >= 3;

    // Per line: kind from markers and layout.
    struct Raw {
        kind: Kind,
        text: String,
        /// Vertical gap above the line (0 for the first).
        gap: f64,
        /// Width of the line relative to the widest.
        rel_w: f64,
        /// The line is a continuation candidate (plain text).
        plain: bool,
    }
    let mut raws: Vec<Raw> = Vec::new();
    let mut prev: Option<&RecLine> = None;
    for (n, l) in lines.iter().enumerate() {
        let ratio = l.bbox.h() / med_h;
        let large = many && ratio >= 1.35;
        let centred = many
            && l.bbox.w() < 0.7 * width
            && (l.bbox.cx() - extent.cx()).abs() < 0.06 * width
            && l.bbox.x0 - left > 0.1 * width;
        let short = l.text.chars().count() <= 70 && !l.text.trim_end().ends_with(['.', ';', ',', '?', '!']);
        let cued = (l.underlined || large) && short;
        let gap = prev.map_or(0.0, |p| l.bbox.y0 - p.bbox.y1);
        let m = marker(&l.text, cued);
        let (kind, text, plain) = match m {
            Marker::Heading(d, t) => (Kind::Heading(d), t, false),
            Marker::Bullet(t) => (Kind::Bullet, t, false),
            Marker::Item(t) => (Kind::Numbered, t, false),
            Marker::None if block_label_len(&l.text).is_some() => (Kind::Block, l.text.trim().to_string(), false),
            Marker::None => {
                let t = l.text.trim().to_string();
                if n == 0 && short && (large || centred || l.underlined) && lines.len() > 1 {
                    (Kind::Title, t, false)
                } else if cued {
                    // Level by size: much larger than body text is a top-level heading.
                    let d = if ratio >= 1.7 {
                        1
                    } else if ratio >= 1.35 {
                        2
                    } else {
                        3
                    };
                    (Kind::Heading(d), t, false)
                } else {
                    (Kind::Paragraph, t, true)
                }
            }
        };
        raws.push(Raw {
            kind,
            text,
            gap,
            rel_w: l.bbox.w() / width,
            plain,
        });
        prev = Some(l);
    }

    // Merge wrapped lines into paragraphs.
    let mut merged: Vec<Para> = Vec::new();
    let mut open = false; // the last paragraph can still take a continuation
    for r in raws {
        let joins = r.plain && open && r.gap <= 1.2 * med_h;
        if joins {
            let last = merged.last_mut().unwrap();
            if last.text.ends_with('-') && !last.text.ends_with(" -") {
                last.text.pop();
            } else {
                last.text.push(' ');
            }
            last.text.push_str(&r.text);
            // A short line ending a sentence closes the paragraph.
            open = !(r.rel_w < 0.6 && r.text.ends_with(['.', '!', '?']));
        } else {
            open = matches!(r.kind, Kind::Paragraph | Kind::Bullet | Kind::Numbered | Kind::Block)
                && !(r.rel_w < 0.6 && r.text.ends_with(['.', '!', '?']));
            merged.push(Para {
                kind: r.kind,
                text: r.text,
            });
        }
    }

    // Automatic numbering over the heading depths actually used.
    let mut depths: Vec<u8> = merged
        .iter()
        .filter_map(|p| if let Kind::Heading(d) = p.kind { Some(d) } else { None })
        .collect();
    depths.sort_unstable();
    depths.dedup();
    let mut counters: Vec<u32> = Vec::new();
    for p in &mut merged {
        if let Kind::Heading(d) = p.kind {
            let rank = depths.iter().position(|&x| x == d).unwrap_or(0) + 1;
            p.kind = Kind::Heading(rank as u8);
            counters.truncate(rank);
            while counters.len() < rank {
                counters.push(0);
            }
            counters[rank - 1] += 1;
            let lab = label(&counters, numbering);
            if !lab.is_empty() {
                p.text = format!("{lab} {}", p.text);
            }
        }
    }
    merged
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pt(x: f64, y: f64) -> Point {
        Point::xy(x, y)
    }
    /// A box-like scribble standing for a word.
    fn word(x: f64, y: f64, w: f64, h: f64) -> Vec<Point> {
        vec![pt(x, y + h), pt(x + w * 0.3, y), pt(x + w * 0.6, y + h), pt(x + w, y)]
    }
    fn rule(x0: f64, x1: f64, y: f64) -> Vec<Point> {
        vec![pt(x0, y), pt((x0 + x1) / 2.0, y + 1.0), pt(x1, y)]
    }
    fn rl(text: &str, x: f64, y: f64, w: f64, h: f64, u: bool) -> RecLine {
        RecLine {
            text: text.into(),
            bbox: BBox {
                x0: x,
                y0: y,
                x1: x + w,
                y1: y + h,
            },
            underlined: u,
        }
    }

    #[test]
    #[allow(clippy::vec_init_then_push)] // reads as the page is written
    fn lines_split_top_to_bottom_with_underline_and_dots() {
        let mut s = Vec::new();
        // Line 1 (y 100..120): three words and an i-dot above.
        s.push(word(50.0, 100.0, 30.0, 20.0));
        s.push(word(90.0, 100.0, 30.0, 20.0));
        s.push(vec![pt(95.0, 94.0), pt(95.5, 95.0)]);
        s.push(word(130.0, 100.0, 30.0, 20.0));
        // Underline under line 1.
        s.push(rule(48.0, 162.0, 126.0));
        // Line 2 (y 150..170), and line 3 (y 200..220).
        s.push(word(50.0, 150.0, 30.0, 20.0));
        s.push(word(90.0, 151.0, 30.0, 18.0));
        s.push(word(50.0, 200.0, 60.0, 20.0));
        let l = split_lines(&s);
        assert_eq!(l.len(), 3, "{l:?}");
        assert!(l[0].underlined && !l[1].underlined);
        assert_eq!(l[0].strokes, vec![0, 1, 2, 3, 4], "dot and underline belong to line 1");
        assert!((l[0].bbox.y1 - 120.0).abs() < 1.0, "underline kept out of the box");
        assert_eq!(l[1].strokes, vec![5, 6]);
        assert_eq!(l[2].strokes, vec![7]);
    }

    #[test]
    fn handwriting_order_does_not_matter_for_lines() {
        let a = word(50.0, 100.0, 40.0, 20.0);
        let b = word(50.0, 150.0, 40.0, 20.0);
        let l = split_lines(&[b.clone(), a.clone()]);
        assert_eq!(l.len(), 2);
        assert_eq!(l[0].strokes, vec![1]);
    }

    #[test]
    fn title_chapters_and_automatic_numbering() {
        let lines = vec![
            rl("Les suites", 200.0, 0.0, 200.0, 40.0, false),
            rl("Chapitre 5 : Limites", 50.0, 80.0, 300.0, 30.0, true),
            rl(
                "Une suite converge si elle a une limite finie et elle",
                50.0,
                130.0,
                500.0,
                20.0,
                false,
            ),
            rl("est alors unique.", 50.0, 160.0, 150.0, 20.0, false),
            rl("1.2 Definition", 50.0, 220.0, 200.0, 20.0, false),
            rl("- premier", 50.0, 250.0, 100.0, 20.0, false),
            rl("- second", 50.0, 280.0, 100.0, 20.0, false),
            rl("# Exemples", 50.0, 330.0, 150.0, 20.0, false),
            rl("Chapitre 9 : Derivation", 50.0, 380.0, 300.0, 30.0, true),
        ];
        let p = structure(&lines, Numbering::Decimal);
        let kinds: Vec<Kind> = p.iter().map(|x| x.kind).collect();
        assert_eq!(p[0].kind, Kind::Title);
        assert_eq!(p[0].text, "Les suites");
        assert_eq!(p[1].text, "1. Limites", "written number replaced");
        assert_eq!(
            p[2].text,
            "Une suite converge si elle a une limite finie et elle est alors unique."
        );
        assert_eq!(
            p[3],
            Para {
                kind: Kind::Heading(2),
                text: "1.1 Definition".into()
            }
        );
        assert_eq!(&kinds[4..6], &[Kind::Bullet, Kind::Bullet]);
        assert_eq!(
            p[6],
            Para {
                kind: Kind::Heading(1),
                text: "2. Exemples".into()
            },
            "`#` is depth 1 like a chapter"
        );
        assert_eq!(p.last().unwrap().text, "3. Derivation");
    }

    #[test]
    fn french_numbering() {
        let lines = vec![
            rl("Chapitre 1 Fonctions", 50.0, 0.0, 300.0, 30.0, true),
            rl("## Generalites", 50.0, 50.0, 200.0, 20.0, false),
            rl("## Variations", 50.0, 90.0, 200.0, 20.0, false),
            rl("Chapitre 2 Suites", 50.0, 130.0, 300.0, 30.0, true),
        ];
        let p = structure(&lines, Numbering::French);
        let t: Vec<&str> = p.iter().map(|x| x.text.as_str()).collect();
        assert_eq!(t, vec!["I. Fonctions", "A. Generalites", "B. Variations", "II. Suites"]);
    }

    #[test]
    fn no_numbering_strips_markers_only() {
        let lines = vec![
            rl("# Intro", 0.0, 0.0, 80.0, 20.0, false),
            rl("texte", 0.0, 40.0, 80.0, 20.0, false),
        ];
        let p = structure(&lines, Numbering::None);
        assert_eq!(p[0].text, "Intro");
        assert!(matches!(p[0].kind, Kind::Heading(1)));
    }

    #[test]
    fn plain_text_stays_a_paragraph_and_blank_lines_split() {
        let lines = vec![
            rl("Bonjour tout le monde, voici un", 0.0, 0.0, 400.0, 20.0, false),
            rl("cours de maths.", 0.0, 25.0, 150.0, 20.0, false),
            rl("Autre paragraphe", 0.0, 100.0, 300.0, 20.0, false),
        ];
        let p = structure(&lines, Numbering::Decimal);
        assert_eq!(p.len(), 2);
        assert!(p.iter().all(|x| x.kind == Kind::Paragraph));
        assert_eq!(p[0].text, "Bonjour tout le monde, voici un cours de maths.");
    }

    #[test]
    fn block_labels() {
        assert_eq!(
            block_label_len("Example 1: Let 1 denote a set"),
            Some("Example 1:".len())
        );
        assert_eq!(block_label_len("Lemma 3: Let A be a ring"), Some("Lemma 3:".len()));
        assert_eq!(block_label_len("Affirmation 2 : Vraie"), Some("Affirmation 2 :".len()));
        assert_eq!(
            block_label_len("Définition : un groupe est"),
            Some("Définition :".len())
        );
        assert_eq!(block_label_len("Preuve."), Some("Preuve.".len()));
        assert_eq!(block_label_len("Exercice 1"), Some("Exercice 1".len()));
        assert_eq!(block_label_len("Exemple de suite"), None, "an ordinary sentence");
        assert_eq!(block_label_len("Un exemple: oui"), None);
        assert_eq!(block_label_len("Theoremes: oui"), None, "whole word only");
    }

    #[test]
    fn labelled_blocks_keep_their_label_and_take_continuation_lines() {
        let lines = vec![
            rl("Universal property", 50.0, 0.0, 250.0, 40.0, true),
            rl(
                "Example 1: Let 1 denote a set with one element. Then 1 has the",
                50.0,
                60.0,
                600.0,
                20.0,
                false,
            ),
            rl("following property.", 50.0, 85.0, 160.0, 20.0, false),
            rl("Lemma 3: Let A be a ring.", 50.0, 140.0, 300.0, 20.0, false),
            rl("Exercice 1 :", 50.0, 200.0, 120.0, 22.0, true),
        ];
        let p = structure(&lines, Numbering::None);
        assert_eq!(p[0].kind, Kind::Title);
        assert_eq!(p[1].kind, Kind::Block);
        assert_eq!(
            p[1].text,
            "Example 1: Let 1 denote a set with one element. Then 1 has the following property."
        );
        assert_eq!(p[2].kind, Kind::Block);
        assert_eq!(
            p[3],
            Para {
                kind: Kind::Block,
                text: "Exercice 1 :".into()
            }
        );
    }

    #[test]
    fn numbers_inside_sentences_and_negatives_are_not_markers() {
        assert_eq!(marker("2 pommes", false), Marker::None);
        assert_eq!(marker("-3 est un entier", false), Marker::None);
        assert_eq!(marker("3) premier point", false), Marker::Item("premier point".into()));
        assert_eq!(marker("2.1 Limites", false), Marker::Heading(2, "Limites".into()));
        assert_eq!(
            marker("Toko 2: Fampitahana", false),
            Marker::Heading(1, "Fampitahana".into())
        );
        assert_eq!(marker("• un point", false), Marker::Bullet("un point".into()));
    }
}
