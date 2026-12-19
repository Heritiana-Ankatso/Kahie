//! Computer algebra for the app (nb-math's `CasBackend`): Giac linked in when built with
//! `giac` (desktop), else the optional "Maths tools" module's library (`nb-cas`) once the app
//! hands its path to [`cas_use_module`] (Android), else none.

use crate::CoreError;
use std::sync::{Mutex, OnceLock};

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct CasAnswer {
    /// Result in CAS syntax, e.g. `(x-2)*(x-3)`.
    pub text: String,
    /// Result as LaTeX.
    pub latex: String,
}

/// The module's CAS, once [`cas_use_module`] loaded it.
static MODULE: OnceLock<nb_math::cas::plugin::PluginCas> = OnceLock::new();

fn backend() -> &'static dyn nb_math::cas::CasBackend {
    if let Some(m) = MODULE.get() {
        return m;
    }
    static BUILT_IN: OnceLock<Box<dyn nb_math::cas::CasBackend>> = OnceLock::new();
    BUILT_IN.get_or_init(nb_math::cas::default_backend).as_ref()
}

/// Uses the CAS library at `path` (the "Maths tools" module's `libkahie_cas.so`) for the CAS
/// calls of this process from now on. Loading it again is a no-op.
#[uniffi::export]
pub fn cas_use_module(path: String) -> Result<(), CoreError> {
    // Two callers must not both load the library.
    static LOADING: Mutex<()> = Mutex::new(());
    let _guard = LOADING.lock().unwrap_or_else(|p| p.into_inner());
    if MODULE.get().is_some() {
        return Ok(());
    }
    let cas = nb_math::cas::plugin::PluginCas::load(&path).map_err(|detail| CoreError::Format { detail })?;
    let _ = MODULE.set(cas);
    Ok(())
}

/// Whether a CAS can be used now (the UI hides "Compute" otherwise).
#[uniffi::export]
pub fn cas_available() -> bool {
    backend().available()
}

/// Evaluate a CAS command such as `factor(x^2-5x+6)` or `solve(x^2=2,x)`.
#[uniffi::export]
pub fn cas_eval(input: String) -> Result<CasAnswer, CoreError> {
    backend()
        .eval(&input)
        .map(|r| CasAnswer {
            text: r.text,
            latex: r.latex,
        })
        .map_err(|e| CoreError::Format { detail: e.to_string() })
}

/// Operations the text dialog offers (E2.3), applied to what the teacher typed.
#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum CasOp {
    /// The line as typed (a Giac command or an expression).
    AsTyped,
    Solve,
    Factor,
    Expand,
    Simplify,
    Derivative,
    Antiderivative,
    /// Decimal value (evalf).
    Numeric,
}

/// The variable of an expression: `x` if present, else `t`, `n`, `y`, else the first
/// single-letter name (function names and constants are skipped).
pub fn main_variable(expr: &str) -> String {
    const WORDS: &[&str] = &[
        "arcsin", "arccos", "arctan", "asin", "acos", "atan", "sinh", "cosh", "tanh", "sin", "cos", "tan", "exp", "ln",
        "log", "sqrt", "abs", "floor", "ceil", "sign", "pi", "e", "i",
    ];
    let mut letters: Vec<char> = vec![];
    let chars: Vec<char> = expr.chars().collect();
    let mut i = 0;
    while i < chars.len() {
        if chars[i].is_ascii_alphabetic() {
            let mut j = i;
            while j < chars.len() && chars[j].is_ascii_alphabetic() {
                j += 1;
            }
            let word: String = chars[i..j].iter().collect();
            // Split "xsin" / "2ax" like the parser: known words first, other letters alone.
            let mut rest = word.as_str();
            while !rest.is_empty() {
                if let Some(w) = WORDS.iter().filter(|w| w.len() > 1).find(|w| rest.starts_with(**w)) {
                    rest = &rest[w.len()..];
                } else {
                    let c = rest.chars().next().unwrap();
                    if c != 'e' && c != 'i' {
                        letters.push(c);
                    }
                    rest = &rest[1..];
                }
            }
            i = j;
        } else {
            i += 1;
        }
    }
    for v in ['x', 't', 'n', 'y'] {
        if letters.contains(&v) {
            return v.to_string();
        }
    }
    letters.first().map_or("x".into(), |c| c.to_string())
}

