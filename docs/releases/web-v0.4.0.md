## Kahie Web v0.4.0

Ideas taken from a teacher's whiteboard app and from Notewise, kept out of the way: the default app stays simple, and the fuller tools are an optional download.

### In the app (nothing new on screen unless you ask)
- **Eraser: *Stroke* or *Part*.** Two small chips appear while the eraser is selected. *Part* rubs out only the part of a stroke under the eraser (one undo step, same place in the drawing order). A ring shows the eraser's size before you touch the page.
- **Paste and drop.** `Ctrl+V` pastes an image or screenshot as an image and text as a text box; image files can be dropped on the page.
- **Full screen**: `F`, or *More → Full screen*.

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
