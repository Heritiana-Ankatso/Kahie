//! Which recognised lines are formulas rather than words.
//!
//! The text reader is made for words. On a formula it returns confident-looking nonsense, so the
//! typeset step keeps the writer's own ink for such lines instead of replacing it with that text.

/// Symbols that show up in maths and almost never in prose.
const MATH: &str = "=+−-×÷^∑∫√∞≤≥≠≈→⇒⇔∈∉⊂⊆∪∩∀∃∂∇±·<>|{}[]_/*π∆Δθλμσφω";

/// True when `text` reads like a formula: mostly symbols, digits and one-letter names, with few real words.
pub fn looks_like_formula(text: &str) -> bool {
    let t = text.trim();
    if t.is_empty() {
        return false;
    }
    let mut words = 0; // runs of 4 or more letters
    let mut run = 0;
    let mut letters_in_words = 0;
    let mut symbols = 0;
    let mut total = 0;
    for c in t.chars().chain(std::iter::once(' ')) {
        if c.is_alphabetic() {
            run += 1;
        } else {
            if run >= 4 {
                words += 1;
                letters_in_words += run;
            }
            run = 0;
        }
        if !c.is_whitespace() {
            total += 1;
            if MATH.contains(c) {
                symbols += 1;
            }
        }
    }
    if total == 0 {
        return false;
    }
    let word_share = letters_in_words as f64 / total as f64;
    // A sentence has words. A line without any, carrying several operators, is a formula.
    (symbols >= 2 && word_share < 0.5) || (words == 0 && symbols >= 1 && total >= 4)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn formulas() {
        for s in [
            "3x + 2 = 7",
            "f(x) = x^2 - 1",
            "∫ x dx = x²/2",
            "a² + b² = c²",
            "1..)^(09)pi^(ln)",
        ] {
            assert!(looks_like_formula(s), "{s}");
        }
    }

    #[test]
    fn words_stay_text() {
        for s in [
            "Exercice 2 :",
            "Soit f une fonction continue",
            "Théorème de Rolle",
            "Hello world",
            "x",
            "",
            "Donc x = 2 car f est croissante",
        ] {
            assert!(!looks_like_formula(s), "{s}");
        }
    }
}
