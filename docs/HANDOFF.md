# Hand-off

**Date:** 2026-12-11 (tablet-readiness work, see §3e; layers and the rest of the drawing aids, see §3d; Phase 2 exit suites, §3c; UI audit, §3b; handwriting addendum, §3a; the rest dates from 2026-11-24) · Branches and PRs: check `git branch -r` and the open PRs, this line is not kept current

This page is for whoever picks up Kahie next, whether a person or an agent session. It covers the current state, what changed in the last session, how to work on the code, and what remains. `docs/STATUS.md` keeps the detailed, item-by-item status. `docs/user-guide.md` describes every feature from the user's side.

## 1. Summary

- **Product:** Kahie is a native Android notebook for teachers and students (Android 12+). It combines handwriting, typed text, maths, plots, dynamic geometry, PDF annotation, and sync through a self-hostable relay with optional end-to-end encryption. The app UI is Kotlin; everything else runs in a Rust core (`core/`) called through UniFFI. The CAS is Giac.
- **Phase 0** (spikes): done on desktop. Device measurements are still pending because no test devices are available.
- **Phase 1** (notebook app): complete except handwriting recognition, which needs a corpus. P1-42 (desktop) was dropped; P1-47 (pilot) needs the owner.
- **Phase 2** (maths layer):
  - Done: E2.3–E2.10, E2.12, E2.13, and the layer panel of E2.11 (§3d).
  - Partly done: E2.11 (the layers are done; hatching, patterns, opacity and arrowheads are not).
  - Not started: E2.1, E2.2.
  - Exit criteria: the curriculum suite passes **300/300** with Giac (no gaps left; run in CI job `cas`), and the 100 constructions with instruments are reproduced (§3c).
- **CI:** all 16 checks green on PR #7 (`09721d6`), including the APK build and the emulator smoke test; `main` (`dca9ced`) has exactly that content.
- **Merged:** everything up to PR #27. **Not merged:** the work of §3d (branch `claude/keen-ride-ob6cbu`) and §3e (branch `claude/upbeat-heisenberg-hw47ly`, which contains §3d; no PR open, by the owner's choice). Start from the §3e branch, or from `main` if it has been merged.
- **Not tested on a real device.** Every UI change has only been compiled and smoke-tested on an emulator.

**2026-12-16, write on a PDF:** branch `claude/pdf-annotate`: library *Import a PDF*, *Insert → PDF pages*, and a PDF export that keeps the original PDF pages under the writing (`nb-pdf/src/underlay.rs`, falls back to pictures on error); see the *Write on a PDF* line in `docs/STATUS.md`.

