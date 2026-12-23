//! Handwriting recognition for the app: load a glyph model once, then read lines of maths.
//! The model file is a separate asset (see `docs/spikes/p0-06-glyph-model.md`).

use crate::CoreError;
use nb_ink::Point;
use nb_recog::glyph::GlyphModel;
use nb_recog::hwr::{ClassicMath, MathHwr};
use std::sync::Mutex;

static MATH: Mutex<Option<ClassicMath>> = Mutex::new(None);

/// A pen sample in page units.
#[derive(uniffi::Record, Clone, Copy, Debug, PartialEq)]
pub struct HwrPoint {
    pub x: f64,
    pub y: f64,
}

/// One reading of a line of handwriting.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct MathReading {
    /// Expression text for the maths engine, e.g. `sin(30)+x^(2)`.
    pub linear: String,
    /// Rough confidence, 0..1.
    pub score: f64,
    /// Whether the maths engine can parse `linear`.
    pub valid: bool,
    /// LaTeX for a maths block (from the parsed expression, or a direct conversion if it does not parse).
    pub latex: String,
}

/// Loads the glyph model (JSON text). Returns the number of classes.
#[uniffi::export]
pub fn load_math_model(json: String) -> Result<u32, CoreError> {
    let model = GlyphModel::from_json(&json).map_err(|e| CoreError::Format { detail: e.to_string() })?;
    let n = model.classes().len() as u32;
    *MATH.lock().unwrap_or_else(|e| e.into_inner()) = Some(ClassicMath::new(model));
    Ok(n)
}

/// Whether a model is loaded.
#[uniffi::export]
pub fn math_model_loaded() -> bool {
    MATH.lock().unwrap_or_else(|e| e.into_inner()).is_some()
}

/// Reads the strokes of one line of maths. Empty when no model is loaded.
#[uniffi::export]
pub fn read_math(strokes: Vec<Vec<HwrPoint>>, n_best: u32) -> Vec<MathReading> {
    let guard = MATH.lock().unwrap_or_else(|e| e.into_inner());
    let Some(hwr) = guard.as_ref() else { return Vec::new() };
    let strokes: Vec<Vec<Point>> = strokes
        .iter()
        .map(|s| {
            s.iter()
                .map(|p| Point {
                    x: p.x,
                    y: p.y,
                    p: 0.5,
                    t: 0.0,
                })
                .collect()
        })
        .collect();
    hwr.read(&strokes, n_best as usize)
        .into_iter()
        .map(|r| {
            let parsed = nb_math::parse(&r.linear).ok();
            let latex = parsed
                .as_ref()
                .map_or_else(|| linear_to_latex(&r.linear), |e| e.to_latex("x"));
            MathReading {
                valid: parsed.is_some(),
                linear: r.linear,
                score: r.score,
                latex,
            }
        })
        .collect()
}

/// LaTeX for the linear syntax `nb_recog` writes (`(a)/(b)`, `x^(2)`, `sqrt(...)`, `sin(...)`, `pi`).
pub(crate) fn linear_to_latex(s: &str) -> String {
    let c: Vec<char> = s.chars().collect();
    latex_run(&c)
}

/// Index of the `)` matching the `(` at `open`.
fn matching(c: &[char], open: usize) -> Option<usize> {
    let mut d = 0i32;
    for (i, ch) in c.iter().enumerate().skip(open) {
        d += i32::from(*ch == '(') - i32::from(*ch == ')');
        if d == 0 {
            return Some(i);
        }
    }
    None
}

