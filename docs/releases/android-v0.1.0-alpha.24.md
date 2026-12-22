Twenty-fourth test build of Kahie Android (`0.1.0-alpha.24`).

**New since `0.1.0-alpha.23`**
- **Graph mode** (graph theory), in a new optional module, **Graphs** (*Settings → Modules*, or the *Graph* button, which offers to add it). Tap to place a vertex. Drag from a vertex to another one to join them, or to an empty spot for a new vertex. Hold a vertex, then drag, to move it: its edges follow. Drag the middle of an edge to bend it; bring it back near the straight line and it is straight again. Tap a vertex or an edge for its options (hollow or filled, a loop, an arrow, reverse, delete).
- **Graph engine:** every vertex has the same size, edges end on the vertices' edge, arrows have one size, loops point to where there is room, and several edges between the same two vertices curve apart so none hides another.
- **The Graph button's menu:** new vertices filled or hollow, new edges straight, curved or with an arrow; ready graphs (Kₙ, Cₙ, Pₙ, Kₘ,ₙ, star, wheel, cube Q₃, Petersen); layouts (circle, grid, tidy, tree, two rows for a bipartite graph); **Copy as TikZ** for LaTeX.
- Graphs already on a page show, move with the lasso and export without the module.

**Installing:** update inside Kahie from `0.1.0-alpha.23`, then add *Graphs* in *Settings → Modules*. Android 12 (API 31) or newer, 6 GB RAM recommended.

**Not yet verified:** tested on an emulator and desktop only, not on a real tablet. Vertex and edge labels (names, weights) are not there yet.
