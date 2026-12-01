//! Handwritten symbol classifier: strokes -> 28x28 image -> small CNN -> class probabilities.
//!
//! Port of the glyph classifier of Mikajy (`web/core_main.js` `feat` and `web/core_cnn.js`),
//! whose author relicensed it to GPL-3.0-or-later for Kahie. Only the code is ported here.
//! Weights are loaded from a file at run time; see `docs/spikes/p0-06-glyph-model.md` for
//! which weights may be shipped (training data must be free: no non-commercial datasets).
//!
//! Network: conv3x3(C1) - maxpool - conv3x3(C2) - maxpool - fc(FC) - fc(classes), ReLU,
//! NHWC layout, weights `[ky][kx][ci][co]`.

use nb_ink::Point;
use serde::Deserialize;

const SIDE: usize = 28;
const CANVAS: usize = 112; // rendering resolution; 4x4 boxes are averaged into one pixel
const PEN: f64 = 11.6; // pen width on the 112 canvas
const FIT: f64 = 80.0; // the glyph's longer side is scaled to this many canvas pixels

/// Error loading a model.
#[derive(Debug, PartialEq, Eq)]
pub enum ModelError {
    Json(String),
    Base64,
    Shape(&'static str),
}

impl std::fmt::Display for ModelError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            ModelError::Json(e) => write!(f, "model JSON: {e}"),
            ModelError::Base64 => write!(f, "model weights: invalid base64"),
            ModelError::Shape(s) => write!(f, "model weights: {s}"),
        }
    }
}
impl std::error::Error for ModelError {}

#[derive(Deserialize)]
struct Raw {
    #[serde(default)]
    fmt: Option<String>,
    cls: Vec<String>,
    w1: String,
    b1: String,
    w2: String,
    b2: String,
    w3: String,
    b3: String,
    w4: String,
    b4: String,
}

/// A class and its probability.
#[derive(Clone, Debug, PartialEq)]
pub struct Candidate {
    pub class: String,
    pub p: f32,
}

/// The CNN with its weights.
pub struct GlyphModel {
    classes: Vec<String>,
    w1: Vec<f32>,
    b1: Vec<f32>,
    w2: Vec<f32>,
    b2: Vec<f32>,
    w3: Vec<f32>,
    b3: Vec<f32>,
    w4: Vec<f32>,
    b4: Vec<f32>,
}

fn b64(s: &str) -> Result<Vec<u8>, ModelError> {
    let val = |c: u8| -> Option<u32> {
        match c {
            b'A'..=b'Z' => Some((c - b'A') as u32),
            b'a'..=b'z' => Some((c - b'a') as u32 + 26),
            b'0'..=b'9' => Some((c - b'0') as u32 + 52),
            b'+' => Some(62),
            b'/' => Some(63),
            _ => None,
        }
    };
    let mut out = Vec::with_capacity(s.len() / 4 * 3);
    let (mut acc, mut bits) = (0u32, 0);
    for c in s.bytes().filter(|c| !c.is_ascii_whitespace() && *c != b'=') {
        acc = (acc << 6) | val(c).ok_or(ModelError::Base64)?;
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push((acc >> bits) as u8);
            acc &= (1 << bits) - 1;
        }
    }
    Ok(out)
}

fn f16_to_f32(h: u16) -> f32 {
    let e = ((h >> 10) & 31) as i32;
    let m = (h & 1023) as f32;
    let s = if h & 0x8000 != 0 { -1.0 } else { 1.0 };
    match e {
        0 => s * m * 5.960_464_5e-8,
        31 => {
            if m != 0.0 {
                f32::NAN
            } else {
                s * f32::INFINITY
            }
        }
        _ => s * 2f32.powi(e - 15) * (1.0 + m / 1024.0),
    }
}

fn weights(s: &str, f16: bool) -> Result<Vec<f32>, ModelError> {
    let b = b64(s)?;
    if f16 {
        if b.len() % 2 != 0 {
            return Err(ModelError::Shape("odd f16 length"));
        }
        Ok(b.chunks_exact(2)
            .map(|c| f16_to_f32(u16::from_le_bytes([c[0], c[1]])))
            .collect())
    } else {
        if b.len() % 4 != 0 {
            return Err(ModelError::Shape("bad f32 length"));
        }
        Ok(b.chunks_exact(4)
            .map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]]))
            .collect())
    }
}

