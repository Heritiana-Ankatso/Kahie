Twenty-second test build of Kahie Android (`0.1.0-alpha.22`).

**New since `0.1.0-alpha.21`**
- **Fast ink for every tool:** pen, pencil, brush and highlighter each have their own Fast ink switch in *Settings → Pen*, all on by default. Turn a tool off if its ink ever flickers or appears in the wrong place while you write.
- **Pencil and highlighter on the fast layer:** they now keep up with the pen too, and their colour blends with the page while you write exactly as it does once the stroke is kept.
- **Smoother hand-over:** when you lift the pen, the page takes the stroke over in the same frame, so nothing blinks and nothing shows twice.
- **Rotation fix:** Kahie now uses Android's newer low-latency library, which fixes the fast layer being drawn turned the wrong way on some devices. It is always on; the switches above are the way back if anything looks wrong.

**Installing:** update inside Kahie from `0.1.0-alpha.21`, or install over an older build by hand; your notebooks are kept. Android 12 (API 31) or newer, 6 GB RAM recommended.

**Not yet verified:** tested on an emulator and desktop only, not on a real tablet. Please check the ink upright and with the tablet turned sideways.
