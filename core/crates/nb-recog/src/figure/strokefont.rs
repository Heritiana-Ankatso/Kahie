//! A small single-line ("stroke") font, so labels can be drawn as ink inside a figure (a graph's
//! vertex and edge labels). Glyphs live on a grid 6 units tall from the top of a capital (y 0)
//! to the baseline (y 6); small letters start at y 2, descenders reach y 8.
//!
//! Text is TeX-like in the small: `_1` / `_{12}` is a subscript, `^2` / `^{n}` a superscript,
//! and `\alpha`, `\beta`, … `\to`, `\emptyset` give Greek letters and arrows.

/// Lines of text laid out: strokes in font units (x right from 0, y down, baseline at 6),
/// and the width.
pub struct Laid {
    pub strokes: Vec<Vec<(f64, f64)>>,
    pub width: f64,
}

/// Height of a capital letter, in font units.
pub const CAP: f64 = 6.0;
const GAP: f64 = 1.6;

/// (advance width, strokes) of a character: strokes are `x,y` points separated by spaces and
/// strokes by `/`.
fn glyph(c: char) -> Option<(f64, &'static str)> {
    Some(match c {
        'A' => (4.0, "0,6 2,0 4,6/1,4 3,4"),
        'B' => (4.0, "0,6 0,0 3,0 4,1 4,2 3,3 0,3/3,3 4,4 4,5 3,6 0,6"),
        'C' => (4.0, "4,1 3,0 1,0 0,1 0,5 1,6 3,6 4,5"),
        'D' => (4.0, "0,0 0,6 2,6 4,4 4,2 2,0 0,0"),
        'E' => (4.0, "4,0 0,0 0,6 4,6/0,3 3,3"),
        'F' => (4.0, "4,0 0,0 0,6/0,3 3,3"),
        'G' => (4.0, "4,1 3,0 1,0 0,1 0,5 1,6 3,6 4,5 4,3 2,3"),
        'H' => (4.0, "0,0 0,6/4,0 4,6/0,3 4,3"),
        'I' => (3.0, "0.5,0 2.5,0/1.5,0 1.5,6/0.5,6 2.5,6"),
        'J' => (4.0, "4,0 4,5 3,6 1,6 0,5"),
        'K' => (4.0, "0,0 0,6/4,0 0,3 4,6"),
        'L' => (4.0, "0,0 0,6 4,6"),
        'M' => (5.0, "0,6 0,0 2.5,4 5,0 5,6"),
        'N' => (4.0, "0,6 0,0 4,6 4,0"),
        'O' => (4.0, "1,0 3,0 4,1 4,5 3,6 1,6 0,5 0,1 1,0"),
        'P' => (4.0, "0,6 0,0 3,0 4,1 4,2 3,3 0,3"),
        'Q' => (4.0, "1,0 3,0 4,1 4,5 3,6 1,6 0,5 0,1 1,0/2,4 4,6"),
        'R' => (4.0, "0,6 0,0 3,0 4,1 4,2 3,3 0,3/2,3 4,6"),
        'S' => (4.0, "4,1 3,0 1,0 0,1 0,2 1,3 3,3 4,4 4,5 3,6 1,6 0,5"),
        'T' => (4.0, "0,0 4,0/2,0 2,6"),
        'U' => (4.0, "0,0 0,5 1,6 3,6 4,5 4,0"),
        'V' => (4.0, "0,0 2,6 4,0"),
        'W' => (5.0, "0,0 1,6 2.5,2 4,6 5,0"),
        'X' => (4.0, "0,0 4,6/4,0 0,6"),
        'Y' => (4.0, "0,0 2,3 4,0/2,3 2,6"),
        'Z' => (4.0, "0,0 4,0 0,6 4,6"),
        'a' => (3.0, "3,2 3,6/3,3 2,2 1,2 0,3 0,5 1,6 2,6 3,5"),
        'b' => (3.0, "0,0 0,6/0,3 1,2 2,2 3,3 3,5 2,6 1,6 0,5"),
        'c' => (3.0, "3,3 2,2 1,2 0,3 0,5 1,6 2,6 3,5"),
        'd' => (3.0, "3,0 3,6/3,3 2,2 1,2 0,3 0,5 1,6 2,6 3,5"),
        'e' => (3.0, "0,4 3,4 3,3 2,2 1,2 0,3 0,5 1,6 2,6 3,5"),
        'f' => (3.0, "3,0 2,0 1,1 1,6/0,2 3,2"),
        'g' => (3.0, "3,2 3,7 2,8 1,8 0,7/3,3 2,2 1,2 0,3 0,5 1,6 2,6 3,5"),
        'h' => (3.0, "0,0 0,6/0,3 1,2 2,2 3,3 3,6"),
        'i' => (2.0, "1,2 1,6/1,0.6 1,1"),
        'j' => (2.0, "1.5,2 1.5,7 0.5,8 0,8/1.5,0.6 1.5,1"),
        'k' => (3.0, "0,0 0,6/3,2 0,4.5/1,4 3,6"),
        'l' => (2.0, "1,0 1,6"),
        'm' => (5.0, "0,2 0,6/0,3 1,2 2,2 2.5,3 2.5,6/2.5,3 3.5,2 4.5,2 5,3 5,6"),
        'n' => (3.0, "0,2 0,6/0,3 1,2 2,2 3,3 3,6"),
        'o' => (3.0, "1,2 2,2 3,3 3,5 2,6 1,6 0,5 0,3 1,2"),
        'p' => (3.0, "0,2 0,8/0,3 1,2 2,2 3,3 3,5 2,6 1,6 0,5"),
        'q' => (3.0, "3,2 3,8/3,3 2,2 1,2 0,3 0,5 1,6 2,6 3,5"),
        'r' => (3.0, "0,2 0,6/0,3 1,2 3,2"),
        's' => (3.0, "3,2.5 2.5,2 0.5,2 0,2.8 1,4 2.5,4 3,5 2.5,6 0.5,6 0,5.5"),
        't' => (3.0, "1,0.5 1,5 2,6 3,6/0,2 3,2"),
        'u' => (3.0, "0,2 0,5 1,6 2,6 3,5/3,2 3,6"),
        'v' => (3.0, "0,2 1.5,6 3,2"),
        'w' => (5.0, "0,2 1,6 2.5,3 4,6 5,2"),
        'x' => (3.0, "0,2 3,6/3,2 0,6"),
        'y' => (3.0, "0,2 1.5,6/3,2 1.5,6 1,7.5 0,8"),
        'z' => (3.0, "0,2 3,2 0,6 3,6"),
        '0' => (3.0, "1,0 2,0 3,1 3,5 2,6 1,6 0,5 0,1 1,0"),
        '1' => (3.0, "0.5,1.5 2,0 2,6/0.5,6 3,6"),
        '2' => (4.0, "0,1 1,0 3,0 4,1 4,2 0,6 4,6"),
        '3' => (4.0, "0,1 1,0 3,0 4,1 4,2 3,3 1,3/3,3 4,4 4,5 3,6 1,6 0,5"),
        '4' => (4.0, "3,6 3,0 0,4 4,4"),
        '5' => (4.0, "4,0 0,0 0,3 3,3 4,4 4,5 3,6 1,6 0,5"),
        '6' => (4.0, "4,1 3,0 1,0 0,1 0,5 1,6 3,6 4,5 4,4 3,3 0,3.5"),
        '7' => (4.0, "0,0 4,0 1.5,6"),
        '8' => (
            4.0,
            "1,0 3,0 4,1 4,2 3,3 1,3 0,2 0,1 1,0/1,3 0,4 0,5 1,6 3,6 4,5 4,4 3,3",
        ),
        '9' => (4.0, "4,2.5 3,3 1,3 0,2 0,1 1,0 3,0 4,1 4,5 3,6 1,6 0,5"),
        '+' => (4.0, "0,3 4,3/2,1 2,5"),
        '-' => (3.0, "0,3 3,3"),
        '=' => (4.0, "0,2 4,2/0,4 4,4"),
        '(' => (2.0, "2,0 1,2 1,4 2,6"),
        ')' => (2.0, "0,0 1,2 1,4 0,6"),
        '[' => (2.0, "2,0 0.5,0 0.5,6 2,6"),
        ']' => (2.0, "0,0 1.5,0 1.5,6 0,6"),
        ',' => (1.5, "1,5 1,6 0,7.5"),
        '.' => (1.5, "1,5.4 1,6"),
        ':' => (1.5, "1,2.4 1,3/1,5.4 1,6"),
        '\'' => (1.5, "1,0 1,1.8"),
        '*' => (4.0, "0,1.5 4,4.5/4,1.5 0,4.5/2,0.5 2,5.5"),
        '/' => (3.0, "3,0 0,6"),
        '<' => (3.0, "3,1 0,3 3,5"),
        '>' => (3.0, "0,1 3,3 0,5"),
        '|' => (1.5, "1,0 1,7"),
        '~' => (4.0, "0,3 1,2 3,4 4,3"),
        '!' => (1.5, "1,0 1,4/1,5.4 1,6"),
        '?' => (4.0, "0,1 1,0 3,0 4,1 4,2 2,3.5 2,4.5/2,5.4 2,6"),
        'α' => (4.0, "4,2 2,2 0.5,3 0,4 0.5,5.5 2,6 3,4.5 4,6/3,2 2,3.5"),
        'β' => (3.0, "0,8 0,1 1,0 2,0 3,1 3,2 2,3 1,3/2,3 3,4 3,5 2,6 1,6 0,5"),
        'γ' => (4.0, "0,2 2,5.5 4,2/2,5.5 2,8"),
        'δ' => (3.0, "2.5,0 1,0 2,1 3,2.5 3,4.5 2,6 1,6 0,4.5 0,2.5 1,1.5 2,1"),
        'ε' => (3.0, "3,2.5 2,2 1,2 0,3 1,4 2,4/1,4 0,5 1,6 2,6 3,5.5"),
        'θ' => (3.0, "1,0 2,0 3,1 3,5 2,6 1,6 0,5 0,1 1,0/0,3 3,3"),
        'λ' => (4.0, "0,0 3.5,6/1.8,3 0,6"),
        'μ' => (3.0, "0,2 0,8/0,5 1,6 2,6 3,5/3,2 3,6"),
        'π' => (4.0, "0,2 4,2/1,2 1,6/3,2 3,6"),
        'ρ' => (3.0, "0,8 0,3 1,2 2,2 3,3 3,5 2,6 1,6 0,5"),
        'σ' => (4.0, "4,2 1.5,2 0,3 0,5 1.5,6 3,5 3,3 2,2"),
        'τ' => (3.0, "0,2 3,2/1.5,2 1.5,6 2.5,6"),
        'φ' => (4.0, "2,0 2,8/2,2 0.5,2.5 0,4 0.5,5.5 2,6 3.5,5.5 4,4 3.5,2.5 2,2"),
        'ψ' => (4.0, "0,2 0,4 1,5 2,5 3,5 4,4 4,2/2,0 2,8"),
        'ω' => (4.0, "0,2 0,5 1,6 2,5 3,6 4,5 4,2"),
        'Δ' => (5.0, "0,6 2.5,0 5,6 0,6"),
        'Σ' => (4.0, "4,0 0,0 2,3 0,6 4,6"),
        'Π' => (4.0, "0,0 4,0/0.7,0 0.7,6/3.3,0 3.3,6"),
        'Φ' => (4.0, "2,0 2,6/1,1.5 0,2.5 0,3.5 1,4.5 3,4.5 4,3.5 4,2.5 3,1.5 1,1.5"),
        'Ω' => (5.0, "0,6 1.5,6 0.5,4 0.5,2 2.5,0 4.5,2 4.5,4 3.5,6 5,6"),
        '→' => (5.0, "0,3 5,3/3.5,1.5 5,3 3.5,4.5"),
        '←' => (5.0, "0,3 5,3/1.5,1.5 0,3 1.5,4.5"),
        '∅' => (4.0, "1,0 3,0 4,1 4,5 3,6 1,6 0,5 0,1 1,0/0,6 4,0"),
        '∞' => (6.0, "3,3 2,2 1,2 0,3 1,4 2,4 3,3 4,2 5,2 6,3 5,4 4,4 3,3"),
        '×' => (4.0, "0.5,1.5 3.5,4.5/3.5,1.5 0.5,4.5"),
        '⊗' => (5.0, "2.5,0.5 4,1 5,3 4,5 2.5,5.5 1,5 0,3 1,1 2.5,0.5/1,1 4,5/4,1 1,5"),
        '⊕' => (
            5.0,
            "2.5,0.5 4,1 5,3 4,5 2.5,5.5 1,5 0,3 1,1 2.5,0.5/0,3 5,3/2.5,0.5 2.5,5.5",
        ),
        '∘' => (3.0, "1.5,2 2.5,3 2.5,4 1.5,5 0.5,4 0.5,3 1.5,2"),
        _ => return None,
    })
}

