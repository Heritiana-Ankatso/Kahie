Seventeenth test build of Kahie Android (`0.1.0-alpha.17`).

**New since `0.1.0-alpha.16`**
- **A much smaller Kahie:** the app itself is now about 24 MB instead of about 128 MB. Two parts became optional modules that you add only if you use them: **Maths tools** (about 12 MB: exact computation in text blocks, such as Compute, solve, factor, expand, derivatives and antiderivatives) and **Handwriting to text** (about 15 MB: turning handwriting into typed text, by hand or automatically).
- **Modules screen:** *More → Modules*, or *Settings → Modules*, lists each module with *Add* or *Remove*. Where a feature needs a module that is not there (Compute, convert to text), Kahie offers to add it. Android installs each module after checking that it comes from Kahie, and Kahie closes for a moment while it does; your notes stay. What a module made (results, typed text) still shows without it.
- **Updates with modules:** an update downloads the new Kahie and the new version of each module you have, with patches where possible, so only what changed comes down.
- **Colour bar:** four basic colours that never move (long-press one to redefine it) and a few custom colours (2 by default, 0 to 4 in *Settings → Custom colours*). A colour you pick or capture goes first among the custom ones and pushes the oldest out. The colour picker can *capture a colour from the screen*.
- **Turn the page by scrolling:** pull past the bottom or top of a page and the next or previous page slides in. Going back lands on the end of the previous page.
- **Page preview shows where you are:** a box on the open page's thumbnail marks the part in view; drag it to move the view.
- **Dashed and dotted lines, advanced settings:** under *Advanced*, set the dash length and the gap or dot spacing (×0.25 to ×4), per tool and in the shapes' *Line style* menu.
- **Same tools as the web app:** *More → All tools* lists every tool by category; *More → Presenting → Replay the page*; picture files dropped on the page are inserted; *More → Page → Full screen*; the same split of default and Extras papers, plus *Axes* paper.

**After updating from `0.1.0-alpha.16`:** Maths tools and Handwriting to text are not there until you add them back. Kahie offers once to add both; you can also add them later in *Settings → Modules*. This build carries code for arm64 tablets and phones only.

**Installing:** update inside Kahie from `0.1.0-alpha.16` (or a recent build: only the changed parts download), or install over an older build by hand; your notebooks are kept. Android 12 (API 31) or newer, 6 GB RAM recommended.

**Not yet verified:** tested on an emulator only, not on a real tablet. For the modules: the app alone, then with both modules installed (Compute answers from the Maths tools module); adding and removing a module from inside the app, and handwriting recognition from its module, have not been tried on a tablet.
