## Kahie Web v0.4.0

Ideas taken from a teacher's whiteboard app and from Notewise, kept out of the way: the default app stays simple, and the fuller tools are an optional download.

### In the app (nothing new on screen unless you ask)
- **Eraser: *Stroke* or *Part*.** Two small chips appear while the eraser is selected. *Part* rubs out only the part of a stroke under the eraser (one undo step, same place in the drawing order). A ring shows the eraser's size before you touch the page.
- **Paste and drop.** `Ctrl+V` pastes an image or screenshot as an image and text as a text box; image files can be dropped on the page.
- **Full screen**: `F`, or *More → Full screen*.

### Tools by category and level
- The bar keeps the five basic tools and gets a **Tools** button: every tool by category (Write, Erase and select, Insert, Maths and shapes, with the extras Geometry and Presenting), basic before advanced.
- **Set up for** Notes, Maths, Teaching or Sketching puts that work's tools on the bar. The two most recently used other tools join it, so what you need is one tap away.

### PDF pages are vector
- An imported PDF is stored once and each page is drawn by pdf.js for the part in view at the current zoom: sharp at any zoom, much faster to import, and smaller (no big bitmap per page). Backups carry the PDFs. PNG export uses the same sharp rendering; SVG export embeds a high-resolution picture of the page.
- Old imports (bitmap pages) still open as before.

### Kahie Extras (optional, about 36 KB, works offline once downloaded)
Library → settings → *Extras (optional download)…*
- **Geometry**: ruler and protractor in centimetres; the pen follows the ruler's edge for straight lines, with their length.
- **Presenting**: laser pointer, drag-to-reveal curtain, timer, page replay.
- **More paper**: Seyès, Cornell notes, weekly planner, checklist, meeting notes.
- **Writing comfort**: pen stabilisation (light, strong), snap tidy shapes to the grid.

### Under the hood
- New undo/redo operation `batch` (several changes as one step).
- Papers can draw text labels (also in SVG export); extra papers register themselves when the extras load.
- The service worker keeps the extras in their own cache across app updates and never precaches them.

### Added after the first draft of these notes
- **Custom paper size:** *New page* and *Page setup* share one size chooser: infinite canvas, A3, A4, A5 and Letter in portrait or landscape, and **Custom…** in millimetres (50 to 1000 per side, as on Android). Custom pages are kept when a backup is restored.
- **Colour bar:** four basic colours that never move (long-press to redefine) and 0 to 4 custom colours (2 by default). Picking or capturing a new colour pushes out the oldest custom one. In Advanced, an eyedropper captures a colour from the screen or the page.
- **Scroll past a page edge to turn the page** (wheel, trackpad, touch); a gesture that only just reaches the edge does not turn it.
- **Page side panel** on wide screens (900 px and up): every page as a thumbnail, with a draggable box showing the part in view.
- **Dashed and dotted lines, advanced settings** in the Extras tool options: dash length and gap or dot spacing (×0.25 to ×4).
- *Axes* paper and Seyès and Cornell now in the default app; the page no longer turns black at the first touch on some Android phones.
