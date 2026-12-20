// PDF pages as vector backgrounds. A PDF is stored once as bytes (store.js); a page of it is drawn by pdf.js at the
// resolution the screen needs *right now*: the part of the page in view, at the current zoom. Zoom in and the page is
// redrawn sharp, so text and drawings stay crisp at any zoom instead of turning into a blurry picture.
//
//   background = { pdf: <blob id>, n: <page number>, w, h }   w, h: the page's size on the Kahie page (px at 96 dpi)

import * as store from './store.js';

let pdfjsP = null;
function lib() {
  pdfjsP ??= import('../vendor/pdfjs/pdf.min.mjs').then((m) => {
    m.GlobalWorkerOptions.workerSrc = new URL('../vendor/pdfjs/pdf.worker.min.mjs', import.meta.url).href;
    return m;
  });
  return pdfjsP;
}

const docs = new Map(); // blob id -> Promise<PDFDocumentProxy>
export function getDoc(id) {
  if (!docs.has(id)) {
    docs.set(id, (async () => {
      const bytes = await store.getBlob(id);
      if (!bytes) throw new Error('PDF missing: ' + id);
      // pdf.js takes ownership of the buffer it is given, so it gets a copy.
      return (await lib()).getDocument({ data: new Uint8Array(bytes.slice(0)), isEvalSupported: false }).promise;
    })());
    docs.get(id).catch(() => docs.delete(id));
  }
  return docs.get(id);
}

// Size of each page of a PDF in px at 96 dpi (a PDF point is 1/72 inch), and its number of pages.
export async function pdfSizes(data) {
  const doc = await (await lib()).getDocument({ data: new Uint8Array(data.slice(0)), isEvalSupported: false }).promise;
  const sizes = [];
  for (let n = 1; n <= doc.numPages; n++) {
    const vp = (await doc.getPage(n)).getViewport({ scale: 96 / 72 });
    sizes.push({ w: Math.round(vp.width), h: Math.round(vp.height) });
  }
  doc.destroy();
  return sizes;
}

// ----- cache of rendered regions -----
// entry: { key, x, y, w, h, want, canvas }. `want` is the quantised pixels-per-unit it was asked for (the real one can be
// lower when the region is huge), so a lookup never asks again for what it already has.
const MAX_PIXELS = 16e6, CACHE_PIXELS = 80e6;
let entries = [];
const listeners = new Set();
export function onPdfReady(fn) { listeners.add(fn); return () => listeners.delete(fn); }
const notify = () => listeners.forEach((f) => f());

// Round up to a half-octave step, so a small zoom change reuses what is there.
export const quantise = (ps) => 2 ** (Math.ceil(Math.log2(Math.max(ps, 0.05)) * 2 - 1e-9) / 2);
const keyOf = (bg) => bg.pdf + ':' + bg.n;
const covers = (e, r) => e.x <= r.x + 0.5 && e.y <= r.y + 0.5 && e.x + e.w >= r.x + r.w - 0.5 && e.y + e.h >= r.y + r.h - 0.5;
const clip = (r, bg) => {
  const x0 = Math.max(0, r.x), y0 = Math.max(0, r.y), x1 = Math.min(bg.w, r.x + r.w), y1 = Math.min(bg.h, r.y + r.h);
  return x1 > x0 && y1 > y0 ? { x: x0, y: y0, w: x1 - x0, h: y1 - y0 } : null;
};

async function renderRegion(bg, r, want) {
  const doc = await getDoc(bg.pdf);
  const pg = await doc.getPage(bg.n);
  const k = bg.w / pg.getViewport({ scale: 1 }).width;
  let ps = want;
  if (r.w * r.h * ps * ps > MAX_PIXELS) ps = Math.sqrt(MAX_PIXELS / (r.w * r.h));
  const c = document.createElement('canvas');
  c.width = Math.max(1, Math.ceil(r.w * ps));
  c.height = Math.max(1, Math.ceil(r.h * ps));
  const ctx = c.getContext('2d');
  ctx.fillStyle = '#fff';
  ctx.fillRect(0, 0, c.width, c.height);
  const vp = pg.getViewport({ scale: k * ps, offsetX: -r.x * ps, offsetY: -r.y * ps });
  // 'print' intent draws without requestAnimationFrame, so it also finishes in a background tab and when exporting.
  await pg.render({ canvasContext: ctx, viewport: vp, intent: 'print' }).promise;
  return { key: keyOf(bg), x: r.x, y: r.y, w: r.w, h: r.h, want, canvas: c };
}

function store_(entry) {
  entries = entries.filter((e) => !(e.key === entry.key && covers(entry, e) && e.want <= entry.want)); // it replaces what it covers
  entries.push(entry);
  let total = entries.reduce((s, e) => s + e.canvas.width * e.canvas.height, 0);
  while (total > CACHE_PIXELS && entries.length > 1) { const e = entries.shift(); total -= e.canvas.width * e.canvas.height; }
}

const jobs = new Map(); // key -> { timer, running, next }
function schedule(bg, rect, want, delay = 90) {
  const key = keyOf(bg);
  let j = jobs.get(key);
  if (!j) jobs.set(key, (j = { timer: 0, running: false, next: null }));
  j.next = { bg, rect, want };
  if (j.running) return;
  clearTimeout(j.timer);
  j.timer = setTimeout(async function run() {
    const job = j.next; j.next = null; j.running = true;
    try { store_(await renderRegion(job.bg, job.rect, job.want)); notify(); } catch (e) { console.warn('PDF page', e); }
    j.running = false;
    if (j.next) run(); // the view moved on while this one was drawing
  }, delay);
}

// What to draw now for `rect` (a world rectangle) at `ps` device pixels per world unit: an entry that is sharp enough and
// covers it, otherwise the best older one while the right one is drawn (then listeners are told).
export function backdrop(bg, rect, ps) {
  const r = clip(rect, bg);
  if (!r) return null;
  const want = quantise(ps), key = keyOf(bg);
  const mine = entries.filter((e) => e.key === key);
  const good = mine.find((e) => e.want >= want * 0.99 && covers(e, r));
  if (good) { entries = [...entries.filter((e) => e !== good), good]; return good; }
  // Draw the part in view plus a margin, so a little panning does not draw again.
  const m = 0.3 * Math.max(r.w, r.h);
  schedule(bg, clip({ x: r.x - m, y: r.y - m, w: r.w + 2 * m, h: r.h + 2 * m }, bg), want);
  return mine.sort((a, b) => b.want - a.want)[0] || null;
}

// For export: draw exactly `rect` at `ps` and wait for it, so the page that follows finds it ready.
export async function ensureBackdrop(bg, rect, ps) {
  const r = clip(rect, bg);
  if (!r) return;
  const want = quantise(ps), key = keyOf(bg);
  if (entries.some((e) => e.key === key && e.want >= want * 0.99 && covers(e, r))) return;
  store_(await renderRegion(bg, r, want));
}

// A page as a picture at `ps` (for SVG export, where there is no way to keep a PDF page as vectors).
export async function pdfPageToDataUrl(bg, ps = 3) {
  const e = await renderRegion(bg, { x: 0, y: 0, w: bg.w, h: bg.h }, ps);
  return e.canvas.toDataURL('image/jpeg', 0.92);
}

export function clearPdfCache() { entries = []; docs.clear(); }
