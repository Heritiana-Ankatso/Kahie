// Extra paper: Seyès, Cornell notes, weekly planner, checklist, meeting notes.
// Each drawer gets the world rectangle to draw (the paper, or the visible part of an infinite canvas) and the paper size
// (null on an infinite canvas). Sizes are CSS pixels at 96 dpi, like the rest of the page, so 1 mm = MM px.

import { t, getLang } from '../i18n.js';

export const MM = 96 / 25.4;
const INK = '#8b93a3';   // labels: quiet, so writing stands out
const RULE = '#cfd8e8';
const line = (x1, y1, x2, y2, c = RULE, wd = 1) => ({ a: [x1, y1], b: [x2, y2], c, wd });
const text = (s, x, y, size = 13, c = INK) => ({ s, x, y, size, c });
const box = (x, y, n, c = '#a9b4c9') => [line(x, y, x + n, y, c, 1.2), line(x + n, y, x + n, y + n, c, 1.2), line(x + n, y + n, x, y + n, c, 1.2), line(x, y + n, x, y, c, 1.2)];

// French school paper: a line every 2 mm (light), every 8 mm (stronger), verticals every 8 mm and a red margin.
export function seyes(rect) {
  const lines = [];
  const { x, y, w, h } = rect;
  const small = 2 * MM, big = 8 * MM;
  if (w > 8000 || h > 8000) return { lines };
  for (let v = Math.ceil(y / small) * small; v <= y + h; v += small) {
    const major = Math.abs(Math.round(v / big) * big - v) < 0.01;
    lines.push(line(x, v, x + w, v, major ? '#aebfe6' : '#e3e9f6', major ? 1 : 0.6));
  }
  for (let v = Math.ceil(x / big) * big; v <= x + w; v += big) lines.push(line(v, y, v, y + h, '#d0d8ee', 0.8));
  const margin = 4 * big;
  if (margin >= x && margin <= x + w) lines.push(line(margin, y, margin, y + h, '#e8a0a0', 1.4));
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

export const PAPERS = { seyes, cornell, planner, checklist, meeting };
