use super::testgen::{corpus, generate, FontKind, Spec};
use super::*;

fn texts(words: &[Word]) -> Vec<String> {
    words.iter().map(|w| w.text.clone()).collect()
}

/// P1-24: every generated document opens, has the right pages and sizes, and every page
/// yields exactly the expected words with boxes inside the page.
#[test]
fn generated_corpus_opens_and_yields_its_text() {
    let specs = corpus();
    assert!(specs.len() >= 200);
    let mut failures = vec![];
    for spec in &specs {
        let bytes = generate(spec);
        let pdf = match PdfDoc::load(&bytes) {
            Ok(p) => p,
            Err(e) => {
                failures.push(format!("{}: {e}", spec.name));
                continue;
            }
        };
        if pdf.page_count() != spec.pages {
            failures.push(format!("{}: {} pages", spec.name, pdf.page_count()));
            continue;
        }
        let info = pdf.page_info(0).unwrap();
        let (w, h) = if spec.rotate % 180 == 90 {
            (spec.size.1, spec.size.0)
        } else {
            spec.size
        };
        if (info.width_pt - w).abs() > 0.5 || (info.height_pt - h).abs() > 0.5 {
            failures.push(format!("{}: size {info:?}", spec.name));
        }
        for k in 0..spec.pages {
            let words = pdf.words(k);
            if texts(&words) != spec.expected_words(k) {
                failures.push(format!("{} p{k}: {:?}", spec.name, texts(&words)));
            }
            for wd in &words {
                let inside = [wd.x0, wd.y0, wd.x1, wd.y1].iter().all(|v| (-0.01..=1.01).contains(v));
                if !inside || wd.x1 <= wd.x0 || wd.y1 <= wd.y0 {
                    failures.push(format!("{} p{k}: box of {:?} {wd:?}", spec.name, wd.text));
                }
            }
        }
    }
    assert!(
        failures.is_empty(),
        "{} failures:\n{}",
        failures.len(),
        failures.join("\n")
    );
}

#[test]
fn word_boxes_follow_rotation() {
    for rotate in [0, 90, 180, 270] {
        let mut spec = Spec::simple("rot", 1);
        spec.rotate = rotate;
        let pdf = PdfDoc::load(&generate(&spec)).unwrap();
        let first = &pdf.words(0)[0];
        assert_eq!(first.text, "Kahie");
        let (cx, cy) = ((first.x0 + first.x1) / 2.0, (first.y0 + first.y1) / 2.0);
        // The text sits near the top-left corner of the unrotated page.
        match rotate {
            0 => assert!(cx < 0.3 && cy < 0.1, "{first:?}"),
            90 => assert!(cx > 0.9 && cy < 0.3, "{first:?}"),
            180 => assert!(cx > 0.7 && cy > 0.9, "{first:?}"),
            _ => assert!(cx < 0.1 && cy > 0.7, "{first:?}"),
        }
    }
}

#[test]
fn word_box_matches_the_drawn_position() {
    let spec = Spec::simple("pos", 1);
    let pdf = PdfDoc::load(&generate(&spec)).unwrap();
    let w = &pdf.words(0)[0];
    // "Kahie" at x = 20 pt, baseline 30 pt below the top, 12 pt Times with 500/1000 widths.
    let (pw, ph) = (595.0f32, 842.0f32);
    assert!((w.x0 * pw - 20.0).abs() < 0.5, "{w:?}");
    assert!((w.x1 * pw - (20.0 + 5.0 * 6.0)).abs() < 0.5, "{w:?}");
    let baseline = 30.0 / ph;
    assert!(w.y0 < baseline && w.y1 > baseline, "{w:?}");
    assert!((w.y1 - w.y0) * ph > 10.0 && (w.y1 - w.y0) * ph < 14.0, "{w:?}");
}

#[test]
fn plain_text_joins_words_and_lines() {
    let pdf = PdfDoc::load(&generate(&Spec::simple("text", 2))).unwrap();
    assert_eq!(pdf.text(1), "Kahie corpus\npage 2\nélève\nhello world");
}

#[test]
fn each_font_kind_decodes_accents() {
    for font in [FontKind::WinAnsi, FontKind::Differences, FontKind::Type0] {
        let mut spec = Spec::simple("font", 1);
        spec.font = font;
        let pdf = PdfDoc::load(&generate(&spec)).unwrap();
        assert!(texts(&pdf.words(0)).contains(&"élève".to_string()), "{font:?}");
    }
}

#[test]
fn large_document_parses_quickly() {
    let pdf_bytes = generate(&Spec::simple("big", 300));
    let t = std::time::Instant::now();
    let pdf = PdfDoc::load(&pdf_bytes).unwrap();
    assert_eq!(pdf.page_count(), 300);
    let _ = pdf.page_info(0).unwrap();
    let _ = pdf.words(0);
    // Debug builds on a CI runner: generous; the release benchmark tracks the real number.
    assert!(t.elapsed().as_secs_f64() < 5.0, "{:?}", t.elapsed());
}