/// The character a `\name` stands for.
fn named(name: &str) -> Option<char> {
    Some(match name {
        "alpha" => 'α',
        "beta" => 'β',
        "gamma" => 'γ',
        "delta" => 'δ',
        "epsilon" | "varepsilon" => 'ε',
        "theta" => 'θ',
        "lambda" => 'λ',
        "mu" => 'μ',
        "pi" => 'π',
        "rho" => 'ρ',
        "sigma" => 'σ',
        "tau" => 'τ',
        "phi" | "varphi" => 'φ',
        "psi" => 'ψ',
        "omega" => 'ω',
        "Delta" => 'Δ',
        "Sigma" => 'Σ',
        "Pi" => 'Π',
        "Phi" => 'Φ',
        "Omega" => 'Ω',
        "to" | "rightarrow" => '→',
        "leftarrow" => '←',
        "emptyset" | "varnothing" => '∅',
        "infty" => '∞',
        "times" => '×',
        "otimes" => '⊗',
        "oplus" => '⊕',
        "circ" => '∘',
        "ast" => '*',
        _ => return None,
    })
}

fn parse(s: &'static str) -> Vec<Vec<(f64, f64)>> {
    s.split('/')
        .map(|st| {
            st.split(' ')
                .filter_map(|p| {
                    let (x, y) = p.split_once(',')?;
                    Some((x.parse().ok()?, y.parse().ok()?))
                })
                .collect()
        })
        .collect()
}

