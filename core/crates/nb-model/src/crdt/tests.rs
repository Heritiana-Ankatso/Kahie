use super::*;
use loro::VersionVector;
use nb_recog::Shape;

fn stroke(id: &str, pts: &[(f64, f64)]) -> Item {
    Item {
        id: id.into(),
        content: Content::Stroke(Stroke {
            tool: Tool::Pen,
            color: 0x1d1d1f,
            width: 3.0,
            dash: Default::default(),
            dash_scale: Default::default(),
            points: pts.iter().map(|&(x, y)| Point::new(x, y, 0.5)).collect(),
            interp: None,
            frame: IDENTITY,
        }),
    }
}

fn text(id: &str, s: &str) -> Item {
    Item {
        id: id.into(),
        content: Content::Text {
            rect: crate::Rect {
                x: 0.0,
                y: 0.0,
                w: 100.0,
                h: 20.0,
            },
            text: s.into(),
            size: 16.0,
            color: 0,
            spans: vec![],
        },
    }
}

fn ids(p: &CrdtPage) -> Vec<&str> {
    p.page().items.iter().map(|i| i.id.as_str()).collect()
}

fn raw_ink(p: &CrdtPage, id: &str) -> Vec<u8> {
    let m = child_map(&p.doc.get_map(OBJECTS), id).unwrap();
    match m.get("ink") {
        Some(ValueOrContainer::Value(LoroValue::Binary(b))) => b.to_vec(),
        _ => panic!("no ink"),
    }
}

fn sync(a: &mut CrdtPage, b: &mut CrdtPage) {
    let ab = a.updates_since(&b.version());
    let ba = b.updates_since(&a.version());
    b.import(&ab).unwrap();
    a.import(&ba).unwrap();
}

#[test]
fn add_remove_update_undo_redo() {
    let mut p = CrdtPage::new("p", 1);
    let op = Op::add(p.page(), vec![stroke("a", &[(0.0, 0.0), (10.0, 0.0)]), text("b", "x")]);
    assert!(p.apply(&op));
    assert_eq!(ids(&p), ["a", "b"]);
    let op = Op::remove(p.page(), &["a"]);
    p.apply(&op);
    assert_eq!(ids(&p), ["b"]);
    assert_eq!(p.trash().len(), 1);
    assert!(p.undo());
    assert_eq!(ids(&p), ["a", "b"], "restored at its index");
    let moved = p.page().items[0].translated(5.0, 5.0);
    let op = Op::update(p.page(), vec![moved]);
    p.apply(&op);
    assert_eq!(p.page().items[0].bounds().x, 5.0 - 2.5);
    p.undo();
    assert_eq!(p.page().items[0].bounds().x, -2.5);
    assert!(p.redo());
    assert_eq!(p.page().items[0].bounds().x, 2.5);
    while p.undo() {}
    assert!(p.page().items.is_empty());
    assert!(!p.apply(&Op::remove(p.page(), &["missing"])), "empty op ignored");
}

#[test]
fn snapshot_round_trip_and_migration() {
    let mut old = Page::new("legacy");
    old.template = "grid".into();
    old.items.push(stroke("a", &[(1.0, 2.0), (3.0, 4.0)]));
    old.items.push(text("b", "bonjour"));
    let p = CrdtPage::from_page(&old, 1);
    assert!(!p.can_undo(), "migration is not an undo step");
    assert_eq!(p.template(), "grid");
    assert_eq!(p.page().items, old.items, "points on the 1/16 grid survive exactly");
    let q = CrdtPage::from_snapshot(&p.snapshot(), 2).unwrap();
    assert_eq!(q.page(), p.page());
    assert!(CrdtPage::from_snapshot(b"not a page", 3).is_err());
}

#[test]
fn undo_is_per_user() {
    let mut a = CrdtPage::new("p", 1);
    let mut b = CrdtPage::from_snapshot(&a.snapshot(), 2).unwrap();
    a.apply(&Op::add(a.page(), vec![stroke("mine", &[(0.0, 0.0)])]));
    b.apply(&Op::add(b.page(), vec![stroke("theirs", &[(5.0, 5.0)])]));
    sync(&mut a, &mut b);
    assert_eq!(a.page().items.len(), 2);
    assert!(a.undo());
    assert_eq!(ids(&a), ["theirs"], "only the local change is undone");
    assert!(!a.undo(), "remote changes are not on the local undo stack");
}