/// Damaged files (truncated, bytes flipped) give an error or fewer words, never a panic.
#[test]
fn damaged_files_never_panic() {
    let good = generate(&Spec::simple("dmg", 3));
    let mut seed = 12345u64;
    for k in 0..200 {
        let mut b = good.clone();
        if k % 2 == 0 {
            b.truncate(b.len() * (k % 97 + 1) / 100);
        } else {
            for _ in 0..8 {
                seed ^= seed << 13;
                seed ^= seed >> 7;
                seed ^= seed << 17;
                let i = (seed % b.len() as u64) as usize;
                b[i] = (seed >> 32) as u8;
            }
        }
        if let Ok(pdf) = PdfDoc::load(&b) {
            for i in 0..pdf.page_count() {
                let _ = pdf.page_info(i);
                let _ = pdf.words(i);
            }
        }
    }
    assert!(PdfDoc::load(b"").is_err());
    assert!(PdfDoc::load(b"%PDF-1.4\n%%EOF").is_err());
}

/// Real-world PDFs (nightly or local): every `*.pdf` under `KAHIE_PDF_CORPUS` must open and
/// its pages must have a size and readable text (or none). Skipped when unset.
#[test]
fn real_world_corpus_from_environment() {
    let Ok(dir) = std::env::var("KAHIE_PDF_CORPUS") else {
        return;
    };
    let mut n = 0;
    let mut failures = vec![];
    for entry in std::fs::read_dir(&dir)
        .expect("KAHIE_PDF_CORPUS is a directory")
        .flatten()
    {
        let p = entry.path();
        if p.extension().is_none_or(|e| !e.eq_ignore_ascii_case("pdf")) {
            continue;
        }
        n += 1;
        let bytes = std::fs::read(&p).unwrap();
        match PdfDoc::load(&bytes) {
            Ok(pdf) => {
                for i in 0..pdf.page_count() {
                    if pdf.page_info(i).is_none_or(|s| s.width_pt < 1.0 || s.height_pt < 1.0) {
                        failures.push(format!("{}: page {i} has no size", p.display()));
                    }
                    let _ = pdf.words(i);
                }
            }
            Err(e) => failures.push(format!("{}: {e}", p.display())),
        }
    }
    println!("{n} PDFs checked, {} failures", failures.len());
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}

// ---------- annotated export: original pages under the app's drawing ----------

mod underlays {
    use super::super::testgen::{corpus, generate, Spec};
    use super::super::underlay::{add_underlays, Underlay, FORM_PREFIX};
    use super::super::*;
    use super::texts;
    use lopdf::{dictionary, Stream};

    /// An overlay like the app's: `n` pages of `w` × `h` points, each with a small square.
    fn overlay(n: usize, w: f64, h: f64) -> Vec<u8> {
        let mut doc = Document::with_version("1.4");
        let pages_id = doc.new_object_id();
        let mut kids = vec![];
        for _ in 0..n {
            let content = doc.add_object(Stream::new(dictionary! {}, b"0 0 1 rg 10 10 20 20 re f\n".to_vec()));
            let page = dictionary! {
                "Type" => "Page", "Parent" => pages_id, "Contents" => content,
                "MediaBox" => vec![0.into(), 0.into(), Object::Real(w as f32), Object::Real(h as f32)],
                "Resources" => dictionary! {},
            };
            kids.push(Object::Reference(doc.add_object(page)));
        }
        doc.objects.insert(
            pages_id,
            Object::Dictionary(dictionary! { "Type" => "Pages", "Count" => n as i64, "Kids" => kids }),
        );
        let catalog = doc.add_object(dictionary! { "Type" => "Catalog", "Pages" => pages_id });
        doc.trailer.set("Root", catalog);
        let mut out = vec![];
        doc.save_to(&mut out).unwrap();
        out
    }

    fn close(a: f32, b: f32) -> bool {
        (a - b).abs() < 2e-3
    }