**2026-12-14, design pass:** branch `claude/kahie-design-pass` (from the page panel branch of PR #31) changes the look of every screen and adds focus mode; see the *Design pass* line in `docs/STATUS.md`. Input handling (PR #30, stylus and finger) was left alone on purpose. When both land, the toolbar files may need a small rebase.

## 2. Branches and merging

| Ref | Content |
|---|---|
| `main` (`dca9ced`) | Everything: PRs #1–#7. **Start here.** |
| `ccr-121ac074-e1jgb6` | Same content as `main` (`main` recorded with `git merge -s ours`, commit after `dca9ced`). Previous sessions' working branch; reuse it or branch from `main`. |
| `insert-image-formats`, `release-signing` | Merged (PRs #6, #4). Safe to delete. |
| `claude/elegant-edison-aile9l` | Planning docs from 2026-11-18; all 29 files are in `main` (PR #1). Safe to delete. |
| `native-core`, `tmp-noop` | Old snapshots; every commit is in `main`. Safe to delete. |

The five stale branches were left in place because deleting them needs the owner's approval.

PR #7 (squash `dca9ced`) brought into `main`:

| Commit on the branch | Change |
|---|---|
| `7e90e8d` | Insert → Image: SVG/SVGZ kept as vector, TIFF decoded by the core, clear message for unsupported formats (PR #6). |
| `845740d` | Search covers the text layer of imported PDF pages (P1-23; search index version 2). |
| `fb1b90c` | Select tool: dragging over PDF text opens a dialog to copy the selected text (P1-23). |
| `0b7bb69` | Infinite canvas: PDF/PNG/SVG/LaTeX exports cropped to the content (P1-19). |
| `8f00138` | Auto-width text boxes (P1-17). `set_rich_text` gained a `width` argument. |
| `6eea2d5` | Shape tidying modes, snapping and instruments (E2.8, E2.9, E2.10). |
| `1bacf67` | Lycée curriculum test suite for `nb-math`, 118 tasks. |
| `09721d6` | This hand-off file. |

**Merging rules (keep them):**
- **Always squash-merge into `main`.** An old commit on the working branch (`a7ad8c9`) contains about 300 MiB of build output, so a plain merge would bring it into `main`. A new branch from `main` does not have this problem.
- **If you keep using `ccr-121ac074-e1jgb6`, record `main` in it after each squash-merge** with `git merge -s ours origin/main`, so later PRs show only new work.
- **Never force-push.** Open or merge PRs only when the owner asks.

## 3. What the last session built (details)

### Drawing aids (E2.8–E2.10)

| Part | Where | Behaviour |
|---|---|---|
| Tidy modes | `nb-ffi/src/tools.rs` (`TidyMode`, `end_stroke_tidy`, `set_shapes_shown`, `shapes_shown`) | **Free:** shapes are tidied only by the hold gesture. **Suggest:** the recognised shape is stored as `Interp { show: false }` and a "Tidy shape" chip appears for 4 s. **Auto:** the shape is shown at once. The raw ink is always kept (ADR-0003), and switching between ink and shape is one undo step. |
| Snapping | `nb_recog::snap` | Shapes snap to key points of other tidied shapes (ends, midpoints, corners, centres). Otherwise they snap to the grid of `grid`/`dots` paper (24 units) or `graph` paper (5 mm). Lines within 6° of a multiple of 15° are turned to that angle. |
| Instruments | `nb_recog::instruments`; state in `State.instrument` (per view, not saved) | **Ruler:** strokes follow its edge, clamped to its length. **Compass:** strokes follow the circle. **Protractor:** strokes become rays at whole degrees; the direction is fixed once the pen is 24 units from the centre. A stroke is guided only if it starts within the capture distance (16 dp). Guided strokes are never re-recognised. Readings use 1 cm = 794/21 page units. |
| Android | `Instruments.kt` (overlay, finger drag/turn/open), `DrawingAidsUi.kt` (menus, chip, selection entries), small hooks in `InkView.kt` | Settings live in the preferences `tidyMode` and `snapping`; the old `autoShapes` preference is migrated. Menu entries: *More → Shapes and snapping* (the wand button in Advanced mode) and *More → Instruments*. Guided strokes bypass the Jetpack Ink wet layer, so the drawn line matches the projected points. |

### Curriculum suite

- **Files:** `core/crates/nb-math/tests/curriculum.rs` with `tests/curriculum/{seconde,premiere,terminale}.json` (100 + 102 + 98 tasks).
- **Run it:** `cargo test -p nb-math --test curriculum -- --nocapture` prints the pass count per file and in total. Result with Giac (`--features giac`, CI job `cas`): **300/300 passed, no known gaps**. Without the CAS: 258 passed and the 42 symbolic tasks are not run.
- **Check kinds:** `eval`, `derivative`, `roots`, `inflections`, `vertical_asymptotes`, `extrema`, `intersections`, `tangent`, `asymptote`, `integral`, `construction`, `constraints`, `sum`, `recurrence`, `threshold`, `cas`. The module documentation in `curriculum.rs` describes the format.
- **Expected values were written from the mathematics, not taken from the engine.** A deliberately wrong expectation was confirmed to fail.
- **Gaps:** a task the engine cannot do yet gets `"gap": "<reason>"`. Such tasks are run and reported but do not fail the test, and the test fails if a gap starts to pass. The four original gaps were closed on 2026-12-02 by engine features: `nb_math::seq` (sequences, explicit or by recurrence uₙ₊₁ = f(uₙ, n), with a second expression variable `Expr::Y`), `circle(<equation>)` in `geo` (any equation that reduces to a(x² + y²) + dx + ey + f = 0), and points in space `A = (x, y, z)` in `geo` (only `midpoint` and `distance`; not drawn).
- **Symbolic tasks (42, check `cas`)** were first run against Giac 1.9 (Ubuntu `libgiac-dev`) on 2026-12-02: all 42 pass, and all 42 fail when every expectation is corrupted, so the comparisons really test something. Run `cargo test -p nb-math --features giac --test curriculum -- --nocapture` with `libgiac-dev` (Fedora: `giac-devel`). With the feature on, the test also fails if any symbolic task is not run.
- **Sequences:** `sum`, `recurrence` and `threshold` use `nb_math::seq::Sequence`. It is in the engine only; no UI shows sequences yet.

### Other changes

- **PDF search hits** have kind `PdfText` and no block id. The search index version was raised to 2, so old caches are rebuilt automatically.
- **Infinite-canvas export area** comes from `Page::extent()`, the content bounds plus a 40-unit margin.
  - Kotlin side: `PageRenderer.exportArea`.
  - Rust side: `docexport.rs` uses the extent width for LaTeX figure widths.
- **Auto-width text boxes:** a box counts as auto-width while its width equals the natural width of its text (within 1.5 px). This uses `RichText.naturalWidth`; there is no stored flag, so the document schema is unchanged.

## 3d. Layers and the rest of the drawing aids (2026-12-11, branch `claude/keen-ride-ob6cbu`)

**Layers (E2.11)**

| Part | Where | Behaviour |
|---|---|---|
| Model | `nb_model::{Layer, BASE_LAYER}`, `Page.layers`, `Page.layer_of`, helpers `is_hidden`/`is_locked`/`is_editable`/`drawing_order` | A page always has the `base` layer; others are listed bottom to top. `layer_of` maps an item to its layer; an unknown id means `base`. |
| CRDT | `nb_model::crdt` (root maps `layers`, `layer_of`; `CrdtPage::add_layer`, `rename_layer`, `set_layer_visible`, `set_layer_locked`, `move_layer`, `delete_layer`, `assign_layer`, `set_active_layer`) | Each layer is a nested map (`n`, `v`, `l`, `p`), so edits to different fields of one layer merge. Every change is one undo step. Deleting a layer moves its items to `base` and nothing is erased. The *active layer* (where new objects go) is per view and not stored; a hidden or locked active layer counts as `base`. New objects (`apply`, `apply_grouped`) get the active layer in the same undo step. |
| FFI | `nb-ffi/src/layers.rs` (`layers`, `add_layer`, `rename_layer`, `set_layer_visible`, `set_layer_locked`, `move_layer`, `delete_layer`, `assign_layer`, `layer_of`, `set_active_layer`, `active_layer`) | `layout()` and the block lists return shown layers only, in layer order; `select_rect`, `select_lasso`, `*_at` hit tests and the eraser skip hidden and locked layers; `content_bounds`/`extent`, snapping targets and the Markdown/LaTeX export ignore hidden layers. `duplicate_items` keeps the layer of the originals. |
| Format | `.kahie` document **0.3.0**: optional page fields `layers` and `layer_of`; schema, spec and example updated | Plain pages write nothing new, so a 0.2 reader reads them as before. |
| Android | `LayersUi.kt` (More → Layers, *Move to layer…* in the selection menu), icons `ic_m_layers`, `ic_eye`, `ic_eye_off`, `ic_lock`, `ic_unlock` | Compiled only. |

Limits: layer order applies to ink (`layout()`); text, maths, plots and attachments are drawn above the ink and images below it, as before. Search still finds text on hidden layers. The web app knows nothing of layers (it ignores the new fields). The active layer is not remembered when another page is opened. Pasting puts objects on the active layer.

**Drawing aids (E2.9–E2.10 finished)**

| Part | Where | Behaviour |
|---|---|---|
| Smart guides and snapping while moving or resizing | `nb_recog::align` (`snap_move`, `snap_scale`, `Targets`, `Guide`), `nb-ffi/src/guides.rs` (`PageDoc.snap_move`, `snap_scale`), `InkView.handleSelect` | The selection's left/centre/right and top/middle/bottom edges and the key points of its tidied shapes snap to the same anchors of the other (shown) objects within 8 dp, else to the paper grid; one dashed guide line per shared position, from the first to the last object involved. Resizing uses the scale about the centre that puts an edge on an anchor, so proportions stay. Rotation still snaps to 15°. Preference `smartGuides` (default on, needs `snapping`), in *More → Shapes and snapping*. |
| Tangent snapping | `nb_recog::snap` (`Circle`, `tangent_from_point`, `tangent_by_shift`, `Snapper::with_tangents`), used by `end_stroke_tidy` | A tidied line within the capture radius of a circle is moved to touch it (the contact must be on the segment, 15 % beyond allowed); a line with an end snapped to a point or grid node, within 6° of a tangent from it, is turned about that end onto the tangent; a tidied circle within the radius of a line is resized to touch it. Only when a shape is tidied, not when objects are moved. |
| Set squares | `nb_recog::instruments::Instrument::SetSquare`, `InstrumentKind::{SquareIsosceles, SquareThirtySixty}`, `Instruments.kt` | The right angle is at (x, y); leg 1 follows the angle, leg 2 is perpendicular (clockwise on screen). The 45° square has equal legs; the 30°–60° one has legs `size` and `size / √3`. A stroke starting within the capture distance of any of the three sides is guided along that side (clamped to it, like a ruler). Reading: cm along the side. |
| Instrument across pages | `keep_instrument_in_view` (FFI), `InstrumentOverlay.encode/decode` + preference `instrument`, `InkView.doc` setter | The instrument is saved in the preferences, shown at the same place on each page and after a restart, and recentred if it would lie off a smaller page. Still not part of the document, not synced. |

Tests added: `nb_model` (layers store, sync, undo, active layer, JSON and snapshot round trips, concurrent edits), `nb-ffi` `layers::tests` and `guides::tests`, `nb_recog` `align`, `snap` (tangents) and `instruments` (set squares, bounds), `nb-ffi` `tools::tests` (tangent through `end_stroke_tidy`, set-square perpendicular and 30°–60° side, instrument kept in view). The 100-construction suite is unchanged and still 100/100; none of its families uses a set square yet.

## 3e. Tablet-readiness (2026-12-11, branch `claude/upbeat-heisenberg-hw47ly`)

Built on `claude/keen-ride-ob6cbu`. Nothing here has run on a device; the emulator smoke test covers the tile cache only on a 2-stroke page.

- **Device test day and problem reports.** `docs/engineering/device-test-day.md` is the one-day checklist. *More → Report a problem* (and a button in Settings) writes `kahie-report-<time>.txt` to `cache/share/` and opens the share sheet (`Diagnostics.kt`). It holds versions, memory, storage, screen, a short list of non-content prefs, timings (`page draw`, `tile build`: mean, p95, max), in-memory event notes, and the crash log (types and frames only, as before). Call `Diagnostics.note/time` only with fixed names, never user text.
- **P0-05 tile cache.** `nb-render`: `InkItem`/`Geom` (pen nibs, tidied shapes), `Scene::push` (shared `Arc` items keep their LOD geometry between scenes), `tile_with` (skip list); level 0 now keeps near-full detail (tolerance 0.02, was 0.25 units), so tiles match the old per-path drawing; golden images were regenerated. `nb-ffi/src/inktiles.rs`: `PageDoc.ink_tile(rect, scale, exclude)`; the scene is rebuilt lazily after `layout()` reports a new drawing order. Android `InkTiles.kt`: 512 px bitmap tiles at the zoom of an "epoch" (new epoch when the zoom has been still for 120 ms), edges snapped to whole pixels, highlighter/pencil (alpha < 1) in a second MULTIPLY bitmap, dirty tiles rebuilt on the UI thread within 8 ms per frame (the first one always), meanwhile covered by stale tiles or by direct path drawing, cap 96 MB. `InkView` uses it from 250 strokes (pref `tileCacheMin`; 0 = always, -1 = never; debug builds take `--ei tileCacheMin 0` on launch, used by the smoke test). Strokes being erased or moved are excluded from tiles and drawn as before. Desktop figures (release): 3 000 strokes, first tile 4.9 ms, next 0.3 ms, after one new stroke 2.3 ms. Known approximations: ink is placed to the nearest whole pixel (up to 0.5 px from the wet stroke); highlighter strokes blend with the paper but not with each other; builds are synchronous.
- **PDF text.** *More → Select PDF text* (PDF pages only): one-finger or pen drag selects words in reading order (`PageDoc.pdf_select`, `pdf::select_span`), highlighted blue; on release the text opens in the copy dialog. Any tool choice stops it. Search already indexed PDF text (P1-23); hits now point at the matching line, not the whole page (`Block.lines`, `pdf::layer_lines`; index version 3). Scanned PDFs without a text layer are still not searchable (no OCR).
- **PDFs over 15 MB sync.** The relay is unchanged (16 MiB cap, `nb_relay::MAX_MESSAGE`). Clients split any update over 8 MiB into parts `KHP1 ‖ id ‖ index ‖ total ‖ bytes` (`nb-ffi/src/parts.rs`, `nb_store::access::PART_MAGIC`), upload them one at a time (each acked), and reassemble. With E2E the sealed update is split. The saved cursor stays before an unfinished update, so a dropped connection re-sends its parts. Client compaction of encrypted logs is skipped when the snapshot does not fit in one message. New relays do not compact logs holding parts; old relays fail the import and keep the log, so both work. Tested with a 20 MB asset, plain and sealed, a second device, later edits and a late joiner. Not tested: a connection dropped half-way, a real network, very large PDFs (limit 512 MiB per update) and the memory use of a 100 MB PDF on the tablet.
- **CI.** The `deny` job was failing on the base branch for RUSTSEC-2026-0649/0650/0659 (serde_json 1.0.154); `Cargo.lock` now has 1.0.157.

## 3a. Handwriting recognition (2026-12-01, PR #16)

Free, offline, **experimental** recognition of handwritten maths, in `core/crates/nb-recog`:

| Part | Where | Notes |
|---|---|---|
| Glyph CNN | `glyph.rs`, `models/glyph-v1.f16.json` | 39 symbols; trained only on synthetic strokes and OFL-font skeletons (`models/MODEL.md`, `models/fonts-manifest.tsv`). 89.2 % on held-out fonts. |
| Grouping | `segment.rs` | `group()` ported from Mikajy; `split_fractions()` is new (bar + numerator + denominator before grouping). |
| Structure | `structure.rs` | `assign_sup`, `word_fix` ported; fractions, roots (`sqrt`), `x` versus `*`, linear writer are new. Output is what `nb_math::parse` reads. |
| Pipeline and traits | `hwr.rs` | `ClassicMath` implements `MathHwr`; `TextHwr` is defined, not implemented. |
| FFI | `nb-ffi/src/hwr.rs`, `PageDoc::selection_strokes` | `load_math_model`, `read_math` (linear text, LaTeX, validity, score). |
| Android | `HandwritingMaths.kt`, `EditingUi.recogniseMath`, `MainActivity.replaceInkWithMath` | Select ink, then "Recognise as maths": pick a reading, the ink becomes a maths block. The model is an asset taken from `models/`. **Never run on a device or emulator**: only compiled in CI. The Malagasy strings are my own draft. |

Measured on 40 synthetic expressions with unseen fonts: 3 exact, character error rate 44.8 % (floors in `tests/expr_e2e.rs`). Per-glyph accuracy is the limit; cursive words (`sin`, `log`: Mikajy's `segmentStroke` is not ported), the variable `x`, and multi-term fractions are weak. Tune on a development set (`tools/make_expr_fixtures.py ... <count> <seed>` with another seed, run with `KAHIE_EXPR_FIXTURES=<file>`), not on the committed test set. Do not present it as finished.

Licence: the code was ported from Mikajy with the copyright holder's agreement to use it under GPL-3.0-or-later (nothing to change in the Mikajy repository, per the owner). Its `seq1-research.json` (MathWriting) and `model4.f16.json` (training data unconfirmed) were *not* used.

## 3b. UI and UX audit (2026-12-01)

| Area | Change |
|---|---|
| Android: pen state | Tool, pen and highlighter colours and exact widths are saved on pause and restored (`EditingUi.restore` / `rememberPen`). Before, every restart, language or theme change, or toolbar setting (all `recreate()`) reset to a black medium pen. |
| Android: widths | The bar's thin/medium/thick are presets 1–3 of `EditingUi.widths` (one width system instead of two), saved, and the one in use is ringed. |
| Android: Advanced bar | Icons instead of text labels, grouped: draw · colours · widths, *Style…* · history · text, maths, plot, insert · shapes, instruments · paper, pages, notebooks, search · fit, *More*. Text, maths and plot show as selected tools. *Clear page* left the bar for *More* (both modes); *Lasso*, *Selection* and *Tools* are in *More*. |
| Android: selection | A floating bar (duplicate, delete, more) while something is selected (`Toolbar.selectionBar`, `InkView.selectionOnScreen`). |
| Android: dialogs | *Clear page* asks with a real sentence and a *Clear page* button, and does nothing on an empty page. *Pages → More* is grouped (page, place, share, history, delete last) and built from label/action pairs. The *Tools* dialog uses theme colours (its width dots were invisible in dark mode). |
| Web | *More* menu shortened (paper and size in one dialog, no duplicates of bar buttons), eraser erases ink only, plot lines checked while typing, `Ctrl+Enter` confirms maths/plot, plot edge labels no longer cut, readable toasts, accessible names. `npm test` in `app/web`. |

Only compiled (`kt-check.sh`) and, for the web, checked in headless Chromium: test the Android changes on a device.

## 3c. Phase 2 exit suites (2026-12-02)

| Suite | Command | Result |
|---|---|---|
| Curriculum (300 lycée tasks) | `cargo test -p nb-math --features giac --test curriculum -- --nocapture` (needs `libgiac-dev`) | 300/300; CI job `cas` in `ci.yml` |
| Constructions with instruments (100) | `cargo test -p nb-ffi --test constructions -- --nocapture` | 100/100; part of the normal `core` job |

The construction suite (`core/crates/nb-ffi/tests/constructions.rs`) drives a `PageDoc` through its public API, like the app: it places the ruler, compass or protractor (`set_instrument`), draws a wobbly hand stroke that starts on it, checks the stroke was guided, and reads the stored ink back (`fresh_strokes`, `selection_strokes`). Lines are fitted to ruler and protractor ink. Compass ink must lie on the circle the compass was set to, and its drawn range is taken from the ink. Every later step uses intersections found on that ink, and an intersection counts only if it lies on what was drawn.

Ten families × ten seeded configurations: perpendicular bisector, foot of a perpendicular, angle bisector, parallel through a point (compass parallelogram), equilateral triangle, circumcentre + circumcircle, incentre, centroid (third median checked through it), tangents from an external point (Thales circle), triangle from a side in cm and two angles (ruler reading + protractor). Expected results are closed-form formulas, not the drawing. Tolerances: 0.25 page units (≈ 0.07 mm) and 0.02°; single strokes may be off by 0.1 unit, because stored ink is rounded to 1/16 unit. Checked by sabotage: a 0.1 % compass-radius error in `nb_recog::instruments` fails 90 of 100, and a 0.3-unit error in one expected formula fails exactly that family.

`nb-ffi` now re-exports `InstrumentKind`, `InstrumentSpec` and `TidyMode` (already in the UniFFI API) so integration tests can use them.

## 4. How to work on it

| Task | Command / place |
|---|---|
| Core checks (run before every push) | in `core/`: `cargo fmt`, `cargo clippy --workspace --all-targets --locked -- -D warnings`, `cargo test --workspace --locked` |
| Kotlin compile check without the Android SDK | `app/android/ci/kt-check.sh <cache-dir>`: about 1 min after a one-time 270 MB download; also validates the resource XML |
| Accessibility check | `python3 app/android/ci/a11y-check.py` (also runs in `ci`) |
| APK plus emulator smoke test | `.github/workflows/android.yml`, about 17 min. **Each push touching `core/**` or `app/android/**` cancels the running build, so batch pushes.** Pushes that only touch docs do not trigger it. |
| CAS libraries | `.github/workflows/giac-android.yml` publishes `giac-libs-<target>`. `android` downloads the latest successful run. |
| Smoke-test failures | `app/android/ci/smoke.sh` prints a step trail, crash lines and Android's exit reason. The job-log API returns only the last ~100 lines. |
| Installable APK | The `kahie-release-apk` artifact of the latest `android` run, signed with a stable test key (PR #4), so updates install over each other. Latest: https://github.com/Heritiana-Ankatso/Kahie/actions/runs/45315099107 |

Conventions:
- `docs/engineering/conventions.md`
- ADRs in `docs/adr/`. Notable: ADR-0003, immutable ink with interpretations.
- Open decisions in `docs/decisions-open.md`.
- UI strings exist in three languages: `values`, `values-fr`, `values-mg`. **Every new string needs all three.** No bare apostrophes (use `’` or `\'`).

## 5. What remains

### Needs the owner

- **Optional clean-up:** delete the five stale branches listed in §2.

- **Real-device testing.** Check in particular: instruments (dragging, turning, guided strokes, **set squares**, the instrument after a page change and a restart), the tidy chip, **alignment guides and snapping while moving and resizing**, **the layers dialog** (hide, lock, order, new writing on the chosen layer, *Move to layer…*), auto-width text, PDF text selection (§3e), the tile cache on a long page (pen latency, pan/zoom smoothness, stroke edges at tile borders, highlighter over a PDF), a PDF over 15 MB syncing between two devices, and exports of the infinite canvas.
- **Native-speaker review of the Malagasy UI** (`values-mg/`). All of it is a draft, including the 13 strings added on 2026-11-24 under "Drawing aids" and the 21 added on 2026-12-11 for layers and set squares (my own draft: *Sosona* for layer and *Fandrafetana* for set square are guesses).
- Devices for the Phase 0 measurements (P0-02/03/04/08, P0-15); the handwriting corpus (P0-06/16, D2); the trademark check (D10); the pilot (P1-47).
- **Scheduled tasks:** a cloud session created by the agent cannot push to this repository, so the 15:00 task of 2026-11-23 failed. To run unattended work, create the scheduled task from claude.ai with this repository selected, so it can push.

### Next engineering steps, in order

1. (Done 2026-12-02: symbolic tasks run with Giac in CI; 100-construction suite, §3c; the four curriculum gaps closed, 300/300.) Possible follow-ups: show sequences in the UI (`nb_math::seq`), and real space geometry (lines, planes, a 3D view) beyond midpoint and distance.
3. (Done 2026-12-11, §3d: smart guides, snapping while moving or resizing, tangent snapping, set squares, instrument kept across pages.) Possible follow-ups: guides while moving text boxes with the text tool; a set-square family in the construction suite; instrument templates.
4. **E2.11 rest** (hatching, patterns, opacity, arrowheads; layers are done, §3d), **E2.1 maths editor, E2.2 typesetting** (Typst + MiTeX spike done in P0-09).
5. (Done 2026-12-11, §3e, untested on a device.) Next: read the `page draw` / `tile build` timings from the device test; move tile builds to a background thread if `page draw` p95 is above 16 ms; tune `tileCacheMin`.
6. **Handwriting recognition**: improve the maths pipeline (context rules from Mikajy `ctxfix`, cursive cuts `segmentStroke`, a stroke-sequence model trained on free data); text FR/EN/MG once the corpus exists (`docs/spikes/p1-29-text-hwr-free.md`).

### Known limitations

- Images live in the page CRDT. PDFs live in the notebook's asset page (one Loro value, synced in parts above 8 MiB); a PDF of 100 MB or more would still be heavy in memory.
- Horizontal page mode shows one page at a time.
- The instrument is saved in the app preferences (one per device), not in the document, and is not synced; this is intentional.
- Snapping when a shape is tidied (grid, points, angles, tangents) applies to tidied shapes only. Smart guides apply to any selection.
- Layers: see the limits in §3d.
