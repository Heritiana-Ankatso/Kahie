// The default app's papers beyond blank, ruled, squared and dotted: Seyès (the French school's) and Cornell notes.
// Same measures as the Android app's. Each drawer gets the world rectangle to draw (the paper, or the visible part of an
// infinite canvas) and the paper size (null on an infinite canvas), and returns { lines, texts }. Sizes are CSS pixels at
// 96 dpi, like the rest of the page, so 1 mm = MM px. The optional extras (src/extras/papers.js) build on the same helpers.

import { t } from './i18n.js';

export const MM = 96 / 25.4;
export const INK = '#8b93a3';   // labels: quiet, so writing stands out
export const RULE = '#cfd8e8';
export const line = (x1, y1, x2, y2, c = RULE, wd = 1) => ({ a: [x1, y1], b: [x2, y2], c, wd });
export const text = (s, x, y, size = 13, c = INK) => ({ s, x, y, size, c });

// French school paper, as on a real cahier (and as on Android): 8 mm squares divided into 2 mm lines, the verticals starting
// at the red margin four squares in. Heavy lines sit at 16 mm + 8 mm × k.
export function seyes(rect, paper) {
  const { x, y, w, h } = rect;
  if (w > 8000 || h > 8000) return { lines: [] };
  const lines = [];
  const first = 16 * MM, square = 8 * MM, margin = 32 * MM;
  const top = paper ? first - 6 * MM : y;
  const bottom = paper ? first + 4 * MM + Math.max(0, Math.round((paper.h - 8 * MM - (first + 4 * MM)) / square)) * square : y + h;
  const x1 = x + w;
  if (paper) {
    for (let i = 0, v = top; v <= bottom + 0.01; i++, v += 2 * MM) if (i % 4 !== 3) lines.push(line(0, v, paper.w, v, '#d3dbf0', 1));
    for (let v = first; v <= bottom + 0.01; v += square) lines.push(line(0, v, paper.w, v, '#9fafd9', 1.2));
    for (let v = margin + square; v <= paper.w; v += square) lines.push(line(v, 0, v, paper.h, '#d3dbf0', 1));
    lines.push(line(margin, 0, margin, paper.h, '#e0707a', 1.4));
    return { lines };
  }
  // Infinite canvas: the same ruling, everywhere.
  for (let v = Math.ceil(y / (2 * MM)) * 2 * MM, i = Math.round(v / (2 * MM)); v <= y + h; v += 2 * MM, i++) {
    const heavy = Math.abs(Math.round((v - first) / square) * square + first - v) < 0.01;
    if (heavy) lines.push(line(x, v, x1, v, '#9fafd9', 1.2)); else if (((i % 4) + 4) % 4 !== 3) lines.push(line(x, v, x1, v, '#d3dbf0', 1));
  }
  for (let v = Math.ceil(x / square) * square; v <= x1; v += square) lines.push(line(v, y, v, y + h, '#d3dbf0', 1));
  return { lines };
}

export function cornell(rect, paper) {
  if (!paper) return { lines: [] };
  const { w, h } = paper;
  const top = 96, bottom = h - 170, cue = Math.round(w * 0.26);
  const lines = [line(0, top, w, top, '#8aa0c8', 1.5), line(0, bottom, w, bottom, '#8aa0c8', 1.5), line(cue, top, cue, bottom, '#8aa0c8', 1.5)];
  for (let v = top + 32; v < bottom; v += 32) lines.push(line(cue, v, w, v, '#e3e9f5'));
  return { lines, texts: [text(t('cornellCues'), 16, top + 24), text(t('cornellNotes'), cue + 16, top + 24), text(t('cornellSummary'), 16, bottom + 26)] };
}

export const BASIC_PAPERS = { seyes, cornell };
