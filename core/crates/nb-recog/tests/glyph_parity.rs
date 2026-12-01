//! The Rust CNN must agree with the numpy reference forward pass in `tools/pack_model.py`.
//! Skipped when the model file is absent.

use nb_recog::glyph::GlyphModel;
use serde::Deserialize;

#[derive(Deserialize)]
struct Case {
    x: Vec<f32>,
    p: Vec<f32>,
}
#[derive(Deserialize)]
struct Parity {
    cls: Vec<String>,
    cases: Vec<Case>,
}

#[test]
fn rust_matches_numpy() {
    let root = env!("CARGO_MANIFEST_DIR");
    let Ok(json) = std::fs::read_to_string(format!("{root}/models/glyph-v1.f16.json")) else {
        eprintln!("model not present: skipped");
        return;
    };
    let m = GlyphModel::from_json(&json).unwrap();
    let par: Parity =
        serde_json::from_str(&std::fs::read_to_string(format!("{root}/tests/fixtures/glyph_parity.json")).unwrap())
            .unwrap();
    assert_eq!(m.classes(), par.cls.as_slice());
    assert!(par.cases.len() >= 16);
    for (k, c) in par.cases.iter().enumerate() {
        let mut img = [0.0f32; 784];
        img.copy_from_slice(&c.x);
        let p = m.predict(&img);
        for (j, (a, b)) in p.iter().zip(&c.p).enumerate() {
            assert!((a - b).abs() < 1e-3, "case {k} class {j}: rust {a} numpy {b}");
        }
    }
}
