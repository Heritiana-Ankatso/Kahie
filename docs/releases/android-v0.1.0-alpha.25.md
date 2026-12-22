Twenty-fifth test build of Kahie Android (`0.1.0-alpha.25`).

**New since `0.1.0-alpha.24`**
- **A resting palm no longer undoes:** a tap counts as a two-finger undo only if it looks like two fingertips, not a hand resting while you write.
- **Redo gesture changed:** redo is no longer a three-finger tap. Hold two fingers still for half a second to one and a half seconds, then lift.
- **Handwriting to text:** the note about downloading a language's model now shows only until that model has been downloaded.
- **Fixed "WorkManager is not initialized properly"** when converting handwriting just after adding the module.

**Installing:** update inside Kahie from `0.1.0-alpha.24`, or install over an older build by hand; your notebooks are kept. Android 12 (API 31) or newer, 6 GB RAM recommended.

**Not yet verified:** tested on an emulator only, not on a real device. The palm thresholds may need tuning.