#[test]
fn strokes_are_never_rewritten() {
    // ADR-0003: interpretations and moves leave the stored ink untouched.
    let mut p = CrdtPage::new("p", 1);
    p.apply(&Op::add(
        p.page(),
        vec![stroke("s", &[(0.0, 0.0), (50.0, 0.0), (100.0, 0.0)])],
    ));
    let before = raw_ink(&p, "s");
    let mut it = p.page().items[0].clone();
    if let Content::Stroke(st) = &mut it.content {
        st.interp = Some(Interp {
            shape: Shape::Line {
                a: Point::xy(0.0, 0.0),
                b: Point::xy(100.0, 0.0),
            },
            show: true,
        });
    }
    p.apply(&Op::update(p.page(), vec![it]));
    let moved = p.page().items[0].translated(10.0, 20.0);
    p.apply(&Op::update(p.page(), vec![moved]));
    assert_eq!(raw_ink(&p, "s"), before);
    let Content::Stroke(st) = &p.page().items[0].content else {
        unreachable!()
    };
    assert_eq!((st.points[2].x, st.points[2].y), (110.0, 20.0));
    assert_eq!(st.interp.as_ref().unwrap().shape.points()[1], Point::xy(110.0, 20.0));
    while p.undo() {}
    assert!(p.trash().is_empty() && p.page().items.is_empty());
}

#[test]
fn trash_and_restore() {
    let mut p = CrdtPage::new("p", 1);
    p.apply(&Op::add(p.page(), vec![text("a", "1"), text("b", "2")]));
    p.apply(&Op::remove(p.page(), &["a"]));
    assert_eq!(p.trash()[0].id, "a");
    assert!(p.restore(&["a"]));
    assert_eq!(ids(&p), ["b", "a"], "restored on top");
    assert!(!p.restore(&["a"]), "already restored");
}

/// Deterministic PRNG so failures are reproducible.
struct Rng(u64);
impl Rng {
    fn next(&mut self) -> u64 {
        self.0 ^= self.0 << 13;
        self.0 ^= self.0 >> 7;
        self.0 ^= self.0 << 17;
        self.0
    }
    fn below(&mut self, n: usize) -> usize {
        (self.next() % n.max(1) as u64) as usize
    }
}

fn random_command(p: &mut CrdtPage, r: &mut Rng, tag: &str, i: usize) {
    let n = p.page().items.len();
    match r.below(10) {
        0..=4 => {
            let x = r.below(500) as f64;
            let it = stroke(&format!("{tag}{i}"), &[(x, 1.0), (x + 4.0, 9.0)]);
            let op = Op::Add(vec![(r.below(n + 1), it)]);
            p.apply(&op);
        }
        5 | 6 if n > 0 => {
            let id = p.page().items[r.below(n)].id.clone();
            p.apply(&Op::remove(p.page(), &[&id]));
        }
        7 if n > 0 => {
            let it = p.page().items[r.below(n)].translated(1.0, -2.0);
            p.apply(&Op::update(p.page(), vec![it]));
        }
        8 => {
            p.undo();
        }
        _ => {
            p.set_template(["lined", "grid", "dots"][r.below(3)]);
        }
    }
}

#[test]
fn three_replicas_converge_under_random_concurrent_commands() {
    for seed in 1..=20u64 {
        let mut r = Rng(seed.wrapping_mul(0x9e37_79b9_7f4a_7c15));
        let base = CrdtPage::new("p", 100);
        let mut reps: Vec<CrdtPage> = (0..3)
            .map(|k| CrdtPage::from_snapshot(&base.snapshot(), k + 1).unwrap())
            .collect();
        for round in 0..15 {
            for (k, rep) in reps.iter_mut().enumerate() {
                for i in 0..r.below(6) {
                    random_command(rep, &mut r, &format!("r{k}-{round}-"), i);
                }
            }
            // Partial, random gossip between two replicas.
            let (a, b) = (r.below(3), r.below(3));
            if a != b {
                let (lo, hi) = (a.min(b), a.max(b));
                let (left, right) = reps.split_at_mut(hi);
                sync(&mut left[lo], &mut right[0]);
            }
        }
        // Full sync: everyone ends with everything.
        for _ in 0..2 {
            for (a, b) in [(0, 1), (1, 2), (0, 2)] {
                let (left, right) = reps.split_at_mut(b);
                sync(&mut left[a], &mut right[0]);
            }
        }
        assert_eq!(reps[0].page(), reps[1].page(), "seed {seed}");
        assert_eq!(reps[1].page(), reps[2].page(), "seed {seed}");
        let unique: std::collections::HashSet<_> = ids(&reps[0]).into_iter().collect();
        assert_eq!(
            unique.len(),
            reps[0].page().items.len(),
            "no duplicate objects, seed {seed}"
        );
    }
}

#[test]
fn unsaved_changes_are_handed_out_once_and_reload_exactly() {
    let mut p = CrdtPage::new("p", 1);
    let mut log: Vec<Vec<u8>> = vec![];
    log.push(p.take_unsaved().expect("initial meta"));
    assert!(p.take_unsaved().is_none());
    p.apply(&Op::add(p.page(), vec![stroke("a", &[(0.0, 0.0), (4.0, 4.0)])]));
    log.push(p.take_unsaved().unwrap());
    p.undo();
    p.redo();
    p.set_template("dots");
    log.push(p.take_unsaved().unwrap());
    let chunks: Vec<&[u8]> = log.iter().map(Vec::as_slice).collect();
    let mut q = CrdtPage::load(&chunks, 2).unwrap();
    assert_eq!(q.page(), p.page());
    assert!(q.take_unsaved().is_none(), "loaded state counts as saved");
}

