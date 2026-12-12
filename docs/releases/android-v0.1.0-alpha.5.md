Fifth test build of Kahie Android (`0.1.0-alpha.5`), the first one prepared for a full day of use on a tablet.

**New since `0.1.0-alpha.4`**
- **Layers:** *More → Layers*: choose the layer you write on, show or hide, lock, rename, reorder, delete; *Move to layer…* in the selection menu.
- **Drawing aids:** smart guides and snapping while moving or resizing, tangent snapping, set squares (45° and 30/60°), and the instrument stays when you change page.
- **Report a problem:** *More → Report a problem* saves one text file with technical data (versions, memory, storage, timings, crash log) and opens the share sheet. It never contains your notes, titles or sync codes.
- **Long pages:** pages with 250 or more strokes are drawn through a tile cache so they stay smooth.
- **PDF:** *More → Select PDF text* selects words by dragging, with a highlight. Search results on PDF text point at the matching line.
- **Sync:** PDFs over about 15 MB now sync (they are sent in parts). Your relay needs no change.

**Installing:** install over `0.1.0-alpha.4` by hand; your notebooks are kept. Android 12 (API 31) or newer, 6 GB RAM recommended.

**Not yet verified:** all of this was built and tested on a desktop and an emulator only. Please follow `docs/engineering/device-test-day.md` on your tablet: pen latency, long pages, the tile cache, layers, set squares, text recognition, PDF selection, large PDF sync and export. The Malagasy interface text is a draft.
