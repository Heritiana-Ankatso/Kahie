//! Handwriting recognition interfaces (ADR-0006) and the classic maths pipeline:
//! strokes -> glyph groups -> CNN candidates -> exponents, function words, fractions, roots
//! -> a linear expression string that `nb_math::parse` accepts.

use crate::glyph::GlyphModel;
use crate::segment::{group, split_fractions, BBox};
use crate::structure::{assign_sup, to_linear, word_fix, Cand, Glyph};
use nb_ink::Point;

/// One reading of a line of handwritten maths.
#[derive(Clone, Debug, PartialEq)]
pub struct MathReading {
    /// Expression text, e.g. `sin(30)+x^(2)`, `(1)/(2)`, `sqrt(9)`.
    pub linear: String,
    /// Product of the chosen candidates' probabilities (0..1), a rough confidence.
    pub score: f64,
}

/// One reading of handwritten text.
#[derive(Clone, Debug, PartialEq)]
pub struct TextReading {
    pub text: String,
    pub score: f64,
}

/// Maths handwriting recogniser. Implementations must work offline.
pub trait MathHwr {
    /// The `n_best` most likely readings of the strokes of one line, best first.
    fn read(&self, strokes: &[Vec<Point>], n_best: usize) -> Vec<MathReading>;
}

/// Text handwriting recogniser. Not implemented yet: it needs a free training corpus
/// (see `docs/spikes/p1-29-text-hwr-free.md`).
pub trait TextHwr {
    /// Language codes supported (`"fr"`, `"en"`, `"mg"`).
    fn languages(&self) -> &[&'static str];
    fn read(&self, strokes: &[Vec<Point>], lang: &str, n_best: usize) -> Vec<TextReading>;
}

/// Classes the model can emit but the calculator does not use.
const HIDDEN: &str = "dm∫Σ→∞";
const CANDIDATES: usize = 6;

/// The classic pipeline on top of the glyph CNN.
pub struct ClassicMath {
    model: GlyphModel,
}

impl ClassicMath {
    pub fn new(model: GlyphModel) -> ClassicMath {
        ClassicMath { model }
    }

    /// Glyphs of a line in left-to-right order, structure not yet analysed.
    pub fn glyphs(&self, strokes: &[Vec<Point>]) -> Vec<Glyph> {
        // Fraction parts are grouped separately so that a denominator is not absorbed by its bar.
        let mut groups = Vec::new();
        for set in split_fractions(strokes) {
            let sub: Vec<Vec<Point>> = set.iter().map(|&i| strokes[i].clone()).collect();
            for mut g in group(&sub, &[]) {
                g.strokes = g.strokes.iter().map(|&k| set[k]).collect();
                groups.push(g);
            }
        }
        let many = groups.len() > 1;
        // A glyph is a dot (full stop, decimal point) when it is small next to the line's glyphs:
        // relative, so that a small `+` or `-` at a small writing size is not taken for one.
        let median_h = {
            let mut hs: Vec<f64> = groups.iter().map(|g| g.bbox.h().max(g.bbox.w())).collect();
            hs.sort_by(f64::total_cmp);
            hs.get(hs.len() / 2).copied().unwrap_or(0.0)
        };
        let dot_size = (0.22 * median_h).max(4.0);
        let mut out: Vec<Glyph> = Vec::new();
        for g in &groups {
            let bb: BBox = g.bbox;
            let cands: Vec<Cand> = if (g.tiny && many) || bb.w().max(bb.h()) < dot_size {
                vec![Cand { c: '.', p: 1.0 }]
            } else {
                let pts: Vec<Vec<Point>> = g.strokes.iter().map(|&i| strokes[i].clone()).collect();
                self.model
                    .classify(&pts, CANDIDATES + HIDDEN.chars().count())
                    .into_iter()
                    .filter_map(|c| {
                        let ch = c.class.chars().next()?;
                        (!HIDDEN.contains(ch)).then_some(Cand {
                            c: ch,
                            p: f64::from(c.p),
                        })
                    })
                    .take(CANDIDATES)
                    .collect()
            };
            if !cands.is_empty() {
                out.push(Glyph::new(cands, bb));
            }
        }
        out.sort_by(|a, b| a.bbox.cx().total_cmp(&b.bbox.cx()));
        out
    }
}

fn confidence(a: &[Glyph]) -> f64 {
    a.iter().map(|g| g.cands[g.chosen].p).product()
}

impl MathHwr for ClassicMath {
    fn read(&self, strokes: &[Vec<Point>], n_best: usize) -> Vec<MathReading> {
        let mut a = self.glyphs(strokes);
        if a.is_empty() || n_best == 0 {
            return Vec::new();
        }
        word_fix(&mut a);
        assign_sup(&mut a);
        let best = MathReading {
            linear: to_linear(&a),
            score: confidence(&a),
        };
        let mut out = vec![best];
        // Alternatives: re-read the least certain glyphs with their next candidate.
        let mut order: Vec<usize> = (0..a.len()).filter(|&i| !a[i].word && a[i].cands.len() > 1).collect();
        order.sort_by(|&x, &y| a[x].cands[a[x].chosen].p.total_cmp(&a[y].cands[a[y].chosen].p));
        for i in order {
            for alt in 0..a[i].cands.len() {
                if alt == a[i].chosen || out.len() >= n_best {
                    continue;
                }
                let mut b = a.clone();
                b[i].chosen = alt;
                assign_sup(&mut b);
                let r = MathReading {
                    linear: to_linear(&b),
                    score: confidence(&b),
                };
                if !out.iter().any(|o| o.linear == r.linear) {
                    out.push(r);
                }
            }
        }
        out.sort_by(|x, y| y.score.total_cmp(&x.score));
        out.truncate(n_best);
        out
    }
}
