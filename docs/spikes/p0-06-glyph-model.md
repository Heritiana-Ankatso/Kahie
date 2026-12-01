# Glyph classifier from Mikajy (D2 option c, first step)

**Status:** code ported; weights **not** in the repository yet.

## What was done

`core/crates/nb-recog/src/glyph.rs` ports the Mikajy glyph classifier: strokes are drawn to a 112 px canvas (longer side 80 px, pen 11.6 px), averaged to 28x28, and fed to a CNN (conv3x3 - pool - conv3x3 - pool - fc - fc, 39 classes: digits, operators, brackets, `π √ ! %` and a few letters). Weights load at run time from Mikajy's JSON layout (float16 or float32). Tests cover float16 decoding, base64, rasterisation (centring, scale independence) and a tiny synthetic model. With the real weights, set `KAHIE_GLYPH_MODEL=<file>` to run the extra check.

## Licence position

- The code is the owner's own work; the owner has agreed to relicense it. It is GPL-3.0-or-later here, as the rest of Kahie. The change must also be made in the Mikajy repository itself (a `LICENSE` file replacing PolyForm Noncommercial) before anything is copied from it; this session could not push there.
- **Not free, must not be used:** `web/model/seq1-research.json` (trained on MathWriting, CC BY-NC-SA 4.0). A non-commercial or share-alike-with-NC licence is not a free-software licence, so weights trained on it cannot go in a GPL app.
- **Unresolved: `web/model/model4.f16.json`.** Mikajy's README says its training data is only its own synthetic strokes from OFL fonts, but `training/train4.py` can also train on MNIST (unclear licence), and the repository does not record whether the shipped file was trained with `--no-mnist`. Until the owner confirms this, treat the file as unclear.
- **Clean path:** retrain with `train4.py --no-mnist` (fonts under SIL OFL 1.1 only) and ship those weights. The trainer needs JAX and the font set from `training/fetch_assets.sh`.

## Not ported yet

Grouping strokes into glyphs, the heuristics in `recognizer.js` (exponents, fractions, function words, cursive cuts), and the stroke-sequence transformer (`seq-core.js`, 10 MB). The sequence model needs retraining on free data before it can be used.

## Still missing for the decision

Malagasy, French and English **text** recognition has no equivalent here; this classifier is maths symbols only.