#[test]
#[ignore]
fn print_update_sizes() {
    let mut p = CrdtPage::new("p", 1);
    p.take_unsaved();
    for i in 0..3 {
        let pts: Vec<(f64, f64)> = (0..150)
            .map(|k| (k as f64 * 0.7 + i as f64, (k as f64 * 0.1).sin() * 20.0))
            .collect();
        p.apply(&Op::add(p.page(), vec![stroke(&format!("s{i}"), &pts)]));
        let u = p.take_unsaved().unwrap();
        let ink = inkcodec::encode(&match &p.page().items[i].content {
            Content::Stroke(s) => s.points.clone(),
            _ => unreachable!(),
        })
        .len();
        eprintln!("stroke {i}: update {} bytes, ink blob {ink} bytes", u.len());
    }
}

#[test]
fn sync_cursor_sends_local_changes_once_and_never_echoes_remote_ones() {
    let mut a = CrdtPage::new("p", 1);
    let mut relay_a = VersionVector::default();
    let init = a.sync_outgoing(&mut relay_a).unwrap();
    assert!(a.sync_outgoing(&mut relay_a).is_none());
    let mut b = CrdtPage::load(&[&init], 2).unwrap();
    let mut relay_b = b.version();
    b.apply(&Op::add(b.page(), vec![stroke("b", &[(0.0, 0.0), (5.0, 5.0)])]));
    let from_b = b.sync_outgoing(&mut relay_b).unwrap();
    a.sync_incoming(&from_b, &mut relay_a).unwrap();
    assert!(a.sync_outgoing(&mut relay_a).is_none(), "remote change not echoed back");
    a.apply(&Op::add(a.page(), vec![stroke("a", &[(9.0, 9.0), (1.0, 1.0)])]));
    let from_a = a.sync_outgoing(&mut relay_a).unwrap();
    assert!(from_a.len() < from_b.len() + 400, "only the new stroke is sent");
    b.sync_incoming(&from_a, &mut relay_b).unwrap();
    assert_eq!(a.page(), b.page());
    // Offline edits from an earlier session (another peer id) are still uploaded.
    let mut a2 = CrdtPage::load(&[&a.snapshot()], 3).unwrap();
    let mut stale = relay_a.clone();
    a.apply(&Op::add(a.page(), vec![stroke("offline", &[(2.0, 2.0), (3.0, 3.0)])]));
    a2.import(&a.snapshot()).unwrap();
    assert!(a2.sync_outgoing(&mut stale).is_some());
}

#[test]
#[ignore]
fn profile_remote_import() {
    let a0 = CrdtPage::new("p", 1);
    let mut b = CrdtPage::load(&[&a0.snapshot()], 2).unwrap();
    let mut a = CrdtPage::load(&[&a0.snapshot()], 3).unwrap();
    let pts: Vec<(f64, f64)> = (0..150).map(|k| (k as f64, (k as f64 * 0.1).sin() * 9.0)).collect();
    for i in 0..3000 {
        b.apply(&Op::Add(vec![(usize::MAX, stroke(&format!("b{i}"), &pts))]));
    }
    a.import(&b.snapshot()).unwrap();
    let mut t_doc = 0.0;
    let mut t_all = 0.0;
    for i in 0..200 {
        b.apply(&Op::Add(vec![(usize::MAX, stroke(&format!("n{i}"), &pts))]));
        let u = b.updates_since(&a.version());
        let t = std::time::Instant::now();
        a.doc.import(&u).unwrap();
        t_doc += t.elapsed().as_secs_f64();
        let t = std::time::Instant::now();
        a.rebuild();
        t_all += t.elapsed().as_secs_f64();
    }
    eprintln!(
        "per import: loro import {:.3} ms, rebuild {:.3} ms",
        t_doc * 5.0,
        t_all * 5.0
    );
}

#[test]
fn assets_are_stored_once_and_sync() {
    let mut a = CrdtPage::new("p", 1);
    a.put_asset("abc", b"png-bytes");
    a.put_asset("abc", b"ignored");
    a.set_template("grid"); // the next change commits the asset with it
    assert_eq!(a.asset("abc").as_deref(), Some(&b"png-bytes"[..]));
    assert_eq!(a.asset_hashes(), vec!["abc".to_string()]);
    let b = CrdtPage::load(&[&a.snapshot()], 2).unwrap();
    assert_eq!(b.asset("abc").as_deref(), Some(&b"png-bytes"[..]));
    assert!(b.asset("missing").is_none());
}