impl GlyphModel {
    /// Loads a model in the Mikajy JSON layout (`fmt` `"f16"`, or float32 when absent).
    pub fn from_json(json: &str) -> Result<GlyphModel, ModelError> {
        let r: Raw = serde_json::from_str(json).map_err(|e| ModelError::Json(e.to_string()))?;
        let f16 = r.fmt.as_deref() == Some("f16");
        let m = GlyphModel {
            w1: weights(&r.w1, f16)?,
            b1: weights(&r.b1, f16)?,
            w2: weights(&r.w2, f16)?,
            b2: weights(&r.b2, f16)?,
            w3: weights(&r.w3, f16)?,
            b3: weights(&r.b3, f16)?,
            w4: weights(&r.w4, f16)?,
            b4: weights(&r.b4, f16)?,
            classes: r.cls,
        };
        let (c1, c2, fc, nc) = (m.b1.len(), m.b2.len(), m.b3.len(), m.b4.len());
        if nc != m.classes.len() {
            return Err(ModelError::Shape("class count"));
        }
        if m.w1.len() != 9 * c1 || m.w2.len() != 9 * c1 * c2 || m.w3.len() != 49 * c2 * fc || m.w4.len() != fc * nc {
            return Err(ModelError::Shape("layer sizes"));
        }
        Ok(m)
    }

    pub fn classes(&self) -> &[String] {
        &self.classes
    }

    /// Class probabilities for a 28x28 image with values in [0, 1].
    pub fn predict(&self, x: &[f32; SIDE * SIDE]) -> Vec<f32> {
        let (c1, c2, fc, nc) = (self.b1.len(), self.b2.len(), self.b3.len(), self.b4.len());
        let a1 = conv(x, SIDE, SIDE, 1, &self.w1, &self.b1, c1);
        let p1 = pool(&a1, SIDE, SIDE, c1);
        let a2 = conv(&p1, SIDE / 2, SIDE / 2, c1, &self.w2, &self.b2, c2);
        let p2 = pool(&a2, SIDE / 2, SIDE / 2, c2);
        let mut hid = self.b3.clone();
        for (i, &v) in p2.iter().enumerate() {
            if v != 0.0 {
                let row = &self.w3[i * fc..(i + 1) * fc];
                for (h, w) in hid.iter_mut().zip(row) {
                    *h += v * w;
                }
            }
        }
        let mut out = self.b4.clone();
        for (j, &h) in hid.iter().enumerate() {
            if h > 0.0 {
                let row = &self.w4[j * nc..(j + 1) * nc];
                for (o, w) in out.iter_mut().zip(row) {
                    *o += h * w;
                }
            }
        }
        let mx = out.iter().cloned().fold(f32::NEG_INFINITY, f32::max);
        let mut s = 0.0;
        for o in out.iter_mut() {
            *o = (*o - mx).exp();
            s += *o;
        }
        for o in out.iter_mut() {
            *o /= s;
        }
        out
    }

    /// The `n` most likely classes for the strokes of one glyph, best first.
    pub fn classify(&self, strokes: &[Vec<Point>], n: usize) -> Vec<Candidate> {
        let Some(img) = rasterise(strokes) else {
            return Vec::new();
        };
        let p = self.predict(&img);
        let mut v: Vec<Candidate> = self
            .classes
            .iter()
            .zip(p)
            .map(|(c, p)| Candidate { class: c.clone(), p })
            .collect();
        v.sort_by(|a, b| b.p.total_cmp(&a.p));
        v.truncate(n);
        v
    }
}

/// 3x3 "same" convolution + ReLU, NHWC.
fn conv(x: &[f32], h: usize, w: usize, ci: usize, k: &[f32], b: &[f32], co: usize) -> Vec<f32> {
    let mut o = vec![0.0f32; h * w * co];
    for y in 0..h {
        for xx in 0..w {
            let op = (y * w + xx) * co;
            o[op..op + co].copy_from_slice(b);
            for ky in 0..3 {
                let yy = y as isize + ky as isize - 1;
                if yy < 0 || yy >= h as isize {
                    continue;
                }
                for kx in 0..3 {
                    let x2 = xx as isize + kx as isize - 1;
                    if x2 < 0 || x2 >= w as isize {
                        continue;
                    }
                    let ip = (yy as usize * w + x2 as usize) * ci;
                    let wp = (ky * 3 + kx) * ci * co;
                    for c in 0..ci {
                        let v = x[ip + c];
                        if v == 0.0 {
                            continue;
                        }
                        let wr = &k[wp + c * co..wp + (c + 1) * co];
                        for (oo, ww) in o[op..op + co].iter_mut().zip(wr) {
                            *oo += v * ww;
                        }
                    }
                }
            }
            for v in &mut o[op..op + co] {
                if *v < 0.0 {
                    *v = 0.0;
                }
            }
        }
    }
    o
}

