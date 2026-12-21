Nineteenth test build of Kahie Android (`0.1.0-alpha.19`).

**New since `0.1.0-alpha.18`**
- **Fast ink:** the stroke you are writing is now drawn on Android's low-latency layer as soon as the pen moves, so it keeps up with the pen instead of trailing two to three screen refreshes behind. It is still exactly the line Kahie keeps, so nothing changes when you lift the pen. Pen, brush and dashed lines use it; pencil and highlighter, which blend with the page, are drawn as before.
- **Settings → Pen → Fast ink** turns it off, if the ink ever flickers or appears in the wrong place while you write.

**Installing:** update inside Kahie from `0.1.0-alpha.18`, or install over an older build by hand; your notebooks are kept. Android 12 (API 31) or newer, 6 GB RAM recommended.

**Not yet verified:** tested on an emulator and desktop only, not on a real tablet. Please check the ink both upright and with the tablet turned sideways.
