# One-day device test (Lenovo Idea Tab and stylus)

Goal: find out in one day if Kahie can be your main notebook. About 5 hours in all.
Nothing here needs a computer, except step 0 if you install by cable.

**Before you start**

- Install the latest signed APK (CI artifact `kahie-release-apk`, or the GitHub pre-release). Settings → Updates shows the version; write it down.
- Charge the tablet. Free storage should be above 5 GB.
- Turn on *More → Settings → Crash reports* (it keeps technical data only, no notes).
- Have ready: one PDF of about 5 MB, one PDF **over 15 MB**, and the relay address and codes if you use sync.
- For each step, mark **OK**, **Slow/odd** or **Broken**. If it is not OK: *More → Report a problem*, save or share the file, and write one line below the step.

**How to report a problem.** *More → Report a problem* makes one text file (versions, memory, free storage, timings, crash log). It never contains your notes, titles or sync codes. Share it to your mail or Drive, or save it to Files. Do it right after the problem, because the event list is kept only while the app runs.

---

## 1. Pen latency (20 min)

- [ ] Write a full line of normal handwriting at normal speed. The ink should stay right under the pen tip, with no visible lag.
- [ ] Draw fast circles and long straight lines. No gaps, no jagged corners.
- [ ] Press light and hard, tilt the pen. Line gets thicker or thinner as expected.
- [ ] Rest your palm on the screen while writing. No stray marks, no zoom.
- [ ] Use the pen's side button and its eraser end if it has them.
- [ ] Notes: where did it feel late? (top, bottom, fast strokes)

## 2. Long pages (40 min)

- [ ] Make a new page. Fill it with writing and drawing for 20 minutes (a real lecture note).
- [ ] Add plenty of small strokes: write a page of dense maths, or draw a graph-paper figure with many short lines. Aim at 3 000 strokes or more on one page.
- [ ] Scroll, zoom in and out, and write again. Scrolling and zoom should follow the finger at once.
- [ ] Stylus and finger: write with the stylus, put the pen away from the page, then rub one finger over a word: it is erased. Tap a word with one finger: it is selected (box, handles, selection bar), not erased; drag it with the finger to move it; tap an empty spot to clear it. Two fingers still scroll, zoom and tap undo.
- [ ] Palm rejection: write a full page with your hand resting on the screen the whole time. Nothing is erased, no stroke is cut, the page does not scroll, and a stroke starts as soon as the pen touches even when the palm landed first. Also try: palm landing mid-stroke, palm landing just before the pen, resting the side of the hand while the pen hovers. Note any stray mark or missing stroke and where the hand was.
- [ ] Undo 20 times, redo 20 times. No freeze.
- [ ] Close the app, open it again. The page is the same, and opens in under 3 seconds.
- [ ] Open *Report a problem* and look at the `page draw` and `tile build` lines in the timings (if present): note the p95 time.

## 3. Layers (20 min)

- [ ] *More → Layers*: add a layer, write on it, hide it, show it.
- [ ] Lock a layer: you cannot erase or move its ink.
- [ ] Move a selection to another layer. Reorder layers. Delete one (with undo).
- [ ] Draw a figure on one layer and annotations on another, then export to PDF. Both appear.

## 4. Set squares and drawing aids (30 min)

- [ ] *More → Instruments*: show the ruler, then the set squares (45° and 30/60°). Move and turn them with two fingers.
- [ ] Draw along an edge: the line is straight and follows the edge.
- [ ] Smart guides: move a drawing near another; guides show and the move snaps.
- [ ] Draw a triangle with the set squares, with tangent snapping on a circle.
- [ ] Go to the next page: the instrument stays where you left it.

## 5. Text recognition (30 min)

- [ ] Write a French paragraph, select it, *Convert to typeset text*. Check accuracy.
- [ ] Same in English. Same in Malagasy.
- [ ] Write a maths line (fraction, power, root) and convert it.
- [ ] Note the time it takes and any wrong words. (The first conversion may download a model; try it with Wi-Fi on, then with it off.)

## 6. PDF (45 min)

- [ ] Open the 5 MB PDF. Pages show quickly; write on it with the pen.
- [ ] **Select PDF text**: long-press on text and drag. The selected words are highlighted; copy them.
- [ ] **Search**: *More → Search* for a word that is only inside the PDF. The page shows up in the results.
- [ ] Open the PDF **over 15 MB**. Scroll through all pages. Note the memory line in *Report a problem*.
- [ ] Export the notebook to PDF and open the result in another app.

## 7. Sync (45 min, only if you use a relay)

- [ ] Share a notebook, join it from a second device (phone or web). Write on one, see it on the other within a minute.
- [ ] Switch to airplane mode, write for 5 minutes, switch back. Both sides converge.
- [ ] **PDF over 15 MB**: the PDF reaches the second device. It can take a few minutes; the status dot must not stay red.
- [ ] Note: what does the sync status dot show during and after?

## 8. Export (20 min)

- [ ] Export a page as PNG and as SVG. Open them in another app.
- [ ] Export a notebook as PDF (all pages), and as `.kahie`. Import the `.kahie` back as a new notebook.
- [ ] Make a backup, then restore it (Notebooks → More).

## 9. All day

- [ ] Battery: write for 1 hour with the screen on. Note the percentage lost.
- [ ] Heat: does the tablet get uncomfortable?
- [ ] Does the app ever close by itself? If yes, *Report a problem* the next time you open it.

---

**When you are done**, send me: the version number, the filled list, and the report files from every step marked Slow/odd or Broken.

**Pass level for "main notebook":** sections 1, 2 and 8 all OK, no data lost anywhere, and no crash in the day.
