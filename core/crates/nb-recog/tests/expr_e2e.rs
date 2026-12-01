//! End to end: handwritten expressions (synthetic, fonts the model never saw) -> linear text.
//! Skipped when `models/glyph-v1.f16.json` is absent. Accuracy is recorded, not tuned: see
//! `models/MODEL.md`. Regenerate the fixtures with `tools/make_expr_fixtures.py`.

use nb_ink::Point;
use nb_recog::glyph::GlyphModel;
use nb_recog::hwr::{ClassicMath, MathHwr};
use serde::Deserialize;

#[derive(Deserialize)]
struct Fixture {
    expected: String,
    strokes: Vec<Vec<[f64; 2]>>,
}

fn edit_distance(a: &str, b: &str) -> usize {
    let (a, b): (Vec<char>, Vec<char>) = (a.chars().collect(), b.chars().collect());
    let mut prev: Vec<usize> = (0..=b.len()).collect();
    for i in 1..=a.len() {
        let mut cur = vec![i];
        for j in 1..=b.len() {
            let sub = prev[j - 1] + usize::from(a[i - 1] != b[j - 1]);
            cur.push(sub.min(prev[j] + 1).min(cur[j - 1] + 1));
        }
        prev = cur;
    }
    prev[b.len()]
}

#[test]
fn expressions_on_unseen_fonts() {
    let root = env!("CARGO_MANIFEST_DIR");
    // `KAHIE_EXPR_FIXTURES=<file>` runs another set (a development set) and skips the floors.
    let custom = std::env::var("KAHIE_EXPR_FIXTURES").ok();
    let Ok(json) = std::fs::read_to_string(format!("{root}/models/glyph-v1.f16.json")) else {
        eprintln!("models/glyph-v1.f16.json not present: skipped");
        return;
    };
    let hwr = ClassicMath::new(GlyphModel::from_json(&json).unwrap());
    let fixtures: Vec<Fixture> = serde_json::from_str(
        &std::fs::read_to_string(
            custom
                .clone()
                .unwrap_or_else(|| format!("{root}/tests/fixtures/expr_strokes.json")),
        )
        .unwrap(),
    )
    .unwrap();
    let (mut exact, mut dist, mut total_len) = (0usize, 0usize, 0usize);
    for f in &fixtures {
        let strokes: Vec<Vec<Point>> = f
            .strokes
            .iter()
            .map(|s| {
                s.iter()
                    .map(|p| Point {
                        x: p[0],
                        y: p[1],
                        p: 0.5,
                        t: 0.0,
                    })
                    .collect()
            })
            .collect();
        let got = hwr
            .read(&strokes, 1)
            .into_iter()
            .next()
            .map(|r| r.linear)
            .unwrap_or_default();
        if got == f.expected {
            exact += 1;
        }
        dist += edit_distance(&got, &f.expected);
        total_len += f.expected.chars().count();
        eprintln!("{:<28} {}", f.expected, got);
    }
    let n = fixtures.len();
    let cer = dist as f64 / total_len as f64;
    eprintln!("exact {exact}/{n}, character error rate {:.1} %", 100.0 * cer);
    if custom.is_some() {
        return;
    }
    assert!(n >= 30);
    // Floors measured on the first run (see models/MODEL.md); they only guard against regressions.
    assert!(
        exact as f64 / n as f64 >= EXACT_FLOOR,
        "exact match fell to {exact}/{n}"
    );
    assert!(cer <= CER_CEILING, "character error rate rose to {cer:.3}");
}

const EXACT_FLOOR: f64 = 0.05;
const CER_CEILING: f64 = 0.50;
