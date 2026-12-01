# Glyph classifier from Mikajy (D2 option c, first step)

**Status:** code ported, free model trained and shipped as **experimental**. Text recognition is not started (needs the corpus).

## What exists

`core/crates/nb-recog`: `glyph.rs` (rasteriser + CNN), `segment.rs` (grouping, fraction split), `structure.rs` (exponents, function words, fractions, roots, linear writer), `hwr.rs` (`MathHwr`, `ClassicMath`). `nb-ffi/src/hwr.rs` exposes `load_math_model` and `read_math`. The Android app has "Recognise as maths" on selected ink. Details, numbers and the training record: `core/crates/nb-recog/models/MODEL.md`.

## Licence position

- The code comes from the owner's own project Mikajy. The owner, who holds the copyright, agreed to use it in Kahie under GPL-3.0-or-later and said nothing needs to change in the Mikajy repository, which keeps its own licence. The ported files carry no separate notice; the git history records the origin.
- **Not used, not free:** `web/model/seq1-research.json` (trained on MathWriting, CC BY-NC-SA 4.0): a non-commercial licence is not a free-software licence.
- **Not used, provenance unconfirmed:** Mikajy's `web/model/model4.f16.json` (its trainer can use MNIST, whose licence is unclear; the owner does not know if it did).
- **Used:** `models/glyph-v1.f16.json`, retrained here from Mikajy's synthetic stroke templates and 36 OFL fonts (manifest with hashes and licences), no MNIST. Weights are not Font Software; the manifest records the fonts regardless.

## Results

Held-out fonts 89.2 %, synthetic strokes 95.6 %; whole expressions on unseen fonts 3/40 exact, 44.8 % character error rate. Experimental: never tested on real handwriting or on a device.

## Next

Context rules (`ctxfix`) and cursive cutting (`segmentStroke`) from Mikajy; a stroke-sequence model trained on free data; real-handwriting evaluation set from the consented corpus; text recognition (`docs/spikes/p1-29-text-hwr-free.md`).