/// 2x2 max pooling.
fn pool(x: &[f32], h: usize, w: usize, c: usize) -> Vec<f32> {
    let (ho, wo) = (h / 2, w / 2);
    let mut o = vec![0.0f32; ho * wo * c];
    for y in 0..ho {
        for xx in 0..wo {
            for ch in 0..c {
                let i = (2 * y * w + 2 * xx) * c + ch;
                let m = x[i].max(x[i + c]).max(x[i + w * c]).max(x[i + w * c + c]);
                o[(y * wo + xx) * c + ch] = m;
            }
        }
    }
    o
}

fn seg_dist(p: (f64, f64), a: (f64, f64), b: (f64, f64)) -> f64 {
    let (dx, dy) = (b.0 - a.0, b.1 - a.1);
    let l2 = dx * dx + dy * dy;
    let t = if l2 == 0.0 {
        0.0
    } else {
        (((p.0 - a.0) * dx + (p.1 - a.1) * dy) / l2).clamp(0.0, 1.0)
    };
    ((p.0 - a.0 - t * dx).hypot(p.1 - a.1 - t * dy)).abs()
}

/// Draws the strokes with round caps, centred and scaled so the longer side is 80 of 112
/// pixels, then averages 4x4 blocks to 28x28. `None` when there is no point.
pub fn rasterise(strokes: &[Vec<Point>]) -> Option<[f32; SIDE * SIDE]> {
    let pts = || strokes.iter().flatten();
    pts().next()?;
    let (mut x0, mut y0, mut x1, mut y1) = (f64::MAX, f64::MAX, f64::MIN, f64::MIN);
    for p in pts() {
        x0 = x0.min(p.x);
        x1 = x1.max(p.x);
        y0 = y0.min(p.y);
        y1 = y1.max(p.y);
    }
    let k = FIT / (x1 - x0).max(y1 - y0).max(1.0);
    let (cx, cy) = ((x0 + x1) / 2.0, (y0 + y1) / 2.0);
    let half = CANVAS as f64 / 2.0;
    let map = |p: &Point| ((p.x - cx) * k + half, (p.y - cy) * k + half);
    // Segments (a single point becomes a zero-length one: a dot of the pen's width).
    let mut segs: Vec<((f64, f64), (f64, f64))> = Vec::new();
    for s in strokes {
        match s.len() {
            0 => {}
            1 => segs.push((map(&s[0]), map(&s[0]))),
            _ => segs.extend(s.windows(2).map(|w| (map(&w[0]), map(&w[1])))),
        }
    }
    let hw = PEN / 2.0;
    let mut cov = vec![0.0f32; CANVAS * CANVAS];
    for (a, b) in &segs {
        let (lo_x, hi_x) = (a.0.min(b.0) - hw - 1.0, a.0.max(b.0) + hw + 1.0);
        let (lo_y, hi_y) = (a.1.min(b.1) - hw - 1.0, a.1.max(b.1) + hw + 1.0);
        let (px0, px1) = (
            lo_x.floor().max(0.0) as usize,
            (hi_x.ceil().max(0.0) as usize).min(CANVAS - 1),
        );
        let (py0, py1) = (
            lo_y.floor().max(0.0) as usize,
            (hi_y.ceil().max(0.0) as usize).min(CANVAS - 1),
        );
        for py in py0..=py1 {
            for px in px0..=px1 {
                let d = seg_dist((px as f64 + 0.5, py as f64 + 0.5), *a, *b);
                let c = (hw + 0.5 - d).clamp(0.0, 1.0) as f32;
                let cell = &mut cov[py * CANVAS + px];
                if c > *cell {
                    *cell = c;
                }
            }
        }
    }
    let mut o = [0.0f32; SIDE * SIDE];
    for y in 0..CANVAS {
        for x in 0..CANVAS {
            o[(y / 4) * SIDE + x / 4] += cov[y * CANVAS + x] / 16.0;
        }
    }
    Some(o)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pt(x: f64, y: f64) -> Point {
        Point { x, y, p: 0.5, t: 0.0 }
    }

    fn enc(v: &[f32]) -> String {
        const T: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        let bytes: Vec<u8> = v.iter().flat_map(|f| f.to_le_bytes()).collect();
        let mut s = String::new();
        for c in bytes.chunks(3) {
            let n = (c[0] as u32) << 16 | (*c.get(1).unwrap_or(&0) as u32) << 8 | *c.get(2).unwrap_or(&0) as u32;
            for i in 0..4 {
                if i <= c.len() {
                    s.push(T[(n >> (18 - 6 * i) & 63) as usize] as char);
                } else {
                    s.push('=');
                }
            }
        }
        s
    }

    #[test]
    fn f16_known_values() {
        assert_eq!(f16_to_f32(0x3C00), 1.0);
        assert_eq!(f16_to_f32(0xC000), -2.0);
        assert_eq!(f16_to_f32(0x0001), 5.960_464_5e-8);
        assert!(f16_to_f32(0x7E00).is_nan());
    }

    #[test]
    fn base64_roundtrip() {
        let v = [1.5f32, -2.25, 0.0, 1e-3];
        let back = weights(&enc(&v), false).unwrap();
        assert_eq!(back, v);
        assert_eq!(b64("!!!"), Err(ModelError::Base64));
    }

    #[test]
    fn raster_is_centred_and_scale_free() {
        let line = |s: f64| vec![vec![pt(10.0, 10.0), pt(10.0 + 50.0 * s, 10.0)]];
        let a = rasterise(&line(1.0)).unwrap();
        let b = rasterise(&line(3.0)).unwrap();
        for (u, v) in a.iter().zip(b.iter()) {
            assert!((u - v).abs() < 1e-4);
        }
        let ink: f32 = a.iter().sum();
        assert!(ink > 20.0 && ink < 120.0, "ink {ink}");
        // Horizontal line: centred rows, empty top and bottom rows.
        assert!(a[..SIDE].iter().all(|v| *v == 0.0));
        assert!(a[(SIDE - 1) * SIDE..].iter().all(|v| *v == 0.0));
        assert!(a[14 * SIDE + 14] > 0.9);
        assert!(rasterise(&[]).is_none());
        assert!(rasterise(&[vec![pt(1.0, 1.0)]]).is_some(), "a dot is drawn");
    }

    /// Tiny model: 1 conv channel pair, fc 2, 2 classes; loads, and probabilities sum to 1.
    #[test]
    fn tiny_model_loads_and_predicts() {
        let (c1, c2, fc, nc) = (1usize, 1usize, 2usize, 2usize);
        let mut w1 = vec![0.0f32; 9 * c1];
        w1[4] = 1.0; // identity kernel
        let w2 = {
            let mut w = vec![0.0f32; 9 * c1 * c2];
            w[4] = 1.0;
            w
        };
        let w3: Vec<f32> = (0..49 * c2 * fc)
            .map(|i| if i % 2 == 0 { 0.01 } else { -0.01 })
            .collect();
        let w4 = vec![1.0, -1.0, -1.0, 1.0];
        let json = format!(
            r#"{{"cls":["a","b"],"w1":"{}","b1":"{}","w2":"{}","b2":"{}","w3":"{}","b3":"{}","w4":"{}","b4":"{}"}}"#,
            enc(&w1),
            enc(&[0.0]),
            enc(&w2),
            enc(&[0.0]),
            enc(&w3),
            enc(&[0.0, 0.0]),
            enc(&w4),
            enc(&[0.0, 0.0])
        );
        let m = GlyphModel::from_json(&json).unwrap();
        let strokes = vec![vec![pt(0.0, 0.0), pt(40.0, 40.0)]];
        let c = m.classify(&strokes, 2);
        assert_eq!(c.len(), 2);
        assert!((c[0].p + c[1].p - 1.0).abs() < 1e-5);
        assert!(c[0].p >= c[1].p);
        let bad = json.replace(r#""cls":["a","b"]"#, r#""cls":["a"]"#);
        assert_eq!(
            GlyphModel::from_json(&bad).err(),
            Some(ModelError::Shape("class count"))
        );
        let _ = (nc,);
    }

    /// With the real Mikajy weights (not in the repository): `KAHIE_GLYPH_MODEL=path cargo test`.
    #[test]
    fn real_model_reads_simple_glyphs() {
        let Ok(path) = std::env::var("KAHIE_GLYPH_MODEL") else {
            return;
        };
        let m = GlyphModel::from_json(&std::fs::read_to_string(path).unwrap()).unwrap();
        let one = vec![vec![pt(50.0, 0.0), pt(50.0, 100.0)]];
        // A bare vertical stroke is a 1, an l or an i: context rules decide, not the CNN.
        assert!(["1", "l", "i"].contains(&m.classify(&one, 3)[0].class.as_str()));
        let plus = vec![
            vec![pt(0.0, 50.0), pt(100.0, 50.0)],
            vec![pt(50.0, 0.0), pt(50.0, 100.0)],
        ];
        assert_eq!(m.classify(&plus, 3)[0].class, "+");
        let minus = vec![vec![pt(0.0, 50.0), pt(100.0, 50.0)]];
        assert_eq!(m.classify(&minus, 3)[0].class, "-");
    }
}