#[test]
fn background_is_set_cleared_and_synced() {
    let mut a = CrdtPage::new("p", 1);
    assert!(a.background().is_none());
    a.set_background(Some(("h1", b"jpeg")));
    assert_eq!(a.background().as_deref(), Some("h1"));
    assert_eq!(a.asset("h1").as_deref(), Some(&b"jpeg"[..]));
    let b = CrdtPage::load(&[&a.snapshot()], 2).unwrap();
    assert_eq!(b.background().as_deref(), Some("h1"));
    assert!(a.undo());
    assert!(a.background().is_none(), "setting a background is one undo step");
    a.set_background(None);
    assert!(a.background().is_none());
}

#[test]
fn reorder_brings_to_front_and_sends_to_back_in_one_undo_step() {
    let mut p = CrdtPage::new("p", 1);
    let items: Vec<Item> = ["a", "b", "c", "d"]
        .iter()
        .map(|id| stroke(id, &[(0.0, 0.0), (5.0, 5.0)]))
        .collect();
    p.apply(&Op::add(p.page(), items));
    assert!(p.reorder(&["a", "c"], true));
    assert_eq!(ids(&p), ["b", "d", "a", "c"]);
    assert!(!p.reorder(&["a", "c"], true), "already on top");
    assert!(p.reorder(&["c"], false));
    assert_eq!(ids(&p), ["c", "b", "d", "a"]);
    assert!(!p.reorder(&["zz"], false));
    assert!(p.undo());
    assert_eq!(ids(&p), ["b", "d", "a", "c"]);
    // Another replica converges.
    let mut q = CrdtPage::load(&[&p.snapshot()], 2).unwrap();
    assert_eq!(ids(&q), ids(&p));
    q.reorder(&["b"], true);
    p.import(&q.updates_since(&p.version())).unwrap();
    assert_eq!(ids(&p), ["d", "a", "c", "b"]);
}

#[test]
fn revert_to_an_earlier_version_is_one_new_undoable_change() {
    let mut p = CrdtPage::new("p", 1);
    p.apply(&Op::add(
        p.page(),
        vec![stroke("a", &[(0.0, 0.0), (5.0, 5.0)]), text("t", "hello")],
    ));
    let then = p.frontiers();
    let before = p.page().items.clone();
    // Later: move the stroke, edit the text, delete... then add something.
    let moved = p.page().items[0].translated(10.0, 0.0);
    p.apply(&Op::update(p.page(), vec![moved]));
    p.apply(&Op::remove(p.page(), &["t"]));
    p.apply(&Op::add(p.page(), vec![stroke("b", &[(1.0, 1.0), (2.0, 2.0)])]));
    assert_eq!(p.page_at(&then).unwrap().items, before, "preview of the old version");
    let after = p.page().items.clone();

    assert!(p.revert_to(&then).unwrap());
    assert_eq!(p.page().items, before);
    assert!(!p.revert_to(&then).unwrap(), "already like that");
    assert!(p.undo(), "one undo step");
    assert_eq!(p.page().items, after);
    assert!(p.redo());
    assert_eq!(p.page().items, before);
    // It is an ordinary change: another replica converges to it.
    let q = CrdtPage::load(&[&p.snapshot()], 2).unwrap();
    assert_eq!(q.page().items, before);
}

#[test]
fn page_size_is_stored_synced_and_defaults_to_a4() {
    let mut p = CrdtPage::new("p", 1);
    assert_eq!(p.size(), "a4");
    p.set_size("nonsense");
    assert_eq!(p.size(), "a4", "unknown sizes are ignored");
    p.set_size("a5-landscape");
    assert_eq!(p.size(), "a5-landscape");
    assert_eq!(crate::page_dims(p.size()), (794.0, 559.0));
    let q = CrdtPage::load(&[&p.snapshot()], 2).unwrap();
    assert_eq!(q.size(), "a5-landscape");
    // JSON keeps old documents valid: no `size` field for A4.
    let json = serde_json::to_string(CrdtPage::new("x", 3).page()).unwrap();
    assert!(!json.contains("size"));
    assert!(serde_json::to_string(q.page())
        .unwrap()
        .contains("\"size\":\"a5-landscape\""));
}

