// The page panel docked at the left of the editor on wide screens: a thumbnail per page (the open one outlined)
// and, on the open page, a box showing the part of the page in view. Drag the box to move the view
// (it matches the Android page panel). The box needs a sheet with a fixed size, so an endless page has none.
import { h } from './ui.js';
import { t } from './i18n.js';
import { drawPage, pageSize } from './render.js';
import { exportRect } from './export.js';
import { onMathReady } from './mathtex.js';
import { onPdfReady } from './pdfbg.js';

const W = 96;

export class PagePanel {
  // pages: the notebook's pages in order (the open one is replaced by `editor.page`, which is live); onOpen(id)
  constructor(editor, pages, onOpen) {
    this.editor = editor;
    this.cleanup = [];
    this.box = null;
    this.thumbs = [];
    this.el = h('aside', { class: 'page-side', 'aria-label': t('pages') });
    const list = h('div', { class: 'ps-list' });
    pages.forEach((p, i) => {
      const cur = p.id === editor.page.id;
      const page = cur ? editor.page : p;
      const c = h('canvas', { class: 'thumb' });
      this.thumbs.push([c, page]);
      const wrap = h('div', { class: 'ps-card' + (cur ? ' current' : '') }, c);
      if (cur) this.wrap = wrap;
      list.append(
        h('button', { class: 'ps-btn', 'aria-label': `${t('page')} ${i + 1}`, 'aria-current': cur ? 'page' : null, onclick: () => { if (!cur) onOpen(p.id); } }, wrap),
        h('span', { class: 'ps-num', 'aria-hidden': 'true' }, String(i + 1)));
    });
    this.el.append(list);
    this.draw();
    this.cleanup.push(onMathReady(() => this.draw()), onPdfReady(() => this.draw()));
    this.makeBox();
    this.update();
    requestAnimationFrame(() => this.wrap?.scrollIntoView({ block: 'nearest' }));
  }

  destroy() { clearTimeout(this.timer); this.cleanup.forEach((f) => f()); }

  draw() { this.thumbs.forEach(([c, p]) => this.drawOne(c, p)); this.update(); }

  // The open page's thumbnail shows the sheet or, on an endless page, its content together with where the view is.
  drawOne(c, p) {
    if (p !== this.editor.page) return drawThumb(c, p, null);
    let a = exportRect(p);
    if (!pageSize(p)) {
      const v = this.editor.viewRect();
      if (v) {
        const x0 = Math.min(a.x, v.x - 24), y0 = Math.min(a.y, v.y - 24), x1 = Math.max(a.x + a.w, v.x + v.w + 24), y1 = Math.max(a.y + a.h, v.y + v.h + 24);
        a = { x: x0, y: y0, w: x1 - x0, h: y1 - y0 };
      }
    }
    this.area = a;
    drawThumb(c, p, a);
  }

  // The open page changed: redraw its thumbnail soon (not on every stroke).
  touched() {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.redrawOpen(), 700);
  }

  redrawOpen() {
    const cur = this.thumbs.find(([, p]) => p === this.editor.page);
    if (cur) this.drawOne(cur[0], cur[1]);
    this.update();
  }

  makeBox() {
    if (!this.wrap) return;
    const box = this.box = h('div', { class: 'ps-box', title: t('viewport') });
    let grab = null;
    box.addEventListener('pointerdown', (e) => {
      if (box.hidden) return;
      const r = box.getBoundingClientRect();
      this.dragging = true;
      grab = [e.clientX - (r.left + r.width / 2), e.clientY - (r.top + r.height / 2)];
      box.setPointerCapture(e.pointerId);
      e.preventDefault(); e.stopPropagation();
    });
    box.addEventListener('pointermove', (e) => {
      if (!grab) return;
      const r = this.wrap.getBoundingClientRect(), a = this.area;
      const c = (v) => Math.max(0, Math.min(1, v));
      this.editor.centerOn(a.x + c((e.clientX - grab[0] - r.left) / r.width) * a.w, a.y + c((e.clientY - grab[1] - r.top) / r.height) * a.h);
    });
    const end = () => { if (!grab) return; grab = null; this.dragging = false; this.redrawSoon(); };
    box.addEventListener('pointerup', end);
    box.addEventListener('pointercancel', end);
    this.wrap.append(box);
  }

  redrawSoon() {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.redrawOpen(), 400);
  }

  // Follow the editor's view (called after each render).
  update() {
    const box = this.box, a = this.area, v = this.editor.viewRect();
    if (!box || !a || !v) return;
    // On an endless page the thumbnail follows the view once it has left the area drawn (and not while dragging).
    if (!pageSize(this.editor.page) && !this.dragging && (v.x < a.x || v.y < a.y || v.x + v.w > a.x + a.w || v.y + v.h > a.y + a.h)) {
      this.redrawSoon();
    }
    const x0 = Math.max(0, (v.x - a.x) / a.w), y0 = Math.max(0, (v.y - a.y) / a.h);
    const x1 = Math.min(1, (v.x + v.w - a.x) / a.w), y1 = Math.min(1, (v.y + v.h - a.y) / a.h);
    const whole = x1 <= x0 || y1 <= y0 || (x1 - x0 > 0.98 && y1 - y0 > 0.98);
    box.hidden = whole;
    if (whole) return;
    Object.assign(box.style, { left: x0 * 100 + '%', top: y0 * 100 + '%', width: (x1 - x0) * 100 + '%', height: (y1 - y0) * 100 + '%' });
  }
}

function drawThumb(canvas, page, area) {
  const r = area || exportRect(page);
  const k = W / r.w, H = Math.min(160, Math.round(r.h * k));
  const dpr = window.devicePixelRatio || 1;
  canvas.width = W * dpr; canvas.height = H * dpr;
  canvas.style.width = W + 'px'; canvas.style.height = H + 'px';
  const ctx = canvas.getContext('2d');
  ctx.setTransform(k * dpr, 0, 0, k * dpr, -r.x * k * dpr, -r.y * k * dpr);
  drawPage(ctx, page, { visible: r, scale: k, paperShadow: false });
}