/// One piece of text with its size (1 or the script size) and rise.
struct Run {
    ch: char,
    scale: f64,
    dy: f64,
}

const SCRIPT: f64 = 0.62;

fn runs(text: &str) -> Vec<Run> {
    let cs: Vec<char> = text.chars().collect();
    let mut out = vec![];
    let (mut i, mut mode) = (0, 0i8); // mode: 0 normal, 1 subscript, -1 superscript
    let mut group: Option<(i8, usize)> = None;
    let push = |ch: char, mode: i8, out: &mut Vec<Run>| {
        let (scale, dy) = match mode {
            1 => (SCRIPT, 3.0),
            -1 => (SCRIPT, -2.4),
            _ => (1.0, 0.0),
        };
        out.push(Run { ch, scale, dy });
    };
    while i < cs.len() {
        let c = cs[i];
        match c {
            '_' | '^' => {
                let m = if c == '_' { 1 } else { -1 };
                if cs.get(i + 1) == Some(&'{') {
                    group = Some((m, i + 1));
                    mode = m;
                    i += 2;
                    continue;
                }
                if let Some(&n) = cs.get(i + 1) {
                    if n == '\\' {
                        i += 1;
                        let (ch, used) = command(&cs, i);
                        if let Some(ch) = ch {
                            push(ch, m, &mut out);
                        }
                        i += used;
                        continue;
                    }
                    push(n, m, &mut out);
                    i += 2;
                    continue;
                }
                i += 1;
            }
            '}' if group.is_some() => {
                group = None;
                mode = 0;
                i += 1;
            }
            '{' => i += 1,
            '\\' => {
                let (ch, used) = command(&cs, i);
                if let Some(ch) = ch {
                    push(ch, mode, &mut out);
                }
                i += used;
            }
            _ => {
                push(c, mode, &mut out);
                i += 1;
            }
        }
    }
    out
}