#[test]
fn pdf_source_and_text_layer_sync_and_appear_in_the_page() {
    use crate::PdfSource;
    let mut p = CrdtPage::new("p", 1);
    assert_eq!(p.pdf_source(), None);
    let src = PdfSource {
        asset: "ab".repeat(32),
        page_index: 41,
    };
    p.set_pdf_source(Some(&src), Some(r#"[["Kahie",0.1,0.1,0.2,0.12]]"#));
    assert_eq!(p.page().pdf.as_ref(), Some(&src));
    let q = CrdtPage::load(&[&p.snapshot()], 2).unwrap();
    assert_eq!(q.pdf_source(), Some(src.clone()));
    assert!(q.pdf_text_layer().contains("Kahie"));
    let json = serde_json::to_string(q.page()).unwrap();
    assert!(
        json.contains(r#""pdf":{"asset":"#) && json.contains(r#""page_index":41"#),
        "{json}"
    );
    // A page made from its plain view keeps the PDF page.
    let r = CrdtPage::from_page(q.page(), 3);
    assert_eq!(r.pdf_source(), Some(src));
    p.set_pdf_source(None, None);
    assert_eq!(
        (p.pdf_source(), p.page().pdf.clone(), p.pdf_text_layer()),
        (None, None, String::new())
    );
}

#[test]
fn custom_page_sizes() {
    use crate::{custom_size, page_dims, parse_custom_size, valid_size};
    assert_eq!(custom_size(210.0, 99.0).as_deref(), Some("210x99mm"));
    assert_eq!(custom_size(148.04, 105.25).as_deref(), Some("148x105.3mm"));
    for (w, h) in [(49.0, 100.0), (100.0, 1001.0), (f64::NAN, 100.0), (-1.0, 100.0)] {
        assert_eq!(custom_size(w, h), None, "{w}x{h}");
    }
    assert_eq!(parse_custom_size("210x99mm"), Some((210.0, 99.0)));
    for bad in ["210x99", "210.0x99mm", "x99mm", "10x99mm", "210x99cm", "a4"] {
        assert!(parse_custom_size(bad).is_none(), "{bad}");
    }
    // 210 × 297 mm is A4's size in page units (to the rounding of the named size).
    let (w, h) = page_dims("210x297mm");
    assert!((w - 794.0).abs() <= 1.0 && (h - 1123.0).abs() <= 1.0, "{w}x{h}");
    assert!(valid_size("a4") && valid_size("100x100mm") && !valid_size("1x1mm"));
    // A3 (297 × 420 mm) matches its custom-size equivalent, in both orientations.
    let (w, h) = page_dims("297x420mm");
    assert_eq!(page_dims("a3"), (w, h));
    assert_eq!(page_dims("a3-landscape"), (h, w));
    assert!(valid_size("a3") && valid_size("a3-landscape"));

    let mut p = CrdtPage::new("p", 1);
    p.set_size("250x120mm");
    assert_eq!(p.size(), "250x120mm");
    p.set_size("20x20mm");
    assert_eq!(p.size(), "250x120mm", "out of range is ignored");
    let q = CrdtPage::load(&[&p.snapshot()], 2).unwrap();
    assert_eq!((q.size(), page_dims(q.size())), ("250x120mm", (945.0, 454.0)));
}

#[test]
fn scale_and_rotate_keep_ink_and_are_one_undo_step() {
    // P1-15: a similarity changes the stroke's frame, never its stored ink (ADR-0003).
    let mut p = CrdtPage::new("p", 1);
    p.apply(&Op::add(
        p.page(),
        vec![stroke("s", &[(0.0, 0.0), (50.0, 0.0), (100.0, 10.0)]), text("t", "hi")],
    ));
    let before = raw_ink(&p, "s");
    let t = crate::Similarity {
        cx: 50.0,
        cy: 0.0,
        scale: 1.5,
        angle: 0.7,
        dx: 3.0,
        dy: -4.0,
    };
    let after: Vec<Item> = p.page().items.iter().map(|it| it.transformed(&t)).collect();
    let want = after.clone();
    assert!(p.apply(&Op::update(p.page(), after)));
    assert_eq!(raw_ink(&p, "s"), before);
    let Content::Stroke(st) = &p.page().items[0].content else {
        unreachable!()
    };
    let Content::Stroke(w) = &want[0].content else {
        unreachable!()
    };
    for (a, b) in st.points.iter().zip(&w.points) {
        assert!((a.x - b.x).abs() < 1e-6 && (a.y - b.y).abs() < 1e-6, "{a:?} vs {b:?}");
    }
    assert_eq!(st.width, 4.5);
    let Content::Text { size, .. } = &p.page().items[1].content else {
        unreachable!()
    };
    assert_eq!(*size, 24.0);
    // Reloads and syncs the same.
    let q = CrdtPage::load(&[&p.snapshot()], 2).unwrap();
    assert_eq!(q.page(), p.page());
    // A later move composes with the rotation.
    let st = st.clone();
    let moved = p.page().items[0].translated(10.0, 0.0);
    p.apply(&Op::update(p.page(), vec![moved]));
    let Content::Stroke(st2) = &p.page().items[0].content else {
        unreachable!()
    };
    assert!((st2.points[1].x - st.points[1].x - 10.0).abs() < 1e-6);
    assert!(p.undo() && p.undo());
    let Content::Stroke(orig) = &p.page().items[0].content else {
        unreachable!()
    };
    assert_eq!(orig.points[2], Point::new(100.0, 10.0, 0.5));
    assert_eq!(orig.frame, IDENTITY);
}

#[test]
fn pencil_brush_and_tilt_round_trip() {
    let mut p = CrdtPage::new("p", 1);
    let mut s = stroke("s", &[(0.0, 0.0), (10.0, 0.0)]);
    if let Content::Stroke(st) = &mut s.content {
        st.tool = Tool::Brush;
        st.points[1].t = 0.9;
    }
    let mut s2 = stroke("q", &[(0.0, 5.0)]);
    if let Content::Stroke(st) = &mut s2.content {
        st.tool = Tool::Pencil;
    }
    p.apply(&Op::add(p.page(), vec![s, s2]));
    let q = CrdtPage::load(&[&p.snapshot()], 2).unwrap();
    let Content::Stroke(st) = &q.page().items[0].content else {
        unreachable!()
    };
    assert_eq!(st.tool, Tool::Brush);
    assert!((st.points[1].t - 0.9).abs() < 1e-3);
    let Content::Stroke(st) = &q.page().items[1].content else {
        unreachable!()
    };
    assert_eq!(st.tool, Tool::Pencil);
}

#[test]
fn partial_erase_batch_tombstones_the_original() {
    // P1-11: the original stroke goes to the trash untouched; the pieces are new strokes.
    let mut p = CrdtPage::new("p", 1);
    p.apply(&Op::add(
        p.page(),
        vec![
            stroke("under", &[(0.0, 50.0)]),
            stroke("s", &[(0.0, 0.0), (100.0, 0.0)]),
            stroke("over", &[(0.0, 60.0)]),
        ],
    ));
    let before = raw_ink(&p, "s");
    let rm = Op::remove(p.page(), &["s"]);
    let add = Op::Add(vec![
        (1, stroke("s.1", &[(0.0, 0.0), (40.0, 0.0)])),
        (2, stroke("s.2", &[(60.0, 0.0), (100.0, 0.0)])),
    ]);
    assert!(p.apply(&Op::Batch(vec![rm, add])));
    assert_eq!(
        ids(&p),
        ["under", "s.1", "s.2", "over"],
        "pieces keep the stroke's place"
    );
    assert_eq!(raw_ink(&p, "s"), before);
    assert_eq!(p.trash().iter().map(|i| i.id.as_str()).collect::<Vec<_>>(), ["s"]);
    assert!(p.undo());
    assert_eq!(ids(&p), ["under", "s", "over"], "one undo step");
    assert!(p.redo());
    assert_eq!(ids(&p).len(), 4);
}

#[test]
fn groups_are_stored_synced_and_undoable() {
    let mut a = CrdtPage::new("p", 1);
    a.apply(&Op::add(
        a.page(),
        vec![
            stroke("x", &[(0.0, 0.0)]),
            stroke("y", &[(1.0, 0.0)]),
            stroke("z", &[(2.0, 0.0)]),
        ],
    ));
    let mut b = CrdtPage::from_snapshot(&a.snapshot(), 2).unwrap();
    assert!(a.set_group(&["x", "y"], Some("g1")));
    assert!(!a.set_group(&["x", "y"], Some("g1")), "no change");
    assert_eq!(a.page().with_groups(&["x".into()]), ["x", "y"]);
    sync(&mut a, &mut b);
    assert_eq!(b.page().groups, a.page().groups);
    assert!(a.set_group(&["x", "y"], None));
    assert!(a.page().groups.is_empty());
    assert!(a.undo());
    assert_eq!(a.page().groups.len(), 2);
    // Deleted items leave the view's groups.
    a.apply(&Op::remove(a.page(), &["x"]));
    assert_eq!(a.page().groups.keys().collect::<Vec<_>>(), ["y"]);
}

#[test]
fn rich_text_is_crdt_text_and_merges_concurrent_edits() {
    use crate::TextSpan;
    let span = |start, end| TextSpan {
        start,
        end,
        ..Default::default()
    };
    let mut a = CrdtPage::new("p", 1);
    let mut t = text("t", "Hello world");
    if let Content::Text { spans, .. } = &mut t.content {
        spans.push(TextSpan {
            bold: true,
            ..span(0, 5)
        });
    }
    a.apply(&Op::add(a.page(), vec![t]));
    let mut b = CrdtPage::from_snapshot(&a.snapshot(), 2).unwrap();
    assert_eq!(b.page(), a.page());
    let edit = |p: &mut CrdtPage, s: &str, spans: Vec<TextSpan>| {
        let mut it = p.page().items[0].clone();
        if let Content::Text { text, spans: sp, .. } = &mut it.content {
            *text = s.into();
            *sp = spans;
        }
        p.apply(&Op::update(p.page(), vec![it]));
    };
    // Concurrent: A appends, B inserts at the start and colours "world".
    edit(
        &mut a,
        "Hello world!",
        vec![TextSpan {
            bold: true,
            ..span(0, 5)
        }],
    );
    edit(
        &mut b,
        "Oh, Hello world",
        vec![
            TextSpan {
                bold: true,
                ..span(4, 9)
            },
            TextSpan {
                color: Some(0xff0000),
                ..span(10, 15)
            },
        ],
    );
    sync(&mut a, &mut b);
    assert_eq!(a.page(), b.page());
    let Content::Text { text, spans, .. } = &a.page().items[0].content else {
        unreachable!()
    };
    assert_eq!(text, "Oh, Hello world!", "both edits kept");
    assert!(spans.iter().any(|s| s.bold && (s.start, s.end) == (4, 9)), "{spans:?}");
    assert!(
        spans.iter().any(|s| s.color == Some(0xff0000) && s.start == 10),
        "{spans:?}"
    );
}

#[test]
fn plain_text_blocks_from_older_versions_still_load() {
    // A block written before rich text: `json` only, no `rt`.
    let doc = LoroDoc::new();
    doc.set_peer_id(9).unwrap();
    doc.get_map(META).insert("id", "old").unwrap();
    let m = doc.get_map(OBJECTS).insert_container("t", LoroMap::new()).unwrap();
    m.insert("t", "block").unwrap();
    m.insert(
        "json",
        r#"{"type":"text","rect":{"x":0,"y":0,"w":10,"h":10},"text":"ancien","size":12,"color":0}"#,
    )
    .unwrap();
    m.insert("deleted", false).unwrap();
    doc.get_movable_list(ORDER).push("t").unwrap();
    doc.commit();
    let mut p = CrdtPage::load(&[&doc.export(ExportMode::Snapshot).unwrap()], 3).unwrap();
    let Content::Text { text, spans, .. } = &p.page().items[0].content else {
        unreachable!()
    };
    assert_eq!((text.as_str(), spans.len()), ("ancien", 0));
    // Editing it upgrades it to rich text.
    let mut it = p.page().items[0].clone();
    if let Content::Text { spans, .. } = &mut it.content {
        spans.push(crate::TextSpan {
            start: 0,
            end: 6,
            italic: true,
            ..Default::default()
        });
    }
    p.apply(&Op::update(p.page(), vec![it]));
    let Content::Text { spans, .. } = &p.page().items[0].content else {
        unreachable!()
    };
    assert!(spans[0].italic);
}

#[test]
fn layers_are_stored_synced_and_undoable() {
    let mut a = CrdtPage::new("p", 1);
    assert_eq!(
        a.page().layers,
        vec![Layer::base()],
        "a new page has the base layer only"
    );
    a.apply(&Op::add(
        a.page(),
        vec![stroke("x", &[(0.0, 0.0), (5.0, 5.0)]), text("y", "t")],
    ));
    assert!(a.add_layer("l1", "Notes"));
    assert!(!a.add_layer("l1", "again"), "ids are unique");
    assert!(!a.add_layer("base", "no"), "the base layer exists");
    assert_eq!(
        a.page().layers.iter().map(|l| l.id.as_str()).collect::<Vec<_>>(),
        ["base", "l1"]
    );
    assert!(a.assign_layer(&["y"], "l1"));
    assert!(!a.assign_layer(&["y"], "l1"), "no change");
    assert!(!a.assign_layer(&["y"], "nope"), "unknown layer");
    assert_eq!(a.page().layer_of("y").id, "l1");
    assert_eq!(a.page().layer_of("x").id, BASE_LAYER);

    // hide and lock
    assert!(a.set_layer_visible("l1", false));
    assert!(a.page().is_hidden("y") && !a.page().is_hidden("x"));
    assert_eq!(a.page().drawing_order().len(), 1);
    assert!(a.set_layer_visible("l1", true));
    assert!(a.set_layer_locked("l1", true));
    assert!(a.page().is_locked("y") && !a.page().is_editable("y") && a.page().is_editable("x"));
    assert_eq!(a.page().drawing_order().len(), 2, "locked items are still drawn");
    assert!(!a.set_layer_locked("l1", true), "no change");

    // sync to a second replica
    let mut b = CrdtPage::new("p", 2);
    sync(&mut a, &mut b);
    assert_eq!(a.page(), b.page());
    assert_eq!(b.page().layer_of("y").id, "l1");

    // layer order: the new layer is on top, moving swaps places
    assert!(a.move_layer("l1", false));
    assert_eq!(a.page().layers[0].id, "l1");
    assert_eq!(a.page().drawing_order()[0].id, "y", "items follow their layer's place");
    assert!(!a.move_layer("l1", false), "already at the bottom");
    assert!(a.move_layer("l1", true));

    // undo steps
    assert!(a.undo()); // move up
    assert!(a.undo()); // move down
    assert_eq!(a.page().layers[1].id, "l1");
    assert!(a.undo()); // lock
    assert!(!a.page().is_locked("y"));

    // deleting a layer keeps its items, on the base layer
    assert!(a.delete_layer("l1"));
    assert!(!a.delete_layer("base"));
    assert_eq!(a.page().layers, vec![Layer::base()]);
    assert_eq!(a.page().items.len(), 2);
    assert_eq!(a.page().layer_of("y").id, BASE_LAYER);
    assert!(a.undo());
    assert_eq!(a.page().layer_of("y").id, "l1", "undo restores the layer and its items");
}

#[test]
fn new_objects_go_to_the_active_layer() {
    let mut p = CrdtPage::new("p", 1);
    p.add_layer("l1", "Layer 2");
    p.set_active_layer(Some("l1"));
    assert_eq!(p.active_layer(), "l1");
    p.apply(&Op::add(p.page(), vec![stroke("a", &[(0.0, 0.0), (5.0, 5.0)])]));
    assert_eq!(p.page().layer_of("a").id, "l1");
    // a hidden or locked active layer falls back to the base layer
    p.set_layer_locked("l1", true);
    assert_eq!(p.active_layer(), BASE_LAYER);
    p.apply(&Op::add(p.page(), vec![stroke("b", &[(0.0, 0.0), (5.0, 5.0)])]));
    assert_eq!(p.page().layer_of("b").id, BASE_LAYER);
    p.set_layer_locked("l1", false);
    // adding and drawing is one undo step, including the layer
    p.apply(&Op::add(p.page(), vec![stroke("c", &[(0.0, 0.0), (5.0, 5.0)])]));
    assert!(p.undo());
    assert!(!ids(&p).contains(&"c"));
    assert!(!p.page().layer_of.contains_key("c"), "no stale layer entry in the view");
    assert!(p.redo());
    assert_eq!(p.page().layer_of("c").id, "l1");
    // deleting the active layer resets it
    p.delete_layer("l1");
    assert_eq!(p.active_layer(), BASE_LAYER);
}

#[test]
fn layer_state_survives_snapshot_and_json() {
    let mut p = CrdtPage::new("p", 1);
    p.apply(&Op::add(p.page(), vec![stroke("a", &[(0.0, 0.0), (5.0, 5.0)])]));
    let plain = serde_json::to_value(p.page()).unwrap();
    assert!(
        plain.get("layers").is_none() && plain.get("layer_of").is_none(),
        "unchanged format for plain pages"
    );
    p.add_layer("l1", "Grid");
    p.assign_layer(&["a"], "l1");
    p.set_layer_visible("l1", false);
    p.rename_layer(BASE_LAYER, "Paper");
    let q = CrdtPage::from_snapshot(&p.snapshot(), 2).unwrap();
    assert_eq!(q.page(), p.page());
    let json = serde_json::to_string(p.page()).unwrap();
    let back: Page = serde_json::from_str(&json).unwrap();
    assert_eq!(&back, p.page());
    assert_eq!(back.layers[0].name, "Paper");
    assert!(!back.layers[1].visible);
    let migrated = CrdtPage::from_page(&back, 3);
    assert_eq!(migrated.page().layers, back.layers);
    assert_eq!(migrated.page().layer_of, back.layer_of);
}

#[test]
fn concurrent_layer_edits_converge() {
    let mut a = CrdtPage::new("p", 1);
    a.apply(&Op::add(a.page(), vec![stroke("a", &[(0.0, 0.0), (5.0, 5.0)])]));
    a.add_layer("l1", "One");
    let mut b = CrdtPage::new("p", 2);
    sync(&mut a, &mut b);
    a.set_layer_visible("l1", false);
    b.rename_layer("l1", "Uno");
    b.add_layer("l2", "Two");
    a.add_layer("l3", "Three");
    sync(&mut a, &mut b);
    assert_eq!(a.page(), b.page());
    let l1 = a.page().layer_by_id("l1");
    assert!(
        !l1.visible && l1.name == "Uno",
        "edits of different fields both survive"
    );
    assert_eq!(a.page().layers.len(), 4);
}

/// A mark key an older build does not know (a rich-text `line` mark written by a newer one) must
/// load and read without error in that older build, and leave the text alone.
#[test]
fn unknown_text_mark_loads_in_an_older_build() {
    use loro::{ExpandType, LoroDoc, StyleConfig, StyleConfigMap};
    let newer = LoroDoc::new();
    let mut styles = StyleConfigMap::new();
    for k in ["bold", "line"] {
        styles.insert(k.into(), StyleConfig::new().expand(ExpandType::After));
    }
    newer.config_text_style(styles);
    let t = newer.get_text("t");
    t.insert(0, "Bonjour le monde").unwrap();
    t.mark(0..7, "bold", true).unwrap();
    t.mark(0..16, "line", 320i64).unwrap();
    newer.commit();
    let bytes = newer.export(loro::ExportMode::Snapshot).unwrap();

    let older = LoroDoc::new();
    let mut styles = StyleConfigMap::new();
    styles.insert("bold".into(), StyleConfig::new().expand(ExpandType::After));
    older.config_text_style(styles);
    older.import(&bytes).unwrap();
    let t = older.get_text("t");
    assert_eq!(t.to_string(), "Bonjour le monde");
    let _ = t.to_delta();
    // The older build edits and marks on: nothing breaks.
    t.insert(7, "!").unwrap();
    t.mark(0..7, "bold", true).unwrap();
    older.commit();
    assert_eq!(t.to_string(), "Bonjour! le monde");
}
