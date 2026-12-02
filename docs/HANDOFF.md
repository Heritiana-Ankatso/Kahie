# Hand-off

**Date:** 2026-12-02 (Phase 2 exit suites, see §3c; UI audit, §3b; handwriting addendum, §3a; the rest dates from 2026-11-24) · Branches and PRs: check `git branch -r` and the open PRs, this line is not kept current

This page is for whoever picks up Kahie next, whether a person or an agent session. It covers the current state, what changed in the last session, how to work on the code, and what remains. `docs/STATUS.md` keeps the detailed, item-by-item status. `docs/user-guide.md` describes every feature from the user's side.

## 1. Summary

- **Product:** Kahie is a native Android notebook for teachers and students (Android 12+). It combines handwriting, typed text, maths, plots, dynamic geometry, PDF annotation, and sync through a self-hostable relay with optional end-to-end encryption. The app UI is Kotlin; everything else runs in a Rust core (`core/`) called through UniFFI. The CAS is Giac.
- **Phase 0** (spikes): done on desktop. Device measurements are still pending because no test devices are available.
- **Phase 1** (notebook app): complete except handwriting recognition, which needs a corpus. P1-42 (desktop) was dropped; P1-47 (pilot) needs the owner.
- **Phase 2** (maths layer):
  - Done: E2.3–E2.7, E2.12, E2.13.
  - Partly done: E2.8–E2.11.
  - Not started: E2.1, E2.2, layers.
  - Exit criteria: the curriculum suite passes **300/300** with Giac (no gaps left; run in CI job `cas`), and the 100 constructions with instruments are reproduced (§3c).
- **CI:** all 16 checks green on PR #7 (`09721d6`), including the APK build and the emulator smoke test; `main` (`dca9ced`) has exactly that content.
- **Everything is merged:** no open PRs, no unmerged work on any branch (§2). Start new work from `main`.
- **Not tested on a real device.** Every UI change has only been compiled and smoke-tested on an emulator.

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

- **Real-device testing.** Check in particular: instruments (dragging, turning, guided strokes), the tidy chip, auto-width text, PDF text selection, and exports of the infinite canvas.
- **Native-speaker review of the Malagasy UI** (`values-mg/`). All of it is a draft, including the 13 strings added on 2026-11-24 under "Drawing aids".
- Devices for the Phase 0 measurements (P0-02/03/04/08, P0-15); the handwriting corpus (P0-06/16, D2); the trademark check (D10); the pilot (P1-47).
- **Scheduled tasks:** a cloud session created by the agent cannot push to this repository, so the 15:00 task of 2026-11-23 failed. To run unattended work, create the scheduled task from claude.ai with this repository selected, so it can push.

### Next engineering steps, in order

1. (Done 2026-12-02: symbolic tasks run with Giac in CI; 100-construction suite, §3c; the four curriculum gaps closed, 300/300.) Possible follow-ups: show sequences in the UI (`nb_math::seq`), and real space geometry (lines, planes, a 3D view) beyond midpoint and distance.
3. **Finish E2.9–E2.10:**
   - smart guides (alignment lines while moving)
   - snapping while moving or resizing objects
   - tangent snapping
   - set squares
   - showing the instrument's position persistently across pages (today it is per view)
4. **E2.11 layers, E2.1 maths editor, E2.2 typesetting** (Typst + MiTeX spike done in P0-09).
5. **P0-05:** Android tile cache from `nb-render` display lists. Justify it with device frame rates first.
6. **Handwriting recognition**: improve the maths pipeline (context rules from Mikajy `ctxfix`, cursive cuts `segmentStroke`, a stroke-sequence model trained on free data); text FR/EN/MG once the corpus exists (`docs/spikes/p1-29-text-hwr-free.md`).

### Known limitations

- Images and PDF backgrounds live in the page CRDT. This is fine for worksheets, but large PDFs will need a separate asset store.
- Horizontal page mode shows one page at a time.
- The instrument is not saved and is not synced; this is intentional.
- Snapping applies to tidied shapes only, not to raw ink or to blocks.
