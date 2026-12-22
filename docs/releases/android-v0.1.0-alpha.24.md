Twenty-fourth test build of Kahie Android (`0.1.0-alpha.24`). It follows `0.1.0-alpha.20`: there was no public 21, 22 or 23.

**New since `0.1.0-alpha.20`**
- **Graph mode** (graph theory), in a new optional module, **Graphs** (*Settings → Modules*, or the *Graph* button, which offers to add it). Tap to place a vertex. Drag from a vertex to another one to join them, or to an empty spot for a new vertex. Hold a vertex, then drag, to move it: its edges follow. Drag the middle of an edge to bend it; bring it back near the straight line and it is straight again. Tap a vertex or an edge for its options (hollow or filled, a loop, an arrow, reverse, delete).
- **Graph engine:** every vertex has the same size, edges end on the vertices' edge, arrows have one size, loops point to where there is room, and several edges between the same two vertices curve apart so none hides another.
- **The Graph button's menu:** new vertices filled or hollow, new edges straight, curved or with an arrow; ready graphs (Kₙ, Cₙ, Pₙ, Kₘ,ₙ, star, wheel, cube Q₃, Petersen); layouts (circle, grid, tidy, tree, two rows for a bipartite graph); **Copy as TikZ** for LaTeX.
- Graphs already on a page show, move with the lasso and export without the module.
- **Fast ink for every tool:** pen, pencil, brush and highlighter each have their own Fast ink switch in *Settings → Pen*, all on by default. Turn a tool off if its ink ever flickers or appears in the wrong place while you write.
- **Pencil and highlighter on the fast layer:** they now keep up with the pen too, and their colour blends with the page while you write exactly as it does once the stroke is kept.
- **Smoother hand-over:** when you lift the pen, the page takes the stroke over in the same frame, so nothing blinks and nothing shows twice.
- **Rotation fix:** Kahie now uses Android's newer low-latency library, which fixes the fast layer being drawn turned the wrong way on some devices. It is always on; the switches above are the way back if anything looks wrong.
- **Curves with many bends tidy into one smooth curve:** a curve that goes up and down several times (up-down-up-down and beyond), such as the graph of a function with several maxima and minima or a wave, now tidies into one smooth curve instead of straight segments joined end to end. In the *Maths* tidy mode it becomes a curve through a few points that you can drag with the Shapes tool.
- **More maths scribbles tidy correctly:** a straight line drawn with its arrowhead in the same stroke becomes an arrow, axes drawn as an L keep their right angle, zigzags with straight sides stay a polyline, and brackets, 1/x branches and S curves become smooth curves. Tick marks and jagged scribbles stay as you drew them.
- **Sync on this Wi-Fi**, a new optional module: pair your devices with a 6-digit code and every notebook syncs directly between them, with no account and no server, while Kahie is open. Two people can write on the same page and see each other's pen. A computer or phone without the app can join from its browser, with a writing link or a read-only link.
- **One place for each feature:** Settings is a list of sections, *More* is grouped by what it acts on, *Share and export* holds every export, and *New notebook* every way to start one. The separate Simple and Advanced toolbars are gone: there is one toolbar, which you can customize.
- **Empty plot:** press OK in the Plot dialog with no function to get a bare coordinate frame to write on.

**Installing:** update inside Kahie from `0.1.0-alpha.20`, or install over an older build by hand; your notebooks are kept. Add *Graphs* or *Sync on this Wi-Fi* in *Settings → Modules*. Android 12 (API 31) or newer, 6 GB RAM recommended.

**Not yet verified:** tested on emulators and desktop only, not on a real tablet or between two real devices. Please check the fast ink with the tablet upright and turned sideways. Vertex and edge labels in graphs are not there yet.
