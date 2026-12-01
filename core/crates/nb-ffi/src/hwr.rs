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
