# Formula reader: trainer (research, not shipped)

A small model that reads a handwritten formula (strokes) and writes LaTeX, to be trained on the
owner's own writing. Status: **experimental**, a pipeline that is ready for real data.

## Data

1. In the app (Settings > Handwriting > "Write symbols to train your reader") the owner writes
   each symbol 3 times, then "Make and share practice formulas" shares `kahie-synthetic-formulas.jsonl`
   (2000 formulas composed from their own strokes, `SyntheticFormulas.kt`).
2. Typed corrections (`formula-corrections.jsonl`, from "Type the formula") are real pairs in the same format.

Both are lines `{"latex": "...", "strokes": [[[x, y], ...], ...]}`; data never leaves the device unless the owner shares it.

## Train

    python3 -I train.py --train synthetic.jsonl corrections.jsonl --test heldout.jsonl --out reader.pt --epochs 12

Needs PyTorch (CPU is enough). `--test` should be real written lines when there are some.

## Try it without the owner's symbols

`standin.py` makes a symbol sheet from font skeletons (different fonts stand for different writers);
`GenerateMain.kt` runs the app's generator on it (compile it with `SyntheticFormulas.kt` and
`FormulaCorrections.kt`). Train on some fonts, test on others to see how a reader trained on
composed formulas copes with a hand it never saw.

## Measured (2026-12-23, stand-in strokes only)

Trained on 6000 formulas composed from 3 fonts' skeletons, tested on 400 formulas composed from 2 other
fonts (a hand it never saw): **42.8 % exact, 14.0 % token error** after 12 epochs (21 min on 4 CPU cores,
about 2 M parameters). Font skeletons are cleaner and more regular than a person's writing, and the test
formulas come from the same generator, so this says the pipeline works and generalises across hands,
not how well it reads real handwriting. That is only known once there are real written lines to test on.
