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
        .map(|r| MathReading {
            valid: nb_math::parse(&r.linear).is_ok(),
            linear: r.linear,
            score: r.score,
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn no_model_reads_nothing_and_bad_json_is_an_error() {
        assert!(
            read_math(vec![vec![HwrPoint { x: 0.0, y: 0.0 }, HwrPoint { x: 1.0, y: 50.0 }]], 3).is_empty()
                || math_model_loaded()
        );
        assert!(matches!(load_math_model("{}".into()), Err(CoreError::Format { .. })));
    }
}