    /// Every corpus document (sizes, rotations, crop boxes, inherited boxes, fonts, forms,
    /// object streams…) put under a page 1.5 times its size keeps its words, at the same
    /// places on the page, and the drawing's own content stays.
    #[test]
    fn corpus_pages_keep_their_text_and_layout() {
        let mut failures = vec![];
        for spec in corpus() {
            let src = generate(&spec);
            let pdf = PdfDoc::load(&src).unwrap();
            let info = pdf.page_info(0).unwrap();
            let (w, h) = (info.width_pt * 1.5, info.height_pt * 1.5);
            let items: Vec<Underlay> = (0..spec.pages)
                .map(|k| Underlay {
                    out_page: k,
                    source: 0,
                    page: k,
                    rect: [0.0, 0.0, w, h],
                })
                .collect();
            let out = match add_underlays(&overlay(spec.pages, w, h), &[&src], &items) {
                Ok(o) => o,
                Err(e) => {
                    failures.push(format!("{}: {e}", spec.name));
                    continue;
                }
            };
            let done = PdfDoc::load(&out).unwrap();
            assert_eq!(done.page_count(), spec.pages, "{}", spec.name);
            for k in 0..spec.pages {
                let want = pdf.words(k);
                let got = done.words(k);
                if texts(&got) != spec.expected_words(k) {
                    failures.push(format!("{} p{k}: {:?}", spec.name, texts(&got)));
                    continue;
                }
                for (a, b) in want.iter().zip(&got) {
                    if !(close(a.x0, b.x0) && close(a.y0, b.y0) && close(a.x1, b.x1) && close(a.y1, b.y1)) {
                        failures.push(format!("{} p{k} {}: {a:?} → {b:?}", spec.name, a.text));
                        break;
                    }
                }
                let content = String::from_utf8_lossy(&done.doc.get_page_content(done.pages[k])).to_string();
                if !content.contains(&format!("/{FORM_PREFIX}")) || !content.contains("10 10 20 20 re") {
                    failures.push(format!("{} p{k}: content {content:?}", spec.name));
                }
                let under = content.find(FORM_PREFIX).unwrap_or(usize::MAX);
                if under > content.find("re f").unwrap_or(0) {
                    failures.push(format!("{} p{k}: the PDF is not under the drawing", spec.name));
                }
            }
        }
        assert!(
            failures.is_empty(),
            "{} failures:\n{}",
            failures.len(),
            failures.join("\n")
        );
    }

    /// A PDF page smaller than the place it goes in is fitted and centred, like on screen.
    #[test]
    fn fitted_and_centred_in_its_rect() {
        let spec = Spec::simple("a4", 1);
        let src = generate(&spec);
        let pdf = PdfDoc::load(&src).unwrap();
        let (pw, ph) = (600.0, 800.0);
        let rect = [100.0, 50.0, 300.0, 400.0];
        let items = [Underlay {
            out_page: 0,
            source: 0,
            page: 0,
            rect,
        }];
        let done = PdfDoc::load(&add_underlays(&overlay(1, pw, ph), &[&src], &items).unwrap()).unwrap();
        let s = (300.0 / 595.0f64).min(400.0 / 842.0);
        let (left, top) = (
            rect[0] + (rect[2] - 595.0 * s) / 2.0,
            rect[1] + (rect[3] - 842.0 * s) / 2.0,
        );
        for (a, b) in pdf.words(0).iter().zip(done.words(0).iter()) {
            let x = ((left + f64::from(a.x0) * 595.0 * s) / pw) as f32;
            let y = ((top + f64::from(a.y0) * 842.0 * s) / ph) as f32;
            assert!(
                close(x, b.x0) && close(y, b.y0),
                "{}: want ({x}, {y}), got {b:?}",
                a.text
            );
        }
    }

    /// The same PDF page under several pages is copied once; fonts shared by pages too.
    #[test]
    fn shared_pages_and_fonts_are_copied_once() {
        let spec = Spec::simple("three", 3);
        let src = generate(&spec);
        let one = add_underlays(
            &overlay(1, 595.0, 842.0),
            &[&src],
            &[Underlay {
                out_page: 0,
                source: 0,
                page: 0,
                rect: [0.0, 0.0, 595.0, 842.0],
            }],
        )
        .unwrap();
        let items: Vec<Underlay> = (0..6)
            .map(|k| Underlay {
                out_page: k,
                source: 0,
                page: k % 3,
                rect: [0.0, 0.0, 595.0, 842.0],
            })
            .collect();
        let six = add_underlays(&overlay(6, 595.0, 842.0), &[&src], &items).unwrap();
        let done = PdfDoc::load(&six).unwrap();
        for k in 0..6 {
            assert_eq!(texts(&done.words(k)), spec.expected_words(k % 3));
        }
        // 3 forms and one font, not 6 forms and 6 fonts.
        let fonts = done
            .doc
            .objects
            .values()
            .filter(|o| {
                o.as_dict()
                    .ok()
                    .and_then(|d| d.get(b"Type").ok())
                    .and_then(|t| t.as_name().ok())
                    == Some(b"Font")
            })
            .count();
        let forms = done
            .doc
            .objects
            .values()
            .filter(|o| {
                o.as_stream()
                    .ok()
                    .and_then(|s| s.dict.get(b"Subtype").ok())
                    .and_then(|t| t.as_name().ok())
                    == Some(b"Form")
            })
            .count();
        assert_eq!(
            (fonts, forms),
            (1, 3),
            "{} bytes for one page, {} for six",
            one.len(),
            six.len()
        );
    }

