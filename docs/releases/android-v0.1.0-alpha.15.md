Fifteenth test build of Kahie Android (`0.1.0-alpha.15`).

**New since `0.1.0-alpha.14`**
- **Write on a PDF:** *Import a PDF* (the PDF icon at the top of the *Notebooks* screen) makes a new notebook from a PDF's pages. In a notebook, *Insert → PDF pages (write on them)* adds a PDF's pages right after the current page. Every pen, highlighter, shape and eraser works on them; the writing always stays on top, and the eraser only removes writing, never the PDF.
- **Sharp PDF export:** *Send as PDF* keeps the original PDF pages (text, lines, links' look) under your writing instead of turning them into pictures. If a PDF can't be copied that way, its pages are sent as pictures, as before.
- **Maths mode:** a key editor with a fixed-size preview, boxes to fill (□) and a cursor, ◀ ▶ ⇤ ⇥ ⌫ keys, A− / A+ sizes (matched to the paper's line height, last size remembered) and ten symbol groups (structures, operators, Greek, sets with French intervals, analysis, functions, vectors, matrices, probability, arrows). Tap a formula to edit it, drag to move it, use the corner handle to resize it. A formula that can't be drawn shows its source with ⚠ in red instead of disappearing.
- **Maths in text boxes:** Compute, Solve, Factor and the other maths buttons run on their own thread with a larger stack and catch every error, which closes the likely causes of the crash on the tablet. Tablet characters such as ², ×, ÷, −, ≤ and ≠ are understood (`x²` is x squared), and operations apply to the last expression.

**Installing:** update inside Kahie from `0.1.0-alpha.14` (or a recent build: only the changed parts download), or install over an older build by hand; your notebooks are kept. Android 12 (API 31) or newer, 6 GB RAM recommended.

**Not yet verified:** tested on an emulator and desktop only, not on a real tablet. The text-box maths crash could not be reproduced on the emulator, so please try Compute in a text box on the tablet.