/// `\name` at `i`: the character and how many characters it took.
fn command(cs: &[char], i: usize) -> (Option<char>, usize) {
    let mut j = i + 1;
    while j < cs.len() && cs[j].is_ascii_alphabetic() {
        j += 1;
    }
    let name: String = cs[i + 1..j].iter().collect();
    (named(&name), (j - i).max(1))
}

/// Lay `text` out on one line. Spaces are gaps; unknown characters are skipped.
pub fn lay_out(text: &str) -> Laid {
    let mut strokes = vec![];
    let mut x = 0.0;
    for r in runs(text) {
        if r.ch == ' ' {
            x += 3.0 * r.scale;
            continue;
        }
        let Some((adv, def)) = glyph(r.ch) else {
            continue;
        };
        // Scripts hang from the baseline, so the scale is about y = 6.
        for st in parse(def) {
            strokes.push(
                st.into_iter()
                    .map(|(gx, gy)| (x + gx * r.scale, 6.0 - (6.0 - gy) * r.scale + r.dy))
                    .collect(),
            );
        }
        x += (adv + GAP) * r.scale;
    }
    Laid {
        strokes,
        width: (x - GAP).max(0.0),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_glyph_parses_inside_its_box() {
        for c in (' '..='~').chain("αβγδεθλμπρστφψωΔΣΠΦΩ→←∅∞×⊗⊕∘".chars()) {
            if let Some((adv, def)) = glyph(c) {
                for st in parse(def) {
                    assert!(st.len() >= 2, "{c} has a stroke of one point");
                    for (x, y) in st {
                        assert!(
                            (0.0..=adv + 0.01).contains(&x) && (0.0..=8.0).contains(&y),
                            "{c}: {x},{y}"
                        );
                    }
                }
            }
        }
    }

    #[test]
    fn text_has_width_scripts_and_commands() {
        let a = lay_out("A");
        let ab = lay_out("AB");
        assert!(ab.width > a.width + 4.0);
        assert!(!lay_out("\\alpha").strokes.is_empty());
        // x_1 is narrower than x1 and its 1 sits lower.
        let sub = lay_out("x_1");
        let flat = lay_out("x1");
        assert!(sub.width < flat.width);
        let low = sub.strokes.last().unwrap().iter().map(|p| p.1).fold(0.0, f64::max);
        assert!(low > 6.0);
        let sup = lay_out("x^{12}");
        assert_eq!(sup.strokes.len(), lay_out("x12").strokes.len());
        assert!(lay_out("").strokes.is_empty());
    }
}