fn latex_run(c: &[char]) -> String {
    const FUNCS: [&str; 15] = [
        "sinh", "cosh", "tanh", "asin", "acos", "atan", "sin", "cos", "tan", "cot", "sec", "csc", "exp", "log", "ln",
    ];
    let mut out = String::new();
    let mut i = 0;
    while i < c.len() {
        let rest: String = c[i..].iter().take(5).collect();
        if c[i] == '^' && c.get(i + 1) == Some(&'(') {
            if let Some(j) = matching(c, i + 1) {
                out.push_str(&format!("^{{{}}}", latex_run(&c[i + 2..j])));
                i = j + 1;
                continue;
            }
        } else if rest.starts_with("sqrt(") {
            if let Some(j) = matching(c, i + 4) {
                out.push_str(&format!("\\sqrt{{{}}}", latex_run(&c[i + 5..j])));
                i = j + 1;
                continue;
            }
        } else if c[i] == '(' {
            if let Some(j) = matching(c, i) {
                if c.get(j + 1) == Some(&'/') && c.get(j + 2) == Some(&'(') {
                    if let Some(k) = matching(c, j + 2) {
                        out.push_str(&format!(
                            "\\frac{{{}}}{{{}}}",
                            latex_run(&c[i + 1..j]),
                            latex_run(&c[j + 3..k])
                        ));
                        i = k + 1;
                        continue;
                    }
                }
            }
        } else if c[i].is_ascii_alphabetic() {
            let mut j = i;
            while j < c.len() && c[j].is_ascii_alphabetic() {
                j += 1;
            }
            let word: String = c[i..j].iter().collect();
            if word == "pi" {
                out.push_str("\\pi ");
            } else if FUNCS.contains(&word.as_str()) {
                let name = word
                    .replace("asin", "arcsin")
                    .replace("acos", "arccos")
                    .replace("atan", "arctan");
                out.push_str(&format!("\\{name} "));
            } else {
                out.push_str(&word);
            }
            i = j;
            continue;
        } else if c[i] == '*' {
            out.push_str("\\cdot ");
            i += 1;
            continue;
        }
        out.push(c[i]);
        i += 1;
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn latex_conversion() {
        assert_eq!(linear_to_latex("(1)/(2)"), "\\frac{1}{2}");
        assert_eq!(linear_to_latex("x^(2)+1"), "x^{2}+1");
        assert_eq!(linear_to_latex("sqrt(9)"), "\\sqrt{9}");
        assert_eq!(linear_to_latex("sin(3)*pi"), "\\sin (3)\\cdot \\pi ");
        assert_eq!(linear_to_latex("((a)/(b))^(2)"), "(\\frac{a}{b})^{2}");
    }

    #[test]
    fn no_model_reads_nothing_and_bad_json_is_an_error() {
        assert!(
            read_math(vec![vec![HwrPoint { x: 0.0, y: 0.0 }, HwrPoint { x: 1.0, y: 50.0 }]], 3).is_empty()
                || math_model_loaded()
        );
        assert!(matches!(load_math_model("{}".into()), Err(CoreError::Format { .. })));
    }
}

// ---------- text: lines, structure, typesetting ----------

/// A line of handwriting found in the selected ink.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct InkTextLine {
    /// Indices into the stroke list given to `split_text_lines`, in writing order.
    pub strokes: Vec<u32>,
    pub x: f64,
    pub y: f64,
    pub w: f64,
    pub h: f64,
    /// A rule under the line (its stroke is in `strokes`).
    pub underlined: bool,
}

/// A recognised line, as handed back by the text recogniser.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct RecognisedLine {
    pub text: String,
    pub x: f64,
    pub y: f64,
    pub w: f64,
    pub h: f64,
    pub underlined: bool,
}

/// The typeset result: one text block's text and formatting.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct TypesetText {
    pub text: String,
    pub spans: Vec<crate::editing::RichSpan>,
}

fn to_points(strokes: &[Vec<HwrPoint>]) -> Vec<Vec<Point>> {
    strokes
        .iter()
        .map(|s| s.iter().map(|p| Point::xy(p.x, p.y)).collect())
        .collect()
}

/// Splits strokes into text lines, top to bottom.
#[uniffi::export]
pub fn split_text_lines(strokes: Vec<Vec<HwrPoint>>) -> Vec<InkTextLine> {
    nb_recog::textdoc::split_lines(&to_points(&strokes))
        .into_iter()
        .map(|l| InkTextLine {
            strokes: l.strokes.into_iter().map(|i| i as u32).collect(),
            x: l.bbox.x0,
            y: l.bbox.y0,
            w: l.bbox.w(),
            h: l.bbox.h(),
            underlined: l.underlined,
        })
        .collect()
}

/// Builds the typeset text of recognised lines: titles, headings (with automatic numbers
/// when `numbering` is `"decimal"` or `"fr"`), bullets and numbered items.
/// Title is heading 1; chapters then follow at heading 2, sections at heading 3.
/// Whether recognised text reads like a formula, so the writer's ink should be kept instead of the text.
#[uniffi::export]
pub fn looks_like_formula(text: String) -> bool {
    nb_recog::formula::looks_like_formula(&text)
}