/// What a teacher types on a tablet keyboard, in Giac's syntax: superscript digits become
/// powers (`x²` → `x^2`, `x⁻¹` → `x^(-1)`), and `×`, `÷`, `·`, `−`, `≤`, `≥`, `≠`, `∞` their
/// ASCII forms. Without this Giac reads `x²` as an unknown name (`xmicro^2`) and answers nonsense.
pub fn normalize_input(input: &str) -> String {
    fn sup(c: char) -> Option<char> {
        Some(match c {
            '⁰' => '0',
            '¹' => '1',
            '²' => '2',
            '³' => '3',
            '⁴' => '4',
            '⁵' => '5',
            '⁶' => '6',
            '⁷' => '7',
            '⁸' => '8',
            '⁹' => '9',
            '⁻' => '-',
            '⁺' => '+',
            'ⁿ' => 'n',
            _ => return None,
        })
    }
    let mut out = String::with_capacity(input.len());
    let mut chars = input.chars().peekable();
    while let Some(c) = chars.next() {
        if let Some(first) = sup(c) {
            let mut run = String::from(first);
            while let Some(n) = chars.peek().and_then(|&n| sup(n)) {
                run.push(n);
                chars.next();
            }
            if run.chars().count() == 1 && run != "-" && run != "+" {
                out.push('^');
                out.push_str(&run);
            } else {
                out.push_str("^(");
                out.push_str(&run);
                out.push(')');
            }
            continue;
        }
        match c {
            '×' | '·' | '⋅' | '∙' => out.push('*'),
            '÷' | '∕' => out.push('/'),
            '−' | '–' => out.push('-'),
            '≤' | '⩽' => out.push_str("<="),
            '≥' | '⩾' => out.push_str(">="),
            '≠' => out.push_str("!="),
            '∞' => out.push_str("inf"),
            '\u{00A0}' | '\u{202F}' => out.push(' '),
            _ => out.push(c),
        }
    }
    out
}

/// The Giac command for `op` applied to `input` (one line, as typed), e.g.
/// `Solve` on `x^2 = 2` → `solve(x^2 = 2, x)`.
#[uniffi::export]
pub fn cas_command(op: CasOp, input: String) -> String {
    let input = normalize_input(&input);
    let e = input.trim().trim_start_matches('=').trim();
    let v = main_variable(e);
    match op {
        CasOp::AsTyped => e.to_string(),
        CasOp::Solve => {
            let eq = if e.contains('=') {
                e.to_string()
            } else {
                format!("{e} = 0")
            };
            format!("solve({eq}, {v})")
        }
        CasOp::Factor => format!("factor({e})"),
        CasOp::Expand => format!("expand({e})"),
        CasOp::Simplify => format!("simplify({e})"),
        CasOp::Derivative => format!("diff({e}, {v})"),
        CasOp::Antiderivative => format!("integrate({e}, {v})"),
        CasOp::Numeric => format!("evalf({e})"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cas_reports_its_availability() {
        assert_eq!(cas_available(), cfg!(feature = "giac"));
        if cas_available() {
            assert_eq!(cas_eval("diff(x^3,x)".into()).unwrap().text, "3*x^2");
        } else {
            assert!(cas_eval("1+1".into()).is_err());
        }
    }

    #[test]
    fn commands_from_what_the_teacher_typed() {
        assert_eq!(cas_command(CasOp::Solve, "x^2 = 2".into()), "solve(x^2 = 2, x)");
        assert_eq!(cas_command(CasOp::Solve, "t^2 - 4".into()), "solve(t^2 - 4 = 0, t)");
        assert_eq!(
            cas_command(CasOp::Derivative, "sin(x)exp(x)".into()),
            "diff(sin(x)exp(x), x)"
        );
        assert_eq!(cas_command(CasOp::Antiderivative, "2a".into()), "integrate(2a, a)");
        assert_eq!(cas_command(CasOp::Numeric, "= sqrt(2)".into()), "evalf(sqrt(2))");
        assert_eq!(main_variable("e^x + pi"), "x");
        assert_eq!(main_variable("exp(n)"), "n");
        assert_eq!(main_variable("3"), "x");
    }

    #[test]
    fn tablet_maths_characters_become_giac_syntax() {
        assert_eq!(normalize_input("x²−5x+6"), "x^2-5x+6");
        assert_eq!(normalize_input("2x³ × 4 ÷ 2"), "2x^3 * 4 / 2");
        assert_eq!(normalize_input("x⁻¹ + y¹⁰"), "x^(-1) + y^(10)");
        assert_eq!(normalize_input("a ≤ b ≥ c ≠ ∞"), "a <= b >= c != inf");
        assert_eq!(cas_command(CasOp::Factor, "x²−5x+6".into()), "factor(x^2-5x+6)");
        assert_eq!(cas_command(CasOp::Solve, "x² = 2".into()), "solve(x^2 = 2, x)");
        assert_eq!(cas_command(CasOp::AsTyped, "3×4".into()), "3*4");
        if cas_available() {
            let r = cas_eval(cas_command(CasOp::Factor, "x²−5x+6".into()))
                .unwrap()
                .text
                .replace(' ', "");
            assert!(r == "(x-2)*(x-3)" || r == "(x-3)*(x-2)", "{r}");
        }
    }
}
