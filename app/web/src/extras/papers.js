// Extra paper: wide ruled, squares, millimetre and engineering paper, music staves, weekly planner, checklist, meeting notes.
// The same set, with the same names and measures, as the Android app's paper picker.
// Each drawer gets the world rectangle to draw (the paper, or the visible part of an infinite canvas) and the paper size
// (null on an infinite canvas). Sizes are CSS pixels at 96 dpi, like the rest of the page, so 1 mm = MM px.

import { t, getLang } from '../i18n.js';
import { MM, line, text } from '../papers.js';

export { MM };
const box = (x, y, n, c = '#a9b4c9') => [line(x, y, x + n, y, c, 1.2), line(x + n, y, x + n, y + n, c, 1.2), line(x + n, y + n, x, y + n, c, 1.2), line(x, y + n, x, y, c, 1.2)];

// Lines every `step` from `from` up to `to`: calls each(i, v).
const every = (from, to, step, each) => { for (let i = 0, v = from; v <= to + 0.01; i++, v += step) each(i, v); };
// A page-wide grid, restricted to the rectangle being drawn (the paper, or the visible part of an infinite canvas).
// `style(i)` gives the colour and width of line i; `box` limits the lines to a smaller area (engineering paper has a white margin).
function gridLines(rect, step, style, box = null) {
  const { x, y, w, h } = rect;
  const lines = [];
  if (w > 8000 || h > 8000) return lines;
  const bx0 = box ? box.x0 : -Infinity, bx1 = box ? box.x1 : Infinity, by0 = box ? box.y0 : -Infinity, by1 = box ? box.y1 : Infinity;
  const y0 = Math.max(y, by0), y1 = Math.min(y + h, by1), x0 = Math.max(x, bx0), x1 = Math.min(x + w, bx1);
  const org = box ? box.x0 : 0, orgY = box ? box.y0 : 0;
  for (let i = Math.ceil((x0 - org) / step); org + i * step <= x1 + 0.01; i++) { const [c, wd] = style(i); lines.push(line(org + i * step, y0, org + i * step, y1, c, wd)); }
  for (let i = Math.ceil((y0 - orgY) / step); orgY + i * step <= y1 + 0.01; i++) { const [c, wd] = style(i); lines.push(line(x0, orgY + i * step, x1, orgY + i * step, c, wd)); }
  return lines;
}

// Wide ruled, 8 mm, blank header, pink margin.
export function wide(rect, paper) {
  if (!paper) return { lines: [] };
  const lines = [];
  every(32 * MM, paper.h - 6 * MM, 8 * MM, (i, v) => lines.push(line(0, v, paper.w, v, '#9ed8f0', 1)));
  lines.push(line(24 * MM, 0, 24 * MM, paper.h, '#f08cc8', 1.3));
  return { lines };
}

// Small squares, 5 mm, with a red margin 25 mm in.
export function squares5(rect, paper) {
  const lines = gridLines(rect, 5 * MM, () => ['#b4c6e6', 1]);
  if (paper) lines.push(line(25 * MM, 0, 25 * MM, paper.h, '#e0707a', 1.4));
  return { lines };
}

// Blue millimetre paper: 1 mm lines, stronger every 10 mm.
export function graph(rect) {
  return { lines: gridLines(rect, MM, (i) => (i % 10 === 0 ? ['#b9cbe4', 1] : ['#e4ecf6', 1])) };
}

// Red millimetre paper: 1, 5 and 10 mm lines.
export function graphRed(rect) {
  return { lines: gridLines(rect, MM, (i) => (i % 10 === 0 ? ['#e86a6a', 1.7] : i % 5 === 0 ? ['#f09a9a', 1.2] : ['#f8cbcb', 1])) };
}

// Engineering paper: 2 mm lines, bold every 10 mm, a white margin of 15 mm.
export function graphGrey(rect, paper) {
  const m = 15 * MM;
  const box = paper ? { x0: m, x1: paper.w - m, y0: m, y1: paper.h - m } : null;
  return { lines: gridLines(rect, 2 * MM, (i) => (i % 5 === 0 ? ['#7d838d', 1.4] : ['#cdd1d8', 1]), box) };
}

// Music staves: five lines, a stave every 90 px.
export function music(rect, paper) {
  if (!paper) return { lines: [] };
  const lines = [];
  for (let top = 80; top + 40 < paper.h - 40; top += 90) for (let k = 0; k < 5; k++) lines.push(line(40, top + k * 10, paper.w - 40, top + k * 10, '#9aa3b2', 1));
  return { lines };
}

function dayNames() {
  const f = new Intl.DateTimeFormat(getLang(), { weekday: 'long' });
  // 2024-01-01 was a Monday.
  return Array.from({ length: 7 }, (_, i) => { const s = f.format(new Date(2024, 0, 1 + i)); return s.charAt(0).toUpperCase() + s.slice(1); });
}

export function planner(rect, paper) {
  if (!paper) return { lines: [] };
  const { w, h } = paper;
  const m = 48, top = 110, rows = 7, rh = (h - m - top) / rows, labelW = 128;
  const lines = [line(m + 100, 68, w - m, 68, '#a9b4c9', 1.2), line(m, top, w - m, top, '#8aa0c8', 1.5), line(m + labelW, top, m + labelW, h - m, '#8aa0c8', 1.2)];
  const texts = [text(t('plTitle'), m, 72, 18, '#5d6677')];
  dayNames().forEach((d, i) => {
    const y = top + (i + 1) * rh;
    lines.push(line(m, y, w - m, y));
    texts.push(text(d, m + 8, top + i * rh + 24, 14));
  });
  return { lines, texts };
}

export function checklist(rect, paper) {
  if (!paper) return { lines: [] };
  const { w, h } = paper;
  const m = 56, top = 100, step = 44;
  const lines = [line(m, 76, w - m, 76, '#a9b4c9', 1.2)];
  for (let y = top; y < h - m; y += step) { lines.push(...box(m, y + 8, 18)); lines.push(line(m + 34, y + 26, w - m, y + 26)); }
  return { lines, texts: [text(t('plToDo'), m, 66, 20, '#5d6677')] };
}

export function meeting(rect, paper) {
  if (!paper) return { lines: [] };
  const { w, h } = paper;
  const m = 48, col = Math.round(w * 0.36), lab = 120;
  const lines = [], texts = [];
  [['mtMeeting', 70], ['mtDate', 106], ['mtPeople', 142]].forEach(([k, y]) => {
    texts.push(text(t(k), m, y - 6, 13)); lines.push(line(m + lab, y, w - m, y, '#a9b4c9', 1.2));
  });
  const top = 180, split = Math.round(h * 0.72);
  lines.push(line(m, top, w - m, top, '#8aa0c8', 1.5), line(col, top, col, split, '#8aa0c8', 1.2), line(m, split, w - m, split, '#8aa0c8', 1.5));
  texts.push(text(t('mtAgenda'), m + 4, top + 22), text(t('mtNotes'), col + 12, top + 22), text(t('mtActions'), m + 4, split + 22));
  for (let y = split + 52; y < h - m; y += 38) { lines.push(...box(m + 4, y - 16, 16)); lines.push(line(m + 30, y, w - m, y)); }
  return { lines, texts };
}

export const PAPERS = { wide, squares5, graph, graph_red: graphRed, graph_grey: graphGrey, music, planner, checklist, meeting };
