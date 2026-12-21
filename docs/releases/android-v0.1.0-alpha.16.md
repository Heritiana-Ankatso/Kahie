Sixteenth test build of Kahie Android (`0.1.0-alpha.16`).

**New since `0.1.0-alpha.15`**
- **Home screen:** the library is now the app's home. Its menu lists *Home*, every folder (in its colour, with its icon and how many items it holds; *+* makes a new one), *Trash*, then *Settings*, *Tutorials* and *Report a problem*. On a tablet the menu stays open at the left, and you can drag a notebook or a folder onto a folder there; on a phone it opens from the three-line button at the top left.
- **Tidy header:** the top of Home holds only the title, *Search* and *Library options* (⋮: list or grid, order of notebooks, new folder, *Import a PDF*, the open notebook's actions). *New notebook* is a floating button at the bottom right, so nothing is cut off on a narrow screen. The Pages screen's *Add page* is a floating button too.
- **Recent:** a row at the top of Home shows the notebooks opened last, wherever they are filed.
- Turning the tablet or using split screen lays Home out again (sidebar or menu button, number of columns).
- **Kahie Extras** (*Settings → Kahie Extras*, off by default): presenting tools (laser pointer, curtain, timer), weekly planner, checklist and meeting papers, and pen stabilisation. *Customize toolbar* can set the bar up for Notes, Maths, Teaching or Sketching.
- **Less pen lag:** the page under a stroke is redrawn from a cached copy, the pen line is predicted about 1.5 frames ahead, and Kahie asks for the screen's highest refresh rate.
- **Smoother tidied curves:** an arc, a wave or a freeform loop is tidied into a smooth curve instead of a few straight segments; lines, circles, ellipses and polygons tidy as before.
- **Quick toolbox off by default,** since it repeated the toolbar; turn it on again from *More → Customize quick toolbox*.

**Installing:** update inside Kahie from `0.1.0-alpha.15` (or a recent build: only the changed parts download), or install over an older build by hand; your notebooks are kept. Android 12 (API 31) or newer, 6 GB RAM recommended.

**Not yet verified:** tested on an emulator (phone size, tablet size upright and turned) only, not on a real tablet.