    /// A source with a visible annotation (a stamp with its own text) and a hidden one: the
    /// visible appearance is drawn at the annotation's rect, the hidden one is not.
    #[test]
    fn annotation_appearances_are_kept() {
        let mut doc = Document::with_version("1.7");
        let pages_id = doc.new_object_id();
        let font = doc.add_object(dictionary! { "Type" => "Font", "Subtype" => "Type1", "BaseFont" => "Helvetica" });
        let ap = |doc: &mut Document, word: &str| {
            doc.add_object(Stream::new(
                dictionary! {
                    "Type" => "XObject", "Subtype" => "Form",
                    "BBox" => vec![0.into(), 0.into(), 100.into(), 30.into()],
                    "Resources" => dictionary! { "Font" => dictionary! { "F1" => font } },
                },
                format!("BT /F1 12 Tf 5 10 Td ({word}) Tj ET").into_bytes(),
            ))
        };
        let stamp = ap(&mut doc, "Stamp");
        let secret = ap(&mut doc, "Secret");
        let annot = |doc: &mut Document, n: ObjectId, flags: i64, y: i64| {
            doc.add_object(dictionary! {
                "Type" => "Annot", "Subtype" => "Stamp", "F" => flags, "P" => pages_id,
                "Rect" => vec![100.into(), y.into(), 200.into(), (y + 30).into()],
                "AP" => dictionary! { "N" => n },
            })
        };
        let a1 = annot(&mut doc, stamp, 4, 700);
        let a2 = annot(&mut doc, secret, 2, 600);
        let content = doc.add_object(Stream::new(
            dictionary! {},
            b"BT /F1 12 Tf 72 72 Td (Body) Tj ET".to_vec(),
        ));
        let page = doc.add_object(dictionary! {
            "Type" => "Page", "Parent" => pages_id, "Contents" => content,
            "MediaBox" => vec![0.into(), 0.into(), 595.into(), 842.into()],
            "Resources" => dictionary! { "Font" => dictionary! { "F1" => font } },
            "Annots" => vec![a1.into(), a2.into()],
        });
        doc.objects.insert(
            pages_id,
            Object::Dictionary(dictionary! { "Type" => "Pages", "Count" => 1, "Kids" => vec![page.into()] }),
        );
        let catalog = doc.add_object(dictionary! { "Type" => "Catalog", "Pages" => pages_id });
        doc.trailer.set("Root", catalog);
        let mut src = vec![];
        doc.save_to(&mut src).unwrap();

        let out = add_underlays(
            &overlay(1, 595.0, 842.0),
            &[&src],
            &[Underlay {
                out_page: 0,
                source: 0,
                page: 0,
                rect: [0.0, 0.0, 595.0, 842.0],
            }],
        )
        .unwrap();
        let done = PdfDoc::load(&out).unwrap();
        let words = done.words(0);
        assert_eq!(texts(&words), vec!["Body", "Stamp"]);
        let s = &words[1];
        // Rect 100–200 × 700–730 on an A4 page, the text 5 pt in and 10 pt up.
        assert!(close(s.x0, 105.0 / 595.0), "{s:?}");
        assert!(
            s.y1 <= (842.0 - 710.0) / 842.0 + 0.01 && s.y0 >= (842.0 - 730.0) / 842.0 - 0.01,
            "{s:?}"
        );
        // The original page tree is not copied along (the annotation's /P became null).
        assert_eq!(done.page_count(), 1);
    }

    #[test]
    fn bad_input_is_an_error_not_a_panic() {
        let src = generate(&Spec::simple("one", 1));
        let ov = overlay(1, 595.0, 842.0);
        let full = [0.0, 0.0, 595.0, 842.0];
        let item = |out_page, page| Underlay {
            out_page,
            source: 0,
            page,
            rect: full,
        };
        assert!(add_underlays(&ov, &[b"not a pdf"], &[item(0, 0)]).is_err());
        assert!(add_underlays(&ov, &[&src], &[item(1, 0)]).is_err());
        assert!(add_underlays(&ov, &[&src], &[item(0, 5)]).is_err());
        assert!(add_underlays(&ov, &[], &[item(0, 0)]).is_err());
        assert!(add_underlays(b"%PDF-1.4 garbage", &[&src], &[item(0, 0)]).is_err());
        let truncated = &src[..src.len() / 2];
        let _ = add_underlays(&ov, &[truncated], &[item(0, 0)]); // error or best effort, never a panic
                                                                 // No items: the drawing comes back unchanged in content.
        let same = PdfDoc::load(&add_underlays(&ov, &[], &[]).unwrap()).unwrap();
        assert_eq!(same.page_count(), 1);
    }
}
