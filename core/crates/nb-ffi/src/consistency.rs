//! What the screen shows must be what the page holds (no erased ink coming back, no ink
//! missing). A long random run of the edits a user makes (pen, highlighter, whole and partial
//! erase, an erase given up, undo, redo, moves, deletes, layers, closing and reopening the page)
//! checks after every step that:
//!
//! - the drawing order (`layout`) has one geometry per key, and a key never stands for two
//!   different geometries (the Android view caches one path per key);
//! - the tile display list (`ink_tile`, used by the tile cache) holds exactly those strokes;
//! - an erase that is given up (`cancel_erase`) leaves the page as it was, and an erase that
//!   is kept removes what it hid (`erasing_keys`) and nothing comes back by itself afterwards;
//! - the page reopened from storage shows the same ink.
//!
//! Debug builds also compare every incremental update of the core's view with a full rebuild.

use super::*;
use std::collections::HashMap;

/// Small deterministic generator (xorshift64*), so a failure can be replayed from its seed.
struct Rng(u64);

impl Rng {
    fn next(&mut self) -> u64 {
        self.0 ^= self.0 >> 12;
        self.0 ^= self.0 << 25;
        self.0 ^= self.0 >> 27;
        self.0.wrapping_mul(0x2545_F491_4F6C_DD1D)
    }
    fn below(&mut self, n: u64) -> u64 {
        self.next() % n
    }
    fn f(&mut self, lo: f64, hi: f64) -> f64 {
        lo + (self.next() >> 11) as f64 / (1u64 << 53) as f64 * (hi - lo)
    }
}

fn stroke(doc: &PageDoc, r: &mut Rng) {
    let tool = [InkTool::Pen, InkTool::Highlighter, InkTool::Pencil, InkTool::Brush][r.below(4) as usize];
    let (mut x, mut y) = (r.f(20.0, 560.0), r.f(20.0, 800.0));
    doc.begin_stroke(tool, 0x1d1d1f + r.below(3) as u32, r.f(1.5, 8.0), x, y, 0.5);
    let n = 2 + r.below(40);
    let (dx, dy) = (r.f(-6.0, 6.0), r.f(-6.0, 6.0));
    let mut pts = vec![];
    for _ in 0..n {
        x += dx + r.f(-2.0, 2.0);
        y += dy + r.f(-2.0, 2.0);
        pts.extend([x, y, r.f(0.2, 1.0)]);
    }
    doc.add_points(pts);
    if r.below(8) == 0 {
        doc.snap_current();
    }
    doc.end_stroke(1.0, false);
}

/// Erase along a random path; returns the keys hidden while erasing.
fn erase_path(doc: &PageDoc, r: &mut Rng, partial: bool) -> Vec<String> {
    if partial {
        doc.begin_partial_erase();
    } else {
        doc.begin_erase();
    }
    let (mut x, mut y) = (r.f(0.0, 600.0), r.f(0.0, 840.0));
    for _ in 0..(1 + r.below(12)) {
        let (nx, ny) = (x + r.f(-60.0, 60.0), y + r.f(-60.0, 60.0));
        doc.erase_segment(x, y, nx, ny, r.f(3.0, 14.0));
        (x, y) = (nx, ny);
    }
    let mut keys = doc.erasing_keys();
    keys.sort();
    keys
}

fn whole_page(doc: &PageDoc, exclude: Vec<String>) -> Vec<RenderItem> {
    doc.ink_tile(-2000.0, -2000.0, 4000.0, 4000.0, 1.0, exclude)
}

/// Strokes in the drawing order (blocks have keys too, but no geometry).
fn stroke_keys(doc: &PageDoc) -> Vec<String> {
    doc.layout()
        .into_iter()
        .filter(|k| doc.geometry(k.clone()).is_some())
        .collect()
}

fn check(doc: &PageDoc, seen: &mut HashMap<String, Vec<f32>>, step: usize, what: &str) {
    let keys = doc.layout();
    let mut unique = keys.clone();
    unique.sort();
    unique.dedup();
    assert_eq!(
        unique.len(),
        keys.len(),
        "step {step} ({what}): a key twice in the drawing order"
    );
    let strokes = stroke_keys(doc);
    for k in &strokes {
        let g = doc.geometry(k.clone()).unwrap();
        assert_eq!(g.key, *k, "step {step} ({what}): geometry under another key");
        if let Some(before) = seen.get(k) {
            assert_eq!(
                before, &g.coords,
                "step {step} ({what}): key {k} now stands for other ink"
            );
        }
        seen.insert(k.clone(), g.coords);
    }
    // The tile cache draws exactly the strokes of the drawing order, and nothing once they
    // are all left out (as while they are being erased or moved).
    assert_eq!(
        whole_page(doc, vec![]).len(),
        strokes.len(),
        "step {step} ({what}): tiles differ from the page"
    );
    assert!(
        whole_page(doc, strokes).is_empty(),
        "step {step} ({what}): tiles show excluded ink"
    );
}

