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

  draw() { this.thumbs.forEach(([c, p]) => drawThumb(c, p)); this.update(); }

  // The open page changed: redraw its thumbnail soon (not on every stroke).
  touched() {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => { const cur = this.thumbs.find(([, p]) => p === this.editor.page); if (cur) drawThumb(cur[0], cur[1]); this.update(); }, 700);
  }

  makeBox() {
    if (!this.wrap || !pageSize(this.editor.page)) return;
    const box = this.box = h('div', { class: 'ps-box', title: t('viewport') });
    let grab = null;
    box.addEventListener('pointerdown', (e) => {
      if (box.hidden) return;
      const r = box.getBoundingClientRect();
      grab = [e.clientX - (r.left + r.width / 2), e.clientY - (r.top + r.height / 2)];
      box.setPointerCapture(e.pointerId);
      e.preventDefault(); e.stopPropagation();
    });
    box.addEventListener('pointermove', (e) => {
      if (!grab) return;
      const r = this.wrap.getBoundingClientRect();
      this.editor.centerOnFraction((e.clientX - grab[0] - r.left) / r.width, (e.clientY - grab[1] - r.top) / r.height);
    });
    const end = () => { grab = null; };
    box.addEventListener('pointerup', end);
    box.addEventListener('pointercancel', end);
    this.wrap.append(box);
  }

  // Follow the editor's view (called after each render).
  update() {
    const box = this.box;
    if (!box) return;
    const v = this.editor.viewFractions();
    const whole = !v || (v[2] - v[0] > 0.98 && v[3] - v[1] > 0.98);
    box.hidden = whole;
    if (whole) return;
    Object.assign(box.style, { left: v[0] * 100 + '%', top: v[1] * 100 + '%', width: (v[2] - v[0]) * 100 + '%', height: (v[3] - v[1]) * 100 + '%' });
  }
}

function drawThumb(canvas, page) {
  const r = exportRect(page);
  const k = W / r.w, H = Math.min(160, Math.round(r.h * k));
  const dpr = window.devicePixelRatio || 1;
  canvas.width = W * dpr; canvas.height = H * dpr;
  canvas.style.width = W + 'px'; canvas.style.height = H + 'px';
  const ctx = canvas.getContext('2d');
  ctx.setTransform(k * dpr, 0, 0, k * dpr, -r.x * k * dpr, -r.y * k * dpr);
  drawPage(ctx, page, { visible: r, scale: k, paperShadow: false });
}
