Eleventh test build of Kahie Android (`0.1.0-alpha.11`).

**New since `0.1.0-alpha.10`**
- **Smoother, steadier ink:** the line you see while writing is now the same line Kahie keeps, so it no longer changes when you lift the pen. Fast curves keep their size and corners, the end of a quick stroke is no longer cut off, and the line is drawn about one frame ahead of the pen to keep up with fast moves (that guess is never saved). Notes you already wrote redraw a little closer to what you wrote.
- **Seyès paper like a real cahier:** the margin has only the horizontal lines; the vertical lines start at the red margin line and run the full height of the page; the ruling opens with three thin lines above the first heavy line and ends about a square from the bottom. Lines stay where they were, so writing on existing Seyès pages still sits on its lines.
- **Rename by tapping the name:** tap the notebook's name at the top, type, then Done, Enter or a tap elsewhere keeps it (Back keeps the old one). The page number under the name still opens the pages.
- **Automatic handwriting conversion is off by default:** turn it on in *Settings → Handwriting*. Converted text now uses one short scale of sizes and matches the size already on the page; *Settings → Handwriting → Size of converted text* can fix it. The text editor has A− / A+, and selected text blocks offer *Text size*.
- **Erased ink stays erased:** a palm, the pen or a second finger touching the page while you erase with a finger no longer brings back what you just erased. A quick two-finger lift after erasing no longer undoes your previous change by surprise, and undo or redo by finger tap now shows a short message. On very full pages, erased ink no longer flashes back for a moment.
- **Each tool keeps its own size and colour:** the pen, pencil, brush, highlighter and each eraser mode remember their own size, and each ink its own colour, so a bigger eraser no longer makes the pen bigger. The finger eraser keeps up with your finger and starts erasing sooner.
- **Icons in every menu and tool picker:** selection, page and notebook actions, layers, library, Insert, instruments, plot analyses, templates, settings and more; the option in use is ticked and entries that delete are red. Pen nibs and eraser modes have icons too.

**Known changes:** automatic conversion starts off once on every install, even if it was on before. The ink while writing no longer uses Android's fast ink layer by default, so it may feel very slightly later on screen; please tell us how it feels.

**Installing:** update inside Kahie from `0.1.0-alpha.10`, or install over an older build by hand; your notebooks are kept. Android 12 (API 31) or newer, 6 GB RAM recommended.

**Not yet verified:** tested on an emulator and desktop only, not on a real tablet.
