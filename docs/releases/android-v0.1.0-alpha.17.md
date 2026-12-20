Seventeenth test build of Kahie Android (`0.1.0-alpha.17`).

**New since `0.1.0-alpha.16`**
- **A much smaller Kahie:** the app itself is now about 24 MB instead of about 128 MB. Two parts became optional modules that you add only if you use them:
  - **Maths tools** (about 12 MB): exact computation in text blocks (Compute, solve, factor, expand, derivatives, antiderivatives).
  - **Handwriting to text** (about 15 MB): turning handwriting into typed text, by hand or automatically.
- **Modules screen:** *More → Modules*, or *Settings → Modules*, lists each module with *Add* or *Remove*. Where a feature needs a module that is not there (Compute, convert to text), Kahie offers to add it. Android installs each module after checking that it comes from Kahie, and Kahie closes for a moment while it does; your notes stay. What a module made (results, typed text) still shows without it.
- **Updates with modules:** an update downloads the new Kahie and the new version of each module you have, with patches where possible, so only what changed comes down.

**After updating from `0.1.0-alpha.16`:** Maths tools and Handwriting to text are not there until you add them back. Kahie offers once to add both; you can also add them later in *Settings → Modules*.

**Installing:** update inside Kahie from `0.1.0-alpha.16`, or install over an older build by hand; your notebooks are kept. Android 12 (API 31) or newer, 6 GB RAM recommended. This build carries code for arm64 tablets and phones only.

**Not yet verified:** tested on an emulator only (the app alone, then with both modules installed; Compute answers from the Maths tools module). Adding and removing a module from inside the app, and handwriting recognition from its module, have not been tried on a real tablet.
