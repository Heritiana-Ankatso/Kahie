Seventh test build of Kahie Android (`0.1.0-alpha.7`).

**New since `0.1.0-alpha.6`**
- **Stylus draws, finger erases:** once Kahie has seen a stylus, one finger erases like the eraser tool and the stylus draws with the current tool. Two fingers still pan and zoom. Tool options > **One finger, once you use a stylus** lets you choose Erases, Draws or Scrolls the page. Until a stylus is used, a finger draws as before.
- **Palm rejection:** a hand resting on the screen while you write no longer cuts the stroke, erases or scrolls. Kahie ignores palm-sized touches, touches that Android flags as a palm, and fingers that land under the writing hand just before or during a stylus stroke (mirrored when Left-handed is on).

**Installing:** install over `0.1.0-alpha.6` by hand; your notebooks are kept. Android 12 (API 31) or newer, 6 GB RAM recommended.

**Not yet verified:** tested on an emulator and with unit tests only, not on a real tablet.
