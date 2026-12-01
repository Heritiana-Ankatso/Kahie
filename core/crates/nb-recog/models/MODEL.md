# glyph-v1: handwritten maths-symbol classifier

**Status: experimental.** Trained only on synthetic strokes, never on real handwriting.

## What it is

`glyph-v1.f16.json`: CNN (conv3x3x24, pool, conv3x3x48, pool, fc 192, fc 39), float16 weights, 1.2 MB. Loaded by `nb_recog::glyph::GlyphModel`. 39 classes: `0-9 + - * / ( ) =`, letters `a c e g i l n o s t h b d m`, `π √ ! %`, and `∫ Σ → ∞` (the last six are trained but hidden by the pipeline).

## Training data (all free)

- **Strokes from Mikajy's own generators** (`training/synth`, `train4.py`: hand-coded stroke templates for digits, operators and symbols). Code by the owner, relicensed GPL-3.0-or-later.
- **Skeletons of glyphs from 36 SIL OFL 1.1 handwriting fonts** (4 more held out for evaluation): `fonts-manifest.tsv` lists each font, its SHA-256, copyright line and licence. Every font's `OFL.txt` and `METADATA.pb` (`license: "OFL"`) were read from `github.com/google/fonts` before use; fonts that failed the check were dropped (1 failed to download, none failed the licence check).
- **No MNIST, no MathWriting, no CROHME, no user data.** `train4.py` loads MNIST even with `--no-mnist` (for evaluation); `train4-no-mnist.patch` removes that and refuses to run without the flag.

## How it was built

Mikajy commit `ca352139f8f02931db31475fda149f014e0e1366`, `training/` copied to a scratch directory, `train4-no-mnist.patch` applied, 12 epochs, JAX 0.12.1 on 4 CPU cores (generation about 25 min, training about 25 min):

    MIKAJY_ASSETS=<dir with fonts/ and caveat.ttf> python3 -I train4.py 12 --no-mnist
    python3 tools/pack_model.py model4.json cache/heldout.npz core/crates/nb-recog

Seeds: network init `PRNGKey(0)`, dropout `PRNGKey(1)`, data generators seeded per class; the shuffling in the training loop uses NumPy's unseeded global generator, so a rerun gives slightly different weights.

## Measured (never tuned on the test sets)

| Test | Result |
|---|---|
| Synthetic strokes (50 per class, new draws) | 95.6 % |
| Held-out fonts (4 fonts the model never saw, 39 classes) | 89.2 % |
| Held-out fonts with ligature strokes (cut cursive pieces) | 66.5 % |
| Whole expressions (40, held-out fonts, `tests/expr_e2e.rs`) | 3 exact of 40; character error rate 44.8 % |
| Rust vs numpy forward pass (`tests/glyph_parity.rs`) | agree within 1e-3 |

Read these as optimistic: fonts and synthetic strokes are cleaner and more regular than a person's handwriting. Mikajy's classic CNN scored 49 % recall on 29 real samples. Cursive words (`sin`, `cos`, `log`), the variable `x` (read through the `×` glyph), fractions with several terms and anything written in several lines are weak. Plain arithmetic is the best case.

## Rules for replacing it

Any new weights need the same record: data sources with their licences read from the licence text, the exact command, and the same evaluation. No dataset with a non-commercial, research-only or share-alike-with-NC licence (MathWriting, CROHME). See `docs/spikes/p0-06-glyph-model.md`.

## How the pipeline was tuned

After the model was trained, the grouping and dot rules were adjusted against a **separate development set** (80 expressions, seed 23, same held-out fonts; `tools/make_expr_fixtures.py ... 80 23`), never against the committed 40-expression test set (seed 11). Development set: 11 to 15 exact of 80, character error rate 46.4 % to 41.0 %; test set: 51.0 % to 44.8 %. Changes: the "dot" size is relative to the line's glyphs (a small `+` is not a dot), and a tiny stroke inside a glyph's box joins that glyph. The test set was only measured, not used to choose these.