#[uniffi::export]
pub fn typeset_lines(lines: Vec<RecognisedLine>, numbering: String, line: f64) -> TypesetText {
    use nb_recog::textdoc::{structure, Kind, Numbering, RecLine};
    let rec: Vec<RecLine> = lines
        .into_iter()
        .map(|l| RecLine {
            text: l.text,
            bbox: nb_recog::segment::BBox {
                x0: l.x,
                y0: l.y,
                x1: l.x + l.w,
                y1: l.y + l.h,
            },
            underlined: l.underlined,
        })
        .collect();
    let paras = structure(&rec, Numbering::parse(&numbering));
    let has_title = paras.iter().any(|p| p.kind == Kind::Title);
    let mut text = String::new();
    let mut spans = Vec::new();
    let mut at = 0u32; // UTF-16 offset
                       // Line height of body paragraphs, in tenths (0: the font's own): the ruling's distance on ruled paper.
    let tenths = if line > 0.0 { (line * 10.0).round() as u32 } else { 0 };
    for (i, p) in paras.iter().enumerate() {
        if i > 0 {
            text.push('\n');
            at += 1;
        }
        let len = p.text.encode_utf16().count() as u32;
        text.push_str(&p.text);
        let (heading, list) = match p.kind {
            Kind::Title => (1, 0),
            Kind::Heading(d) => ((d + u8::from(has_title)).min(3), 0),
            Kind::Bullet => (0, 1),
            Kind::Numbered => (0, 2),
            Kind::Paragraph | Kind::Block => (0, 0),
        };
        let line_here = if heading == 0 { tenths } else { 0 };
        if heading > 0 || list > 0 || line_here > 0 {
            spans.push(crate::editing::RichSpan {
                start: at,
                end: at + len,
                bold: false,
                italic: false,
                underline: false,
                color: None,
                heading,
                list,
                line: line_here,
            });
        }
        // The label of a block (`Example 1:`) in bold.
        if p.kind == Kind::Block {
            if let Some(n) = nb_recog::textdoc::block_label_len(&p.text) {
                let label = p.text[..n].trim_end().encode_utf16().count() as u32;
                spans.push(crate::editing::RichSpan {
                    start: at,
                    end: at + label,
                    bold: true,
                    italic: false,
                    underline: false,
                    color: None,
                    heading: 0,
                    list: 0,
                    line: line_here,
                });
            }
        }
        at += len;
    }
    TypesetText { text, spans }
}

#[cfg(test)]
mod text_tests {
    use super::*;

    #[test]
    fn typeset_marks_headings_and_lists_in_utf16() {
        let l = |t: &str, y: f64, u: bool| RecognisedLine {
            text: t.into(),
            x: 0.0,
            y,
            w: 300.0,
            h: 20.0,
            underlined: u,
        };
        let t = typeset_lines(
            vec![
                l("# Étude", 0.0, false),
                l("un texte", 40.0, false),
                l("- point", 80.0, false),
            ],
            "decimal".into(),
            0.0,
        );
        assert_eq!(t.text, "1. Étude\nun texte\npoint");
        assert_eq!(t.spans.len(), 2);
        assert_eq!((t.spans[0].start, t.spans[0].end, t.spans[0].heading), (0, 8, 1));
        assert_eq!((t.spans[1].start, t.spans[1].list), (18, 1));
    }

    #[test]
    fn block_label_is_bold() {
        let l = |t: &str, y: f64| RecognisedLine {
            text: t.into(),
            x: 0.0,
            y,
            w: 300.0,
            h: 20.0,
            underlined: false,
        };
        let t = typeset_lines(
            vec![l("Définition : un truc", 0.0), l("Exemple 2: ça", 60.0)],
            "none".into(),
            0.0,
        );
        assert_eq!(t.text, "Définition : un truc\nExemple 2: ça");
        let b: Vec<(u32, u32)> = t.spans.iter().filter(|s| s.bold).map(|s| (s.start, s.end)).collect();
        assert_eq!(b, vec![(0, 12), (21, 31)]);
    }

    #[test]
    fn ruled_paper_gives_body_paragraphs_the_rulings_line_height() {
        let l = |t: &str, y: f64| RecognisedLine {
            text: t.into(),
            x: 0.0,
            y,
            w: 300.0,
            h: 20.0,
            underlined: false,
        };
        let t = typeset_lines(
            vec![l("# Titre", 0.0), l("Exemple 2: ça", 60.0), l("un texte", 120.0)],
            "none".into(),
            30.24,
        );
        // The heading keeps the font's own height; the labelled block (label in bold) and the paragraph take 302.4 → 302 tenths.
        assert_eq!(
            t.spans
                .iter()
                .filter(|s| s.heading > 0)
                .map(|s| s.line)
                .collect::<Vec<_>>(),
            vec![0]
        );
        assert!(t.spans.iter().filter(|s| s.heading == 0).all(|s| s.line == 302));
        assert!(
            t.spans.iter().any(|s| s.bold && s.line == 302),
            "the bold label keeps the line height"
        );
    }
}
