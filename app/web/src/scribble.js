// Frantic-rubbing detector for the eraser: when the pointer keeps reversing direction in a short time, the
// eraser grows so a few quick scrubs clear the area; it shrinks back once the rubbing calms down.
export const SCRIBBLE_MAX = 2.5;      // the eraser never grows beyond this many times its size
const WINDOW_MS = 600;                // how far back reversals are counted
const REVERSALS = 4;                  // direction changes within the window that count as frantic
const MIN_STEP = 4;                   // px: smaller moves are jitter, not a direction
const GROW = 1.04, SHRINK = 0.97;     // per pointer event

export class ScribbleGrow {
  constructor() { this.reset(); }
  reset() { this.scale = 1; this.flips = []; this.dir = null; this.last = null; }
  // Feed one pointer position (screen px, time in ms); returns the current size factor.
  move(x, y, now) {
    if (this.last) {
      const dx = x - this.last[0], dy = y - this.last[1];
      if (Math.hypot(dx, dy) >= MIN_STEP) {
        if (this.dir && dx * this.dir[0] + dy * this.dir[1] < 0) this.flips.push(now);
        this.dir = [dx, dy];
        this.last = [x, y];
      }
    } else this.last = [x, y];
    while (this.flips.length && now - this.flips[0] > WINDOW_MS) this.flips.shift();
    this.scale = this.flips.length >= REVERSALS ? Math.min(SCRIBBLE_MAX, this.scale * GROW) : Math.max(1, this.scale * SHRINK);
    return this.scale;
  }
}
