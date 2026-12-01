# Free text handwriting recognition (FR, EN, MG): plan

**Status:** the free in-house plan below is still only a plan. Meanwhile (decision D2 update, 2026-12-01) Android reads text with ML Kit (`TextRecognition.kt`); the structure and typesetting layer (`nb_recog::textdoc`) is engine-independent and is what an in-house engine would plug into.

## Rule

Every ingredient must be free software: code (GPL-compatible), **trained weights, and training data**. No ML Kit, MyScript, CROHME (research-only) or MathWriting (CC BY-NC-SA). A permissive licence on someone else's weights is not enough if they were trained on non-free data. Record every dataset and font in a manifest before training on it (as `nb-recog/models/fonts-manifest.tsv` does for fonts).

## Why this is separate from maths

The maths glyph CNN recognises 39 symbols. Text needs letters with accents, whole words, and a language model. No open Malagasy handwriting dataset exists (searched 2026-12-01: only Malagasy text and speech sets). Malagasy must come from the owner's own corpus.

## Staged plan

1. **Letters.** Extend the glyph CNN to the Latin alphabet (a-z, A-Z), French accents (é è ê ë à â ç î ï ô û ù ü œ), and the Malagasy letters (à è ì ò ô ñ and the standard 21-letter alphabet). Train on synthetic strokes from OFL handwriting fonts (Playwrite FR, Edu school fonts, already in the fonts manifest). Check each font's coverage of the accents before using it.
2. **Cursive cuts.** Port `ligatureCuts`/`segmentStroke` from Mikajy's `recognizer.js` to split joined-up writing into letters.
3. **Words.** Beam search over letter candidates with a word list per language. Word lists need a licence check (FR/EN: free lists exist; MG: build from public-domain Malagasy text such as the Bible translation in the public domain, and from the consented corpus).
4. **Sequence model.** A stroke-sequence model (LSTM or small transformer, the Carbune et al. design) trained on the consented corpus plus synthetic data. Needs a GPU; train outside this repository, ship only weights with a manifest.

## Corpus (owner's part)

- Protocol and consent: `docs/spikes/p0-16-corpus-protocol.md`, collector `app/web/collect.html`.
- **Licence of the collected strokes must be set at collection time**: CC0 or CC BY 4.0, stated in the consent text. Anything more restrictive blocks shipping weights trained on it.
- Native Malagasy writers and a native-speaker review of prompts are needed.

## Evaluation

Character error rate per language on a held-out writer set, never on fonts alone: fonts overstate accuracy (see `models/MODEL.md`: held-out fonts versus real handwriting).
