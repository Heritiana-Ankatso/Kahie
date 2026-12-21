# Kahie Web

An offline, installable notebook and maths workspace for stylus, touch and keyboard. This is the first Kahie release; see [ADR-0007](../../docs/adr/0007-web-pwa-first-release.md) for why it ships as a web app first.

## Features (v0.1)

| Area | What works |
|---|---|
| Library | Notebooks with coloured covers, pages with thumbnails, rename, reorder, duplicate, delete |
| Pages | A4, A5, A4 landscape, Letter and infinite canvas; blank, lined, squared, dotted and axes paper |
| Ink | Pressure-sensitive pen, highlighter, eraser (*Stroke*: whole strokes; *Part*: only the part you rub, as one undo step; it erases ink only, so text, maths, plots and images are removed with Select), undo/redo, smoothing |
| Palm rejection | After the first stylus touch, fingers only pan and zoom (can be turned back on with *Draw with finger*) |
| Shapes | Hold the pen still at the end of a stroke to turn it into a clean line, circle, ellipse, rectangle, triangle, polygon or smooth curve (a curve stays a curve, with real corners kept sharp). The raw ink is kept, and *Show my ink* switches back. In Advanced mode, *Tidy shapes* does this automatically |
| Text | Typed text boxes, wrapped and editable |
| Maths | LaTeX blocks rendered by MathJax, with a live preview and a snippet bar |
| Plots | Functions of `x` (`y = x^2 - 2`, `2sin(x)`, `1/x`, …) over a chosen window; a line that cannot be read is flagged while typing. The expression parser is safe (no `eval`) |
| Images and PDF | Insert photos (downscaled), or paste them (`Ctrl+V`, screenshots too) or drop them on the page; pasted text becomes a text box; import a PDF as pages to annotate. PDF pages stay **vector**: the PDF is stored once and each page is redrawn by pdf.js for the part in view at the current zoom, so text and drawings stay sharp at any zoom (see `src/pdfbg.js`) |
| Selection | Tap or drag a box to select; move, duplicate, recolour, delete; resize images, plots, maths and text |
| Search | Across notebook titles, page titles, text and LaTeX; accent-insensitive |
| Export | PNG, SVG, print/PDF for a page or a whole notebook; `.kahie` backup and import |
| Tools | Gathered by **category** (Write, Erase and select, Insert, Maths and shapes, and with the extras Geometry and Presenting) and by **level** (basic, Advanced, Extras). The bar shows the tools of the chosen way of working plus the last two others you used; the *Tools* button opens every tool by category |
| Modes | Simple (the essential tools) and Advanced (maths, plots, images, shapes, pan tool, custom colours) |
| Languages | French and English (follows the device, switchable in the library menu) |
| Offline | A service worker caches the whole app; data stays in IndexedDB on the device |
| Extras (optional) | A small download, off by default: ruler and protractor, laser pointer, curtain, timer, page replay, more paper, pen stabilisation, grid snapping. See below |

The page's *More* menu holds *Paper and size…*, export, *Draw with finger* and *Clear page*. In the maths and plot dialogs, `Ctrl+Enter` confirms.

Shortcuts: `P` pen, `H` highlighter, `E` eraser, `V` select, `T` text, `M` maths, `G` plot (the last two in Advanced mode), `F` full screen, `Ctrl+V` paste an image or text, `Ctrl+Z` / `Ctrl+Shift+Z` undo/redo, `Delete` delete the selection, `Ctrl+D` duplicate, `+`/`-`/`0` zoom, hold `Space` to pan with the mouse.

## Tools: categories, levels, ways of working

The default bar is five tools (pen, highlighter, eraser, select, text) and a *Tools* button. *Tools* opens a panel with every available tool by category, basic ones first, and at the top **Set up for**: *Notes*, *Maths*, *Teaching*, *Sketching*. A choice puts that work's tools on the bar (Maths: maths, plot, tidy shapes, ruler, protractor…) and sets Simple or Advanced to match; whatever you then use from the panel joins the bar for next time (the two most recent), so the tool you need is one tap away without a long bar. With no choice made the bar is as before (Advanced adds its tools). The registry is in `src/tools.js` (pure, unit-tested); the editor's tools and the extras' tools share its shape `{ id, cat, level, kind, label, icon }`.

