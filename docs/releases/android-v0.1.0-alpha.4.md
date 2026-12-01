Fourth test build of Kahie Android (`0.1.0-alpha.4`).

**New since `0.1.0-alpha.3`**
- **Drawing aids:** tidy modes (free, suggest, automatic), snapping, and a ruler, compass and protractor.
- **Images:** insert common raster formats and SVG/SVGZ (kept as vector); TIFF is supported.
- **PDF:** search covers the text of imported pages; drag to select and copy PDF text.
- **Text and export:** auto-width text boxes; exports of the infinite canvas are cropped to the content.
- **Maths:** factorials (`n!`) and binomial coefficients (`binom`, `comb`); fixed roots and intersections missed at the edge of a function's domain.
- **Handwriting to maths (experimental):** select your handwritten maths with the Select tool, choose *Recognise as maths*, pick one of the readings and the ink becomes a formula. It reads digits, operators, brackets, powers, roots, fractions, `π` and some letters. It works best on plain arithmetic written clearly and apart; cursive words such as `sin`, the letter `x`, and long fractions are often wrong. The model is free and was trained only on synthetic strokes, so expect many mistakes; it has not been tested on real handwriting.
- **Updates:** optional check for new versions in *Settings → Updates*, off by default.

**Installing:** if you have `0.1.0-alpha.3`, install this build over it by hand; your notebooks are kept. That version has no update check. From `alpha.2` or earlier, export your notebooks as `.kahie`, then uninstall first. Android 12 (API 31) or newer, 6 GB RAM recommended.

**Not yet verified:** use on real hardware (stylus latency, frame rates, drawing instruments). The Malagasy interface text is a draft. Handwriting recognition covers maths only (no text in French, English or Malagasy yet). **Please try *Recognise as maths* on your own handwriting and note what it gets wrong**; that tells us what to train on. Please report anything laggy or crashing.
