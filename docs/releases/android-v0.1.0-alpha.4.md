Fourth test build of Kahie Android (`0.1.0-alpha.4`).

**New since `0.1.0-alpha.3`**
- **Drawing aids:** tidy modes (free, suggest, automatic), snapping, and a ruler, compass and protractor.
- **Images:** insert common raster formats and SVG/SVGZ (kept as vector); TIFF is supported.
- **PDF:** search covers the text of imported pages; drag to select and copy PDF text.
- **Text and export:** auto-width text boxes; exports of the infinite canvas are cropped to the content.
- **Maths:** factorials (`n!`) and binomial coefficients (`binom`, `comb`); fixed roots and intersections missed at the edge of a function's domain.
- **Handwriting to maths (experimental):** select your handwritten maths with the Select tool, choose *Recognise as maths*, pick one of the readings and the ink becomes a formula. It reads digits, operators, brackets, powers, roots, fractions, `π` and some letters. It works best on plain arithmetic written clearly and apart; cursive words such as `sin`, the letter `x`, and long fractions are often wrong. The model is free and was trained only on synthetic strokes, so expect many mistakes; it has not been tested on real handwriting.
- **Updates:** optional check for new versions in *Settings → Updates*, off by default.

**Also in this build**
- **Handwriting to typeset text:** lasso your handwriting and choose *Convert to typeset text* (French, English, Malagasy). New strokes are also converted automatically after a short pause; turn this off in *Settings → Handwriting*. Recognition uses Google ML Kit and downloads a language model (about 20 MB) on first use. Malagasy availability is not yet verified.
- **New interface:** redesigned editor bar, page panel, pen settings, selection bar and grouped *More* menu; fixes for invisible toolbar icons; pen settings are kept across restarts.
- **Paper:** more patterns, including Seyès, with a picker.
- **Maths:** sequences (engine only), circles from Cartesian equations, midpoint and distance in space.

**Installing:** if you have `0.1.0-alpha.3`, install this build over it by hand; your notebooks are kept. That version has no update check. From `alpha.2` or earlier, export your notebooks as `.kahie`, then uninstall first. Android 12 (API 31) or newer, 6 GB RAM recommended.

**Not yet verified:** use on real hardware (stylus latency, frame rates, drawing instruments). The Malagasy interface text is a draft. The free in-house recogniser covers maths only; text recognition relies on ML Kit. **Please try *Recognise as maths* on your own handwriting and note what it gets wrong**; that tells us what to train on. Please report anything laggy or crashing.