## Kahie Extras (optional download)

The app is complete without them and shows nothing about them except one line in the library's settings menu, *Extras (optional download)…*. That opens a short description with *Download* (about 36 KB). Once downloaded they work offline, and *Remove* puts the app back as it was.

| Group | What it adds |
|---|---|
| Geometry | A ruler and a protractor graduated in centimetres (1 cm = 96/2.54 px, so a printed A4 page is true size). Move them by their body, turn them by the round handle (angles click to every 15°). With the pen, start on the ruler's edge to draw a perfectly straight line; its length shows while you draw. |
| Presenting | Laser pointer (a dot and a trail that fade, nothing written), a curtain to drag open and reveal the page step by step, a countdown timer with a beep, a replay of the page item by item. |
| More paper | Seyès, Cornell notes, weekly planner, checklist, meeting notes. |
| Writing comfort | Pen stabilisation (off, light, strong) and snapping tidy shapes to the grid. |

With the extras installed, their tools appear in the *Tools* panel under *Geometry* and *Presenting* (and their *Writing comfort* options at its end), and in the profiles that use them. Instruments, curtain and timer float over the page and are not saved with it.

How it works: `src/extras/` is not in the service worker's list and nothing from it is requested until the download. *Download* (`src/extras-store.js`, dialog in `src/extras-ui.js`) fetches the files into their own cache, `kahie-extras`, which app updates never delete; `loadExtras()` then imports `extras/index.js`. The editor only calls a few optional hooks (`startTool`, `hover`, `render`, `toolChanged`, `snapInterp`, `toolbarButton`), so the app behaves the same without it. The default papers are blank, ruled, squared, dotted, axes, Seyès and Cornell notes (`src/papers.js`); the extras add wide ruled, small squares, millimetre and graph paper, music staves, weekly planner, checklist and meeting notes (the same set, names and measures as the Android app). A page keeps its paper's name in the file; without the extras it shows as blank paper. Add a file to `src/extras/` ⇒ add it to `EXTRAS_FILES` (a test checks).

## Use it online

Open <https://heritiana-ankatso.github.io/Kahie/> and, in Chrome, Edge or Safari, choose *Install* / *Add to Home Screen*. It is published from `main` by `.github/workflows/pages.yml` (the app is static and uses relative paths, so it works from the `/Kahie/` sub-path). One-time setup if Pages is not enabled yet: Settings → Pages → Source: GitHub Actions.

## Run locally

```bash
python3 app/web/tools/serve.py 5178
```

Then open <http://127.0.0.1:5178/>. Add `?nosw` while developing so the service worker doesn't serve cached files, and `?debug` to expose the editor as `window.kahieEditor`.

## Tests

```bash
cd app/web && npm test        # same as: node --test tests/*.test.mjs
```

## Install on an Android tablet

The app must be served over HTTPS (or `localhost`) to be installable. Open it in Chrome, then use the menu: *Install app* / *Add to Home screen*. After the first visit, it works with no network.

## Layout

```
app/web/
├── index.html, styles.css, sw.js, manifest.webmanifest, icons/
├── src/
│   ├── app.js       library, notebook view, routing, PDF import
│   ├── editor.js    page editor: input, tools, selection, inline editors
│   ├── model.js     notebooks, pages, items, reversible ops, undo history
│   ├── ink.js       smoothing, simplification, outlines, hit tests
│   ├── shapes.js    shape recognition (interpretations, ADR-0003)
│   ├── expr.js      safe expression parser and sampler for plots
│   ├── render.js    canvas drawing of pages and items
│   ├── export.js    PNG / SVG / print / .kahie
│   ├── mathtex.js   LaTeX → SVG via MathJax
│   ├── search.js, store.js (IndexedDB), i18n.js, ui.js, icons.js
│   ├── extras-store.js, extras-ui.js   download, remove and load the optional extras
│   └── extras/      the optional download: instruments, presenting tools, papers (loaded only when installed)
├── vendor/          MathJax 3.2.2 and pdf.js 4.10.38 (Apache-2.0)
├── tests/           node:test unit tests
└── tools/serve.py   no-cache dev server
```
