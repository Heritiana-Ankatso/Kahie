//! Sequences (lycée): uₙ given explicitly (`2n + 1`) or by a recurrence uₙ₊₁ = f(uₙ, n)
//! with u₀ given (`u + 2n + 1`, `0.8u`).
//!
//! The term is written `u` (or `x`), the index `n`. In an explicit formula the index may also
//! be written `x`, as in a function plot. Terms start at index 0.

use crate::{parse_in, parse_in2, Expr, ParseError};

#[derive(Clone, Debug, PartialEq)]
pub enum Sequence {
    /// uₙ = f(n); `f` is in [`Expr::X`].
    Explicit(Expr),
    /// u₀ and uₙ₊₁ = f(uₙ, n); in `f`, [`Expr::X`] is uₙ and [`Expr::Y`] is n.
    Recurrence { f: Expr, u0: f64 },
}

/// Try the variable names in order; the first that parses wins, else the first error.
fn parse_first(body: &str, tries: &[(char, Option<char>)]) -> Result<Expr, ParseError> {
    let mut first = None;
    for (v, w) in tries {
        match parse_in2(body, *v, *w) {
            Ok(e) => return Ok(e),
            Err(e) => {
                first.get_or_insert(e);
            }
        }
    }
    Err(first.expect("at least one try"))
}

/// The right-hand side of `u_n = …`, `u(n+1) = …` or the bare expression.
fn body(src: &str) -> &str {
    match src.split_once('=') {
        Some((_, r)) => r,
        None => src,
    }
}

impl Sequence {
    /// uₙ = f(n), e.g. `2n + 1`, `u_n = 3*2^n`.
    pub fn explicit(src: &str) -> Result<Self, ParseError> {
        let b = body(src);
        let f = parse_in(b, 'n').or_else(|e| parse_in(b, 'x').map_err(|_| e))?;
        Ok(Sequence::Explicit(f))
    }

    /// u₀ and uₙ₊₁ = f(uₙ, n), e.g. `u + 2n + 1`, `0.8x`, `u_(n+1) = u/2 + 1`.
    pub fn recurrence(src: &str, u0: f64) -> Result<Self, ParseError> {
        let f = parse_first(body(src), &[('u', Some('n')), ('x', Some('n'))])?;
        Ok(Sequence::Recurrence { f, u0 })
    }

    /// uₙ.
    pub fn term(&self, n: u32) -> f64 {
        match self {
            Sequence::Explicit(f) => f.eval(f64::from(n)),
            Sequence::Recurrence { f, u0 } => (0..n).fold(*u0, |u, k| f.eval2(u, f64::from(k))),
        }
    }

    /// u₀ … uₙ.
    pub fn terms(&self, n: u32) -> Vec<f64> {
        match self {
            Sequence::Explicit(_) => (0..=n).map(|k| self.term(k)).collect(),
            Sequence::Recurrence { f, u0 } => {
                let mut out = Vec::with_capacity(n as usize + 1);
                let mut u = *u0;
                out.push(u);
                for k in 0..n {
                    u = f.eval2(u, f64::from(k));
                    out.push(u);
                }
                out
            }
        }
    }

    /// uₐ + … + u_b.
    pub fn sum(&self, a: u32, b: u32) -> f64 {
        if b < a {
            return 0.0;
        }
        self.terms(b)[a as usize..].iter().sum()
    }

    /// The first n ≤ `max` with `test(uₙ)` (threshold algorithms), if any.
    pub fn first(&self, max: u32, test: impl Fn(f64) -> bool) -> Option<u32> {
        match self {
            Sequence::Explicit(_) => (0..=max).find(|k| test(self.term(*k))),
            Sequence::Recurrence { f, u0 } => {
                let mut u = *u0;
                for k in 0..=max {
                    if test(u) {
                        return Some(k);
                    }
                    u = f.eval2(u, f64::from(k));
                }
                None
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn explicit_and_recurrent_sequences() {
        let odd = Sequence::explicit("u_n = 2n + 1").unwrap();
        assert_eq!(odd.terms(3), vec![1.0, 3.0, 5.0, 7.0]);
        assert_eq!(odd.sum(0, 9), 100.0);
        // uₙ₊₁ = uₙ + 2n + 1, u₀ = 0: the squares.
        let sq = Sequence::recurrence("u + 2n + 1", 0.0).unwrap();
        assert_eq!(sq.term(5), 25.0);
        assert_eq!(sq.terms(4), vec![0.0, 1.0, 4.0, 9.0, 16.0]);
        // Term written x, as in plots.
        let geo = Sequence::recurrence("0.8x", 100.0).unwrap();
        assert_eq!(geo.first(1000, |u| u < 10.0), Some(11));
        assert_eq!(Sequence::recurrence("u_(n+1) = u/2", 8.0).unwrap().term(3), 1.0);
        assert!(Sequence::recurrence("u + k", 0.0).is_err());
    }
}