fn run(seed: u64, steps: usize) {
    let dir = std::env::temp_dir().join(format!("kahie-consistency-{}-{seed}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let path = dir.join("p.kpage").to_string_lossy().to_string();
    let mut doc = PageDoc::open(path.clone()).unwrap();
    let mut r = Rng(seed | 1);
    let mut seen = HashMap::new();
    let mut layers: Vec<String> = vec![];
    let mut erased = 0;
    for step in 0..steps {
        let before = doc.layout();
        let what;
        match r.below(100) {
            0..=34 => {
                what = "draw";
                stroke(&doc, &mut r);
            }
            35..=59 => {
                let partial = r.below(2) == 0;
                what = if partial { "partial erase" } else { "erase" };
                let hidden = erase_path(&doc, &mut r, partial);
                for k in &hidden {
                    assert!(before.contains(k), "step {step}: erasing a key that is not on the page");
                }
                doc.end_erase();
                erased += hidden.len();
                let after = doc.layout();
                for k in &hidden {
                    if !partial {
                        assert!(!after.contains(k), "step {step}: erased ink still on the page");
                    }
                }
                // Nothing that was not touched changed.
                for k in &before {
                    if !hidden.contains(k) {
                        assert!(after.contains(k), "step {step}: untouched ink went away");
                    }
                }
            }
            60..=64 => {
                what = "erase given up";
                let partial = r.below(2) == 0;
                erase_path(&doc, &mut r, partial);
                doc.cancel_erase();
                assert_eq!(doc.layout(), before, "step {step}: a cancelled erase changed the page");
            }
            65..=74 => {
                what = "undo";
                doc.undo();
            }
            75..=79 => {
                what = "redo";
                doc.redo();
            }
            80..=82 => {
                what = "move";
                let ids = doc.select_rect(r.f(0.0, 300.0), r.f(0.0, 400.0), r.f(300.0, 600.0), r.f(400.0, 840.0));
                doc.move_items(ids, r.f(-40.0, 40.0), r.f(-40.0, 40.0));
            }
            83..=84 => {
                what = "scale and turn";
                let ids = doc.select_rect(r.f(0.0, 300.0), r.f(0.0, 400.0), r.f(300.0, 600.0), r.f(400.0, 840.0));
                if r.below(2) == 0 {
                    doc.set_shapes_shown(ids, r.below(2) == 0);
                } else {
                    doc.transform_items(ids, 300.0, 400.0, r.f(0.5, 1.6), r.f(-1.0, 1.0), r.f(-20.0, 20.0), 0.0);
                }
            }
            85..=87 => {
                what = "delete";
                let ids = doc.select_rect(r.f(0.0, 300.0), r.f(0.0, 400.0), r.f(300.0, 600.0), r.f(400.0, 840.0));
                doc.delete_items(ids);
            }
            88..=92 => {
                what = "layers";
                if layers.is_empty() || r.below(3) == 0 {
                    layers.push(doc.add_layer(format!("L{step}")));
                }
                let l = layers[r.below(layers.len() as u64) as usize].clone();
                match r.below(3) {
                    0 => {
                        doc.set_active_layer(l);
                    }
                    1 => {
                        doc.set_layer_visible(l, false);
                    }
                    _ => {
                        doc.set_layer_visible(l, true);
                    }
                }
            }
            _ => {
                what = "reopen";
                doc.save().unwrap();
                drop(doc);
                doc = PageDoc::open(path.clone()).unwrap();
                assert_eq!(doc.layout(), before, "step {step}: the page reopened with other ink");
            }
        }
        check(&doc, &mut seen, step, what);
        // A page that is closed now (app killed) shows the same ink when it is opened again.
        if step % 25 == 24 {
            let now = doc.layout();
            let again = PageDoc::open(path.clone()).unwrap();
            assert_eq!(
                again.layout(),
                now,
                "step {step} ({what}): storage holds other ink than the screen"
            );
        }
    }
    assert!(erased > 20, "seed {seed}: the run erased almost nothing ({erased})");
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn screen_matches_page_through_random_edits() {
    for seed in [1, 7, 42, 2026, 0x5eed] {
        run(seed, 400);
    }
}
