// Page editor: canvas view, stylus/touch/mouse input, tools, selection, inline editors.

import { t } from './i18n.js';
import { sizePicker, h, modal, menu, toast, pickFile, readAsDataURL, confirmBox, showHelp, choiceGroup } from './ui.js';
import { icon } from './icons.js';
import { History, opAdd, opRemove, opUpdate, opBatch, uid, itemBounds, interpPoints, translateItem, rectsIntersect, unionBounds, TEMPLATES } from './model.js';
import { ScribbleGrow } from './scribble.js';
import { finishPoints, hitPolyline, segmentHitsPolyline, erasePieces } from './ink.js';
import { recognize } from './shapes.js';
import { sizesOf, currentSize, toolKey, toMm, setSizesMm, resetSizes, SIZE_MM } from './sizes.js';
import { barColors, addCustom, setAt, customMax, MAX_CUSTOM } from './palette.js';
import { stripIds, usable, byCategory, pushRecent, PROFILES, PROFILE_IDS } from './tools.js';
import { drawPage, drawItem, drawWetSegment, drawStroke, pageSize, textHeight, setImageLoadHandler, extraTemplateNames } from './render.js';
import { onMathReady, texToSvg } from './mathtex.js';
import { onPdfReady } from './pdfbg.js';
import { compile } from './expr.js';
import { PagePanel } from './pagepanel.js';
import { pageToPngBlob, pageToJpegBlob, pageToSvg, download, safeName, printPages } from './export.js';

export const COLORS = ['#1d1d1f', '#2b59c3', '#d1495b', '#2a9d8f', '#e09f3e'];
const HL_COLORS = ['#ffe066', '#9be564', '#7cc6fe', '#ff99c8', '#ffb86b'];
const MATH_SNIPPETS = ['\\frac{a}{b}', '\\sqrt{x}', 'x^{2}', 'x_{n}', '\\int_{a}^{b}', '\\sum_{k=1}^{n}', '\\lim_{x\\to 0}', '\\pi', '\\le', '\\ge', '\\ne', '\\infty', '\\to', '\\vec{u}', '\\in', '\\mathbb{R}'];

export class Editor {
  constructor(root, { page, notebook, pageIds, pages = null, settings, saveSettings, save, back, goto, addPage, extras = null, openExtras = null }) {
    Object.assign(this, { root, page, notebook, pageIds, pages, settings, saveSettings, saveFn: save, back, goto, addPage, openExtras });
    this.history = new History(page);
    this.view = { s: 1, ox: 0, oy: 0 };
    this.tool = settings.tool || 'pen';
    this.sel = new Set();
    this.action = null;
    this.pointers = new Map();
    this.hidden = new Set();
    this.inline = null;
    this.dirty = false;
    this.ext = extras ? extras.create(this) : null; // the optional Kahie Extras, when downloaded
    this.build();
    this.ext?.attach?.();
    this.cleanup = [];
    this.cleanup.push(onMathReady(() => this.requestRender()));
    setImageLoadHandler(() => this.requestRender());
    const ro = new ResizeObserver(() => this.resize());
    ro.observe(this.stage);
    this.cleanup.push(() => ro.disconnect());
    this.cleanup.push(onPdfReady(() => this.requestRender())); // a PDF page redrawn sharp for this zoom
    const onKey = (e) => this.onKey(e);
    const onKeyUp = (e) => { if (e.code === 'Space') this.spaceDown = false; };
    document.addEventListener('keydown', onKey);
    document.addEventListener('keyup', onKeyUp);
    this.cleanup.push(() => { document.removeEventListener('keydown', onKey); document.removeEventListener('keyup', onKeyUp); });
    const onPaste = (e) => this.onPaste(e);
    document.addEventListener('paste', onPaste);
    this.cleanup.push(() => document.removeEventListener('paste', onPaste));
    this.stage.addEventListener('dragover', (e) => { if ([...(e.dataTransfer?.types || [])].includes('Files')) e.preventDefault(); });
    this.stage.addEventListener('drop', (e) => this.onDrop(e));
    const onHide = () => { if (document.visibilityState === 'hidden') this.flush(); };
    document.addEventListener('visibilitychange', onHide);
    window.addEventListener('pagehide', onHide);
    this.cleanup.push(() => { document.removeEventListener('visibilitychange', onHide); window.removeEventListener('pagehide', onHide); });
    this.resize(true);
  }

  destroy() {
    this.commitInline();
    this.flush();
    this.ext?.dispose?.();
    this.cleanup.forEach((f) => f());
    this.stripFades?.disconnect();
    this.panel?.destroy();
    setImageLoadHandler(() => {});
  }

  // ---------- layout ----------
  build() {
    this.titleInput = h('input', {
      class: 'page-title', value: this.page.title, placeholder: t('untitled'), 'aria-label': t('pageTitle'),
      onchange: () => { this.page.title = this.titleInput.value.trim(); this.markDirty(); },
      onkeydown: (e) => { if (e.key === 'Enter') e.target.blur(); },
    });
    this.toolbar = h('div', { class: 'toolbar', role: 'toolbar', 'aria-label': t('tools') });
    this.status = h('span', { class: 'save-status', 'aria-live': 'polite', 'data-s': '' }, h('span', { class: 'dot', 'aria-hidden': 'true' }), h('span', { class: 'lbl' }));
    this.pageNav = h('div', { class: 'page-nav' });
    const top = h('header', { class: 'editor-top' },
      h('button', { class: 'icon-btn back-btn', title: t('back'), 'aria-label': t('back'), html: icon('back'), onclick: () => this.back() }),
      h('label', { class: 'title-wrap' }, h('span', { class: 'nb-name' }, this.notebook.title), this.titleInput), // label: the whole block is the tap target
      this.status, this.pageNav);
    this.wet = h('canvas', { class: 'wet' });
    this.main = h('canvas', { class: 'main' });
    this.overlay = h('div', { class: 'overlay' });
    this.stage = h('div', { class: 'stage', tabindex: '0', 'aria-label': t('page') }, this.main, this.wet, this.overlay);
    this.panel = this.pages ? new PagePanel(this, this.pages, (id) => this.goto(id)) : null;
    this.root.append(top, this.toolbar, h('div', { class: 'editor-body' }, ...(this.panel ? [this.panel.el] : []), this.stage));
    this.ctx = this.main.getContext('2d');
    // The wet layer is a transparent canvas under the overlay, so it must be an ordinary 2D context.
    // A desynchronized (low-latency) context may skip compositing with what lies below it: on some Android
    // phones (seen in Brave) the whole page then turned black at the first touch. See tests/canvas.test.mjs.
    this.wctx = this.wet.getContext('2d');
    for (const ev of ['pointerdown', 'pointermove', 'pointerup', 'pointercancel']) this.stage.addEventListener(ev, (e) => this['on' + ev](e));
    this.stage.addEventListener('wheel', (e) => this.onWheel(e), { passive: false });
    this.stage.addEventListener('contextmenu', (e) => e.preventDefault());
    this.stage.addEventListener('pointerleave', (e) => { if (!this.action && this.tool === 'eraser') this.clearWet(); this.ext?.hover?.(e, null, null); });
    this.stage.addEventListener('dblclick', (e) => this.onDouble(e));
    this.renderToolbar();
    this.renderPageNav();
  }

  renderPageNav() {
    const i = this.pageIds.indexOf(this.page.id);
    this.pageNav.replaceChildren(
      h('button', { class: 'icon-btn', title: t('prevPage'), 'aria-label': t('prevPage'), html: icon('prev'), disabled: i <= 0, onclick: () => this.goto(this.pageIds[i - 1]) }),
      h('span', { class: 'page-count' }, `${i + 1} / ${this.pageIds.length}`),
      h('button', { class: 'icon-btn', title: t('nextPage'), 'aria-label': t('nextPage'), html: icon('next'), disabled: i >= this.pageIds.length - 1, onclick: () => this.goto(this.pageIds[i + 1]) }),
      h('button', { class: 'icon-btn', title: t('addPageAfter'), 'aria-label': t('addPageAfter'), html: icon('plus'), onclick: () => this.addPage(this.page) }),
    );
  }

  renderToolbar() {
    const adv = this.settings.mode === 'advanced';
    // The strip: the profile's tools plus the latest others used, gathered by category (see tools.js). Everything else is in the panel.
    const defs = this.usableDefs();
    const ids = stripIds({ profile: this.settings.profile, defs, active: this.tool, recent: this.settings.recent });
    const items = [];
    let lastCat = null;
    for (const id of ids) {
      const d = defs.find((x) => x.id === id);
      if (lastCat && d.cat !== lastCat) items.push(h('span', { class: 'tb-sep', role: 'separator' }));
      lastCat = d.cat;
      items.push(this.defButton(d));
    }
    const panelBtn = h('button', {
      class: 'tool tools-btn', title: t('allTools'), 'aria-label': t('allTools'), 'aria-haspopup': 'dialog', html: icon('toolbox'),
      onclick: (e) => this.openToolPanel(e.currentTarget),
    });
    const group1 = h('div', { class: 'tb-group', role: 'group' }, items, panelBtn);

    const isHl = this.tool === 'highlighter';
    const colorsNow = barColors(this.settings, isHl);
    const cur = this.currentColor();
    // A tap uses a colour; a long press (or right click) changes it: a basic one is redefined, a custom one replaced.
    const swatch = (c, i) => {
      let timer = null, held = false;
      const edit = () => { held = true; this.pickColor(c, (v) => { setAt(this.settings, isHl, i, v); this.setColor(v); }); };
      return h('button', {
        class: 'swatch' + (c === cur ? ' active' : ''), style: { '--c': c }, title: t('color') + ' ' + c + ' · ' + t('colorHold'), 'aria-label': t('color') + ' ' + c, 'aria-pressed': String(c === cur),
        onclick: () => { if (held) { held = false; return; } this.setColor(c); },
        oncontextmenu: (e) => { e.preventDefault(); edit(); },
        onpointerdown: () => { held = false; timer = setTimeout(edit, 600); },
        onpointerup: () => clearTimeout(timer), onpointerleave: () => clearTimeout(timer), onpointercancel: () => clearTimeout(timer),
      });
    };
    const colors = h('div', { class: 'tb-group colors' }, colorsNow.map(swatch), adv ? h('label', { class: 'swatch custom', title: t('customColor') },
      h('input', { type: 'color', value: cur, 'aria-label': t('customColor'), oninput: (e) => { this.settings[isHl ? 'hlColor' : 'color'] = e.target.value; }, onchange: (e) => this.setColor(e.target.value) })) : null,
    adv ? h('button', { class: 'swatch capture', type: 'button', title: t('captureColor'), 'aria-label': t('captureColor'), onclick: () => this.captureColor(),
      html: '<svg class="icon" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m2 22 1-1h3l9-9"/><path d="M3 21v-3l9-9"/><path d="m15 6 3.4-3.4a2.1 2.1 0 1 1 3 3L18 9l.4.4a2.1 2.1 0 1 1-3 3l-3.8-3.8a2.1 2.1 0 1 1 3-3l.4.4Z"/></svg>' }) : null);

    const wt = sizesOf(this.settings, this.tool);
    const curW = this.currentWidth();
    // The eraser's two ways of working: whole strokes (the default) or only the part you rub.
    const eraserModes = this.tool === 'eraser' ? h('div', { class: 'tb-group erase-modes', role: 'group', 'aria-label': t('eraseMode') }, ['stroke', 'part'].map((m) => h('button', {
      class: 'chip' + (this.eraserMode() === m ? ' active' : ''), type: 'button', 'aria-pressed': String(this.eraserMode() === m),
      title: t(m === 'part' ? 'erasePartHint' : 'eraseWholeHint'),
      onclick: () => { this.settings.eraserMode = m; this.saveSettings(); this.renderToolbar(); },
    }, t(m === 'part' ? 'erasePart' : 'eraseWhole')))) : null;
    const sizeNames = [t('small'), t('medium'), t('large')];
    const widths = h('div', { class: 'tb-group widths' }, wt.map((w, i) => {
      let timer = null, held = false;
      const edit = () => { held = true; this.editSizes(); };
      const on = Math.abs(w - curW) < 1e-6;
      return h('button', {
        class: 'width-btn' + (on ? ' active' : ''), title: sizeNames[i] + ' · ' + toMm(w) + ' mm · ' + t('sizeHold'), 'aria-label': sizeNames[i] + ', ' + toMm(w) + ' mm', 'aria-pressed': String(on),
        onclick: () => { if (held) { held = false; return; } this.setWidth(w); },
        oncontextmenu: (e) => { e.preventDefault(); edit(); },
        onpointerdown: () => { held = false; timer = setTimeout(edit, 600); },
        onpointerup: () => clearTimeout(timer), onpointerleave: () => clearTimeout(timer), onpointercancel: () => clearTimeout(timer),
      }, h('span', { class: 'dot', style: { width: 4 + i * 5 + 'px', height: 4 + i * 5 + 'px' } }));
    }));

    this.undoBtn = h('button', { class: 'tool', title: t('undo') + ' (Ctrl+Z)', 'aria-label': t('undo'), 'aria-keyshortcuts': 'Control+Z', html: icon('undo'), onclick: () => this.undo() });
    this.redoBtn = h('button', { class: 'tool', title: t('redo') + ' (Ctrl+Shift+Z)', 'aria-label': t('redo'), 'aria-keyshortcuts': 'Control+Shift+Z', html: icon('redo'), onclick: () => this.redo() });
    const more = h('button', { class: 'tool', title: t('more'), 'aria-label': t('more'), html: icon('more'), onclick: (e) => this.openMenu(e.currentTarget) });
    const fit = this.fitBtn = h('button', { class: 'tool fit-btn', title: t('fitPage') + ' (0)', 'aria-label': t('fitPage'), 'aria-keyshortcuts': '0', html: icon('fit'), onclick: () => { this.fit(true); } });
    // A toggle with a constant label ("Advanced"), so its visible text is its accessible name and its state is aria-pressed.
    const modeBtn = h('button', { class: 'mode-btn' + (adv ? ' active' : ''), type: 'button', 'aria-pressed': String(adv), title: t('mode') + ': ' + (adv ? t('advanced') : t('simple')),
      onclick: () => this.toggleMode() }, h('span', { html: icon(adv ? 'check' : 'sparkle', 16) }), t('advanced'));
    // Tools and style (colours, widths) are two strips that scroll with fade cues only when the screen is too narrow;
    // undo/redo, fit, more and the mode switch stay pinned. layoutToolbar() picks one row, two rows, or the toolbar inside the top bar.
    const prev = [...this.toolbar.querySelectorAll('.tb-scroll')].map((s) => s.scrollLeft);
    const toolsStrip = h('div', { class: 'tb-scroll tb-tools' }, group1);
    const growBtn = this.tool === 'eraser' ? h('button', {
      class: 'chip' + (this.eraserGrows() ? ' active' : ''), type: 'button', 'aria-pressed': String(this.eraserGrows()),
      title: t('eraseGrowHint'),
      onclick: () => { this.settings.eraserGrow = !this.eraserGrows(); this.saveSettings(); this.renderToolbar(); },
    }, t('eraseGrow')) : null;
    const styleStrip = h('div', { class: 'tb-scroll tb-style', role: 'group', 'aria-label': t('style') }, colors, widths, eraserModes, growBtn);
    const pin = h('div', { class: 'tb-pin' }, h('div', { class: 'tb-group' }, this.undoBtn, this.redoBtn, fit, more));
    this.toolbar.replaceChildren(toolsStrip, styleStrip, pin, modeBtn);
    this.stripFades?.disconnect();
    this.stripFades = new ResizeObserver(() => { this.layoutToolbar(); [toolsStrip, styleStrip].forEach(fades); });
    [toolsStrip, styleStrip].forEach((s, i) => {
      s.scrollLeft = prev[i] || 0;
      s.addEventListener('scroll', () => fades(s), { passive: true });
      this.stripFades.observe(s);
    });
    this.stripFades.observe(this.root);
    this.layoutToolbar();
    [toolsStrip, styleStrip].forEach(fades);
    const act = toolsStrip.querySelector('.tool.active');
    if (act && (act.offsetLeft < toolsStrip.scrollLeft || act.offsetLeft + act.offsetWidth > toolsStrip.scrollLeft + toolsStrip.clientWidth)) toolsStrip.scrollLeft = Math.max(0, act.offsetLeft - 40);
    this.updateHistoryButtons();
  }

  // Measure the natural width of the toolbar and choose a layout that shows every control without scrolling when possible:
  // "one-row" (top bar and toolbar share a row, wide screens), default (toolbar on its own row) or "stacked" (two toolbar rows).
  layoutToolbar() {
    const tb = this.toolbar, root = this.root;
    if (!tb.isConnected) return;
    const gap = 8;
    const natural = (el) => (el.classList.contains('tb-scroll')
      ? [...el.children].reduce((s, c) => s + c.offsetWidth, 0) + gap * Math.max(0, el.children.length - 1)
      : el.offsetWidth);
    const parts = [...tb.children].filter((c) => getComputedStyle(c).display !== 'none');
    const need = parts.reduce((s, c) => s + natural(c), 0) + gap * (parts.length - 1);
    const W = root.clientWidth;
    const head = root.querySelector('.editor-top');
    // The save status is counted as its dot only (its label is hidden in one-row), so the choice cannot flip-flop.
    const others = head ? [...head.children].filter((c) => !c.matches('.title-wrap, .save-status')).reduce((s, c) => s + c.offsetWidth + gap, 0) + 24 : 0;
    const one = W >= 1000 && need + others + 140 + 32 <= W; // 140: smallest useful title column
    root.classList.toggle('one-row', one);
    tb.classList.toggle('stacked', !one && need + 16 > W);
  }

  // ---------- tools by category and level (tools.js) ----------
  // Every tool the editor offers: { id, cat, level, kind: 'tool' | 'toggle' | 'action', label, key, icon, active(), run() }.
  allDefs() {
    const toggleShapes = () => { this.settings.autoShapes = !this.settings.autoShapes; this.saveSettings(); this.renderToolbar(); toast(t(this.settings.autoShapes ? 'shapesOn' : 'shapesOff')); };
    const defs = [
      { id: 'pen', cat: 'write', level: 1, kind: 'tool', key: 'P' },
      { id: 'highlighter', cat: 'write', level: 1, kind: 'tool', key: 'H' },
      { id: 'eraser', cat: 'erase', level: 1, kind: 'tool', key: 'E' },
      { id: 'select', cat: 'erase', level: 1, kind: 'tool', key: 'V' },
      { id: 'hand', cat: 'erase', level: 2, kind: 'tool' },
      { id: 'text', cat: 'insert', level: 1, kind: 'tool', key: 'T' },
      { id: 'image', cat: 'insert', level: 2, kind: 'action', run: () => this.insertImage() },
      { id: 'math', cat: 'maths', level: 2, kind: 'tool', key: 'M' },
      { id: 'plot', cat: 'maths', level: 2, kind: 'tool', key: 'G' },
      { id: 'shapes', cat: 'maths', level: 2, kind: 'toggle', icon: 'wand', active: () => !!this.settings.autoShapes, run: toggleShapes },
    ].map((d) => ({ icon: d.id, label: t(d.id), ...d }));
    return [...defs, ...(this.ext?.defs?.() || [])];
  }
  usableDefs() { return usable(this.allDefs(), this.settings.mode === 'advanced' ? 'advanced' : 'simple'); }

  isDefActive(d) { return d.kind === 'tool' ? this.tool === d.id : d.kind === 'toggle' ? !!d.active?.() : false; }

  runDef(d) {
    if (d.kind === 'tool') this.setTool(d.id);
    else { d.run(); this.noteRecent(d.id); this.renderToolbar(); }
  }

  noteRecent(id) {
    this.settings.recent = pushRecent(this.settings.recent, id);
    this.saveSettings();
  }

  defButton(d) {
    const on = this.isDefActive(d);
    return h('button', {
      class: 'tool' + (d.kind === 'toggle' ? ' toggle' : '') + (on ? ' active' : ''), type: 'button',
      title: d.label + (d.key ? ` (${d.key})` : ''), 'aria-label': d.label, 'aria-keyshortcuts': d.key || null,
      'aria-pressed': d.kind === 'action' ? null : String(on), html: d.iconHtml || icon(d.icon), onclick: () => this.runDef(d),
    });
  }

  // The panel of every tool available, by category, basic ones first. Also where the way of working is chosen.
  openToolPanel(anchor) {
    document.querySelectorAll('.tool-panel').forEach((m) => m.remove());
    const adv = this.settings.mode === 'advanced';
    const all = this.allDefs();
    const groups = byCategory(usable(all, adv ? 'advanced' : 'simple'));
    const hiddenAdvanced = !adv && all.some((d) => d.level === 2);
    const catLabel = { write: 'cWrite', erase: 'cErase', insert: 'cInsert', maths: 'cMaths', geometry: 'cGeometry', present: 'cPresent' };
    const profileKey = { notes: 'pNotes', maths: 'pMaths', teach: 'pTeach', sketch: 'pSketch' };
    let panel;
    const close = () => { panel.remove(); document.removeEventListener('pointerdown', off, true); document.removeEventListener('keydown', onKey, true); anchor.focus?.(); };
    const off = (e) => { if (!panel.contains(e.target) && !anchor.contains(e.target)) { panel.remove(); document.removeEventListener('pointerdown', off, true); document.removeEventListener('keydown', onKey, true); } };
    const onKey = (e) => { if (e.key === 'Escape') { e.stopPropagation(); close(); } };
    const item = (d) => h('button', {
      class: 'tp-item' + (this.isDefActive(d) ? ' active' : ''), type: 'button', 'aria-pressed': d.kind === 'action' ? null : String(this.isDefActive(d)),
      onclick: () => { close(); this.runDef(d); },
    }, h('span', { class: 'tp-ico', html: d.iconHtml || icon(d.icon, 20) }), h('span', { class: 'tp-name' }, d.label),
    d.level === 3 ? h('span', { class: 'tp-tag' }, t('tagExtra')) : null, d.key ? h('kbd', {}, d.key) : null);
    panel = h('div', { class: 'tool-panel', role: 'dialog', 'aria-label': t('allTools') },
      h('div', { class: 'tp-profiles', role: 'group', 'aria-label': t('toolsSetup') }, h('span', { class: 'tp-lead' }, t('toolsSetup')),
        PROFILE_IDS.map((p) => h('button', {
          class: 'chip' + (this.settings.profile === p ? ' active' : ''), type: 'button', 'aria-pressed': String(this.settings.profile === p),
          onclick: () => { close(); this.applyProfile(p); },
        }, t(profileKey[p])))),
      groups.map((g) => h('section', { class: 'tp-cat' }, h('h3', {}, t(catLabel[g.cat])), h('div', { class: 'tp-grid' }, g.items.map(item)))),
      this.ext?.optionsEl ? h('section', { class: 'tp-cat' }, h('h3', {}, t('cOptions')), this.ext.optionsEl()) : null,
      hiddenAdvanced ? h('button', { class: 'tp-link', type: 'button', onclick: () => { close(); this.toggleMode(); } }, t('showAdvanced')) : null,
      !this.ext && this.openExtras ? h('button', { class: 'tp-link', type: 'button', onclick: () => { close(); this.openExtras(); } }, t('getExtras')) : null);
    document.body.appendChild(panel);
    const r = anchor.getBoundingClientRect();
    const w = panel.offsetWidth, hh = panel.offsetHeight;
    panel.style.left = Math.max(8, Math.min(window.innerWidth - w - 8, r.left)) + 'px';
    panel.style.top = Math.max(8, Math.min(window.innerHeight - hh - 8, r.bottom + 6)) + 'px';
    setTimeout(() => document.addEventListener('pointerdown', off, true), 0);
    document.addEventListener('keydown', onKey, true);
    (panel.querySelector('.tp-item.active') || panel.querySelector('.tp-item'))?.focus();
  }

  // A profile sets the toolbar's tools and the level (Advanced or not); nothing is lost: the panel still lists every tool.
  applyProfile(id) {
    const p = PROFILES[id];
    if (!p) return;
    this.settings.profile = id;
    this.settings.mode = p.mode;
    this.saveSettings();
    const stillThere = this.usableDefs().some((d) => d.id === this.tool);
    if (!stillThere) this.setTool('pen'); else this.renderToolbar();
  }

  toggleMode() {
    this.settings.mode = this.settings.mode === 'advanced' ? 'simple' : 'advanced';
    if (this.settings.mode === 'simple' && ['math', 'plot', 'hand'].includes(this.tool)) this.tool = 'pen';
    this.saveSettings();
    this.renderToolbar();
  }

  updateHistoryButtons() {
    if (this.undoBtn) this.undoBtn.disabled = !this.history.canUndo;
    if (this.redoBtn) this.redoBtn.disabled = !this.history.canRedo;
  }

  currentColor() {
    const key = this.tool === 'highlighter' ? 'hlColor' : 'color';
    return this.settings[key] || barColors(this.settings, this.tool === 'highlighter')[0];
  }
  currentWidth() {
    return currentSize(this.settings, this.tool);
  }

  // Rubbing frantically makes the eraser bigger; on unless switched off in the eraser's options.
  eraserGrows() { return this.settings.eraserGrow !== false; }
  eraserScale() { return this.action?.kind === 'erase' && this.eraserGrows() && this.scribble ? this.scribble.scale : 1; }

  eraserMode() { return this.settings.eraserMode === 'part' ? 'part' : 'stroke'; }

  setTool(name) {
    this.commitInline();
    this.ext?.toolChanged?.(name, this.tool);
    this.tool = name;
    if (this.allDefs().some((d) => d.id === name && d.kind === 'tool')) this.noteRecent(name);
    if (name !== 'select') this.clearSelection();
    this.settings.tool = ['pen', 'highlighter', 'eraser', 'select', 'text'].includes(name) ? name : this.settings.tool;
    this.saveSettings();
    this.renderToolbar();
    this.stage.dataset.tool = name;
  }

  setColor(c) {
    addCustom(this.settings, this.tool === 'highlighter', c);
    if (this.tool === 'select' && this.sel.size) {
      const items = this.selectedItems().filter((it) => 'color' in it).map((it) => ({ ...it, color: c }));
      this.apply(opUpdate(this.page, items));
      this.settings.color = c;
    } else {
      this.settings[this.tool === 'highlighter' ? 'hlColor' : 'color'] = c;
      if (!['pen', 'highlighter', 'text', 'math'].includes(this.tool)) this.setTool('pen');
    }
    this.saveSettings();
    this.renderToolbar();
  }

  // The browser's colour dialog, opened from a long press on a swatch; done(colour) when a colour is chosen.
  pickColor(start, done) {
    const input = h('input', { type: 'color', value: start, style: { position: 'fixed', left: '50%', top: '40%', opacity: '0', pointerEvents: 'none' } });
    document.body.appendChild(input);
    input.addEventListener('change', () => { done(input.value); input.remove(); });
    input.addEventListener('blur', () => setTimeout(() => input.remove(), 300));
    input.click();
  }

  // Take a colour from the screen (EyeDropper where the browser has it), else from the next tap on the page.
  async captureColor() {
    if (window.EyeDropper) {
      try { this.setColor((await new window.EyeDropper().open()).sRGBHex); } catch { /* cancelled */ }
      return;
    }
    toast(t('captureHint'));
    this.stage.addEventListener('pointerdown', (e) => {
      e.preventDefault(); e.stopPropagation();
      const r = this.main.getBoundingClientRect();
      const d = this.main.getContext('2d').getImageData(Math.round((e.clientX - r.left) * this.dpr), Math.round((e.clientY - r.top) * this.dpr), 1, 1).data;
      this.setColor('#' + [d[0], d[1], d[2]].map((v) => v.toString(16).padStart(2, '0')).join(''));
    }, { once: true, capture: true });
  }

  setWidth(w) {
    this.settings['w_' + toolKey(this.tool)] = w;
    this.saveSettings();
    this.renderToolbar();
  }

  // Long press (or right click) on a size dot: set small, medium and large in millimetres for the current tool only.
  async editSizes() {
    const tool = toolKey(this.tool);
    const mm = sizesOf(this.settings, tool).map(toMm);
    const note = h('p', { class: 'mm-note', role: 'status' });
    const fields = [t('small'), t('medium'), t('large')].map((label, i) => h('label', { class: 'mm-field' }, label,
      h('input', { class: 'field', type: 'number', inputmode: 'decimal', min: SIZE_MM.min, max: SIZE_MM.max, step: 'any', value: mm[i], 'aria-label': label,
        oninput: (e) => { mm[i] = parseFloat(e.target.value); } }), ' mm'));
    const body = h('div', {}, h('p', { class: 'muted' }, t('sizesFor', t(tool))), h('div', { class: 'mm-row' }, fields), note);
    const r = await modal(t('sizes'), body, [
      { label: t('reset'), value: 'reset' },
      { label: t('cancel'), value: null },
      { label: t('ok'), value: 'ok', primary: true },
    ]);
    if (r === 'reset') resetSizes(this.settings, tool);
    else if (r === 'ok' && !setSizesMm(this.settings, tool, mm)) { toast(t('sizeBad', SIZE_MM.min, SIZE_MM.max)); return; }
    else if (r !== 'ok') return;
    this.saveSettings();
    this.renderToolbar();
  }

  // More: what is not on the toolbar. Fit and the Simple/Advanced switch are on the bar already (Fit only
  // when the bar has room for it); paper and size are one dialog instead of ten menu rows.
  openMenu(anchor) {
    const p = this.page;
    const name = safeName(p.title || this.notebook.title);
    const fitHidden = !this.fitBtn?.offsetParent;
    menu(anchor, [
      ...(fitHidden ? [{ label: t('fitPage'), hint: '0', onClick: () => this.fit(true) }] : []),
      { label: t('pageSetup'), onClick: () => this.pageSetup() },
      { sep: true }, { header: t('export') },
      { label: t('exportPng'), onClick: async () => download(await pageToPngBlob(p), name + '.png') },
      { label: t('exportJpeg'), onClick: async () => download(await pageToJpegBlob(p), name + '.jpg') },
      { label: t('exportSvg'), onClick: async () => download(new Blob([await pageToSvg(p)], { type: 'image/svg+xml' }), name + '.svg') },
      { label: t('print'), onClick: () => printPages([p]) },
      { sep: true },
      { header: t('customColors') },
      ...Array.from({ length: MAX_CUSTOM + 1 }, (_, n) => ({ label: String(n), checked: customMax(this.settings) === n, onClick: () => { this.settings.customCount = n; this.saveSettings(); this.renderToolbar(); } })),
      { sep: true },
      { label: t('fingerDraw'), checked: !!this.settings.fingerDraw, toggle: true, onClick: () => { this.settings.fingerDraw = !this.settings.fingerDraw; this.saveSettings(); } },
      ...(document.fullscreenEnabled ? [{ label: t('fullscreen'), hint: 'F', onClick: () => this.toggleFullscreen() }] : []),
      { label: t('shortcuts'), hint: '?', onClick: showHelp },
      { sep: true },
      { label: t('clear'), danger: true, onClick: async () => {
        if (p.items.length && await confirmBox(t('confirmClear'), { label: t('clear') })) this.apply(opRemove(p, p.items.map((i) => i.id)));
      } },
    ]);
  }

  // Paper and size of this page. Pages imported from a PDF keep the PDF's size.
  async pageSetup() {
    const p = this.page;
    let template = p.template;
    const sz = { size: p.size, w: p.w, h: p.h };
    const fixed = !!p.background?.pdf; // a page imported from a PDF keeps the PDF's size
    const ok = await modal(t('pageSetup').replace(/…$/, ''), h('div', {},
      h('h3', {}, t('template')), choiceGroup([...TEMPLATES, ...extraTemplateNames()], template, t('template'), (v) => (template = v)),
      fixed ? null : [h('h3', {}, t('size')), sizePicker(sz)]),
    [{ label: t('cancel'), value: false }, { label: t('ok'), value: true, primary: true }]);
    if (!ok) return;
    const resized = !fixed && (sz.size !== p.size || (sz.size === 'custom' && (sz.w !== p.w || sz.h !== p.h)));
    if (template === p.template && !resized) return;
    p.template = template;
    if (resized) { p.size = sz.size; if (sz.size === 'custom') { p.w = sz.w; p.h = sz.h; } else { delete p.w; delete p.h; } }
    this.markDirty();
    if (resized) this.fit(); else this.requestRender();
  }

  // ---------- view ----------
  resize(initial = false) {
    const r = this.stage.getBoundingClientRect();
    if (!r.width || !r.height) return;
    this.dpr = window.devicePixelRatio || 1;
    this.W = r.width; this.H = r.height;
    for (const c of [this.main, this.wet]) {
      c.width = Math.round(r.width * this.dpr);
      c.height = Math.round(r.height * this.dpr);
      c.style.width = r.width + 'px';
      c.style.height = r.height + 'px';
    }
    if (initial || !this.userMoved) this.fit();
    this.render();
  }

  // Fit width (default) or the whole page (whole = true).
  fit(whole = false) {
    const paper = pageSize(this.page);
    const W = this.W, H = this.H;
    if (!W) return;
    if (paper) {
      const sw = (W - 32) / paper.w, sh = (H - 32) / paper.h;
      const s = whole ? Math.min(sw, sh) : Math.min(sw, 1.4);
      this.view = { s, ox: (W - paper.w * s) / 2, oy: whole ? (H - paper.h * s) / 2 : 16 };
      if (Editor.landAtEnd) {
        // Arrived by scrolling back from the next page: show this page's bottom.
        if (!whole) this.view.oy = Math.min(16, H - 16 - paper.h * s);
        Editor.landAtEnd = false;
      }
    } else {
      const b = unionBounds(this.page.items);
      if (whole && b) {
        const s = Math.min((W - 64) / Math.max(b.w, 1), (H - 64) / Math.max(b.h, 1), 2);
        this.view = { s, ox: W / 2 - (b.x + b.w / 2) * s, oy: H / 2 - (b.y + b.h / 2) * s };
      } else this.view = { s: 1, ox: 24, oy: 24 };
    }
    this.requestRender();
  }

  // The part of the sheet in view as fractions of it [left, top, right, bottom], or null on an endless page.
  viewFractions() {
    const paper = pageSize(this.page);
    if (!paper || !this.W) return null;
    const [x0, y0] = this.toWorld(0, 0), [x1, y1] = this.toWorld(this.W, this.H);
    const c = (v) => Math.max(0, Math.min(1, v));
    return [c(x0 / paper.w), c(y0 / paper.h), c(x1 / paper.w), c(y1 / paper.h)];
  }

  // Move the view so a point of the sheet (fractions of it) is at the centre, keeping the zoom.
  centerOnFraction(fx, fy) {
    const paper = pageSize(this.page);
    if (!paper) return;
    this.userMoved = true;
    const c = (v) => Math.max(0, Math.min(1, v));
    this.view = { s: this.view.s, ox: this.W / 2 - c(fx) * paper.w * this.view.s, oy: this.H / 2 - c(fy) * paper.h * this.view.s };
    this.requestRender();
  }

  toWorld(sx, sy) { return [(sx - this.view.ox) / this.view.s, (sy - this.view.oy) / this.view.s]; }
  toScreen(wx, wy) { return [wx * this.view.s + this.view.ox, wy * this.view.s + this.view.oy]; }
  localXY(e) { const r = this.stage.getBoundingClientRect(); return [e.clientX - r.left, e.clientY - r.top]; }

  zoomAt(sx, sy, factor) {
    this.userMoved = true;
    const s = Math.max(0.1, Math.min(8, this.view.s * factor));
    const [wx, wy] = this.toWorld(sx, sy);
    this.view = { s, ox: sx - wx * s, oy: sy - wy * s };
    this.requestRender();
  }

  requestRender() {
    if (this.raf) return;
    this.raf = requestAnimationFrame(() => { this.raf = 0; this.render(); });
  }

  render() {
    const { ctx, dpr, view } = this;
    if (!ctx || !this.W) return;
    this.panel?.update();
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.fillStyle = getComputedStyle(this.stage).getPropertyValue('--desk').trim() || '#e8ebf0';
    ctx.fillRect(0, 0, this.main.width, this.main.height);
    ctx.setTransform(dpr * view.s, 0, 0, dpr * view.s, dpr * view.ox, dpr * view.oy);
    const [x0, y0] = this.toWorld(0, 0), [x1, y1] = this.toWorld(this.W, this.H);
    const hidden = new Set(this.hidden);
    const moving = this.action && (this.action.kind === 'move' || this.action.kind === 'resize');
    if (moving) this.sel.forEach((id) => hidden.add(id));
    drawPage(ctx, this.page, { visible: { x: x0, y: y0, w: x1 - x0, h: y1 - y0 }, scale: view.s, hidden });
    if (moving) {
      for (const it of this.previewItems()) drawItem(ctx, it);
    }
    if (this.liveItems) for (const it of this.liveItems) drawItem(ctx, it);
    // Selection outline
    if (this.sel.size) {
      const items = moving ? this.previewItems() : this.selectedItems();
      const b = unionBounds(items);
      if (b) {
        ctx.save();
        ctx.strokeStyle = '#2b59c3';
        ctx.lineWidth = 1.5 / view.s;
        ctx.setLineDash([6 / view.s, 4 / view.s]);
        ctx.strokeRect(b.x - 4 / view.s, b.y - 4 / view.s, b.w + 8 / view.s, b.h + 8 / view.s);
        ctx.restore();
        const single = items.length === 1 && ['image', 'plot', 'text', 'math'].includes(items[0].type);
        if (single) {
          ctx.fillStyle = '#2b59c3';
          const r = 7 / view.s;
          ctx.beginPath(); ctx.arc(b.x + b.w + 4 / view.s, b.y + b.h + 4 / view.s, r, 0, Math.PI * 2); ctx.fill();
        }
      }
    }
    if (this.action?.kind === 'marquee') {
      const a = this.action;
      ctx.save();
      ctx.fillStyle = 'rgba(43,89,195,0.08)';
      ctx.strokeStyle = '#2b59c3';
      ctx.lineWidth = 1 / view.s;
      const r = normRect(a.start, a.cur);
      ctx.fillRect(r.x, r.y, r.w, r.h);
      ctx.strokeRect(r.x, r.y, r.w, r.h);
      ctx.restore();
    }
    this.positionSelectionBar();
    this.ext?.render?.();
  }

  // ---------- items ----------
  selectedItems() { return this.page.items.filter((it) => this.sel.has(it.id)); }

  previewItems() {
    const a = this.action;
    const items = this.selectedItems();
    if (a?.kind === 'move') return items.map((it) => translateItem(it, a.dx, a.dy));
    if (a?.kind === 'resize') return items.map((it) => (it.id === a.item.id ? this.resized(it, a) : it));
    return items;
  }

  resized(it, a) {
    const minW = 40;
    let w = Math.max(minW, a.item.w + a.dx);
    let hh = Math.max(24, a.item.h + a.dy);
    if (it.type === 'image') hh = w * (a.item.h / a.item.w);
    if (it.type === 'math') { const k = w / a.item.w; return { ...it, w, h: a.item.h * k, size: Math.max(8, Math.round(a.item.size * k)) }; }
    if (it.type === 'text') { const n = { ...it, w }; n.h = textHeight(this.ctx, n); return n; }
    return { ...it, w, h: hh };
  }

  apply(op) {
    if (this.history.do(op)) {
      this.sel = new Set([...this.sel].filter((id) => this.page.items.some((it) => it.id === id)));
      this.markDirty();
    }
    this.updateHistoryButtons();
    this.requestRender();
  }

  undo() { this.commitInline(); if (this.history.undo()) { this.clearSelection(); this.markDirty(); } this.updateHistoryButtons(); this.requestRender(); }
  redo() { this.commitInline(); if (this.history.redo()) { this.clearSelection(); this.markDirty(); } this.updateHistoryButtons(); this.requestRender(); }

  setStatus(state) {
    this.status.dataset.s = state;
    this.status.querySelector('.lbl').textContent = t(state === 'error' ? 'saveError' : state);
    this.status.title = this.status.querySelector('.lbl').textContent;
  }

  markDirty() {
    this.dirty = true;
    this.panel?.touched();
    this.page.updated = Date.now();
    this.setStatus('saving');
    clearTimeout(this.saveTimer);
    this.saveTimer = setTimeout(() => this.flush(), 400);
  }

  async flush() {
    clearTimeout(this.saveTimer);
    if (!this.dirty) return;
    this.dirty = false;
    try {
      await this.saveFn(this.page);
      this.setStatus('saved');
    } catch (e) {
      console.error(e);
      this.setStatus('error');
      this.dirty = true;
    }
  }

  hitTest(wx, wy) {
    const tol = Math.max(6 / this.view.s, 3);
    for (let i = this.page.items.length - 1; i >= 0; i--) {
      const it = this.page.items[i];
      if (it.type === 'stroke') {
        const pts = it.interp?.show ? interpPoints(it.interp) : it.points;
        if (hitPolyline(pts, [wx, wy], tol + it.width / 2)) return it;
      } else {
        const b = itemBounds(it);
        if (wx >= b.x && wx <= b.x + b.w && wy >= b.y && wy <= b.y + b.h) return it;
      }
    }
    return null;
  }

  clearSelection() {
    if (!this.sel.size) return;
    this.sel.clear();
    this.requestRender();
  }

  // ---------- input ----------
  onpointerdown(e) {
    if (this.inline) { this.commitInline(); return; }
    document.querySelectorAll('.menu').forEach((m) => m.remove());
    this.stage.focus({ preventScroll: true });
    try { this.stage.setPointerCapture(e.pointerId); } catch {}
    const [sx, sy] = this.localXY(e);
    this.pointers.set(e.pointerId, { x: sx, y: sy, type: e.pointerType });
    if (e.pointerType === 'pen' && !this.settings.penSeen) {
      this.settings.penSeen = true;
      this.settings.fingerDraw = false;
      this.saveSettings();
    }
    const touches = [...this.pointers.values()].filter((p) => p.type === 'touch');
    if (e.pointerType === 'touch') {
      const navOnly = this.settings.penSeen && !this.settings.fingerDraw;
      if (touches.length >= 2 || navOnly || this.tool === 'hand') {
        if (this.action && this.action.kind !== 'gesture' && this.action.pointerType === 'touch') this.cancelAction();
        if (!this.action || this.action.kind === 'gesture') this.startGesture();
        return;
      }
    }
    if (e.pointerType === 'mouse' && (e.button === 1 || e.button === 2 || this.spaceDown || this.tool === 'hand')) {
      this.action = { kind: 'pan', pointerId: e.pointerId, last: [sx, sy] };
      return;
    }
    if (e.pointerType === 'mouse' && e.button !== 0) return;
    if (this.action) return;
    this.startTool(e, sx, sy);
  }

  startGesture() {
    this.action = { kind: 'gesture', snap: this.gestureSnapshot() };
  }

  gestureSnapshot() {
    const ts = [...this.pointers.entries()].filter(([, p]) => p.type === 'touch' || this.tool === 'hand' || p.type === 'mouse');
    if (!ts.length) return null;
    const cx = ts.reduce((s, [, p]) => s + p.x, 0) / ts.length;
    const cy = ts.reduce((s, [, p]) => s + p.y, 0) / ts.length;
    const d = ts.length >= 2 ? Math.hypot(ts[0][1].x - ts[1][1].x, ts[0][1].y - ts[1][1].y) : 0;
    return { cx, cy, d, n: ts.length };
  }

  startTool(e, sx, sy) {
    const [wx, wy] = this.toWorld(sx, sy);
    const pressure = e.pointerType === 'pen' ? e.pressure || 0.5 : 0.5;
    const base = { pointerId: e.pointerId, pointerType: e.pointerType };
    // The Extras (ruler edge, laser pointer…) may take the pointer; they return an action or null.
    const extra = this.ext?.startTool?.(e, wx, wy, sx, sy, base);
    if (extra) { this.action = extra; return; }
    switch (this.tool) {
      case 'pen':
      case 'highlighter': {
        this.action = { ...base, kind: 'ink', pts: [[wx, wy, pressure]], lastScreen: [sx, sy], interp: null };
        this.clearWet();
        this.armHold();
        break;
      }
      case 'eraser': {
        this.scribble = new ScribbleGrow();
        this.action = { ...base, kind: 'erase', last: [wx, wy], removed: new Set() };
        this.eraseSegment([wx, wy], [wx, wy]);
        break;
      }
      case 'select': {
        const b = unionBounds(this.selectedItems());
        const pad = 10 / this.view.s;
        const items = this.selectedItems();
        if (items.length === 1 && b && ['image', 'plot', 'text', 'math'].includes(items[0].type)
          && Math.hypot(wx - (b.x + b.w + 4 / this.view.s), wy - (b.y + b.h + 4 / this.view.s)) < 16 / this.view.s) {
          this.action = { ...base, kind: 'resize', start: [wx, wy], dx: 0, dy: 0, item: { ...items[0] } };
          break;
        }
        if (b && wx >= b.x - pad && wx <= b.x + b.w + pad && wy >= b.y - pad && wy <= b.y + b.h + pad) {
          this.action = { ...base, kind: 'move', start: [wx, wy], dx: 0, dy: 0 };
          break;
        }
        const hit = this.hitTest(wx, wy);
        if (hit) {
          this.sel = new Set([hit.id]);
          this.action = { ...base, kind: 'move', start: [wx, wy], dx: 0, dy: 0 };
        } else {
          this.sel.clear();
          this.action = { ...base, kind: 'marquee', start: [wx, wy], cur: [wx, wy] };
        }
        this.requestRender();
        break;
      }
      case 'text': {
        const hit = this.hitTest(wx, wy);
        if (hit?.type === 'text') this.editText(hit);
        else this.editText(null, wx, wy);
        break;
      }
      case 'math': {
        const hit = this.hitTest(wx, wy);
        this.editMath(hit?.type === 'math' ? hit : null, wx, wy);
        break;
      }
      case 'plot': {
        const hit = this.hitTest(wx, wy);
        this.editPlot(hit?.type === 'plot' ? hit : null, wx, wy);
        break;
      }
    }
  }

  onpointermove(e) {
    const p = this.pointers.get(e.pointerId);
    const [sx, sy] = this.localXY(e);
    if (p) { p.x = sx; p.y = sy; }
    const a = this.action;
    if (!a) {
      if (e.pointerType !== 'touch') {
        if (this.tool === 'eraser') this.drawEraserCursor(sx, sy);
        this.ext?.hover?.(e, sx, sy);
      }
      return;
    }
    if (a.kind === 'gesture') return this.moveGesture();
    if (a.pointerId !== e.pointerId) return;
    if (a.kind === 'ext') { const [ex, ey] = this.toWorld(sx, sy); a.move?.(e, ex, ey, sx, sy); return; }
    if (a.kind === 'pan') {
      this.userMoved = true;
      this.view.ox += sx - a.last[0];
      this.view.oy += sy - a.last[1];
      a.last = [sx, sy];
      return this.requestRender();
    }
    const events = e.getCoalescedEvents ? e.getCoalescedEvents() : [e];
    if (a.kind === 'ink') {
      const isHl = this.tool === 'highlighter';
      const color = this.currentColor(), width = this.currentWidth();
      this.prepWet();
      const lag = this.stabilizeLag();
      for (const ce of events.length ? events : [e]) {
        const [cx, cy] = this.localXY(ce);
        const [rx, ry] = this.toWorld(cx, cy);
        a.raw = [rx, ry];
        const last = a.pts[a.pts.length - 1];
        // Stabilisation (Extras): the line follows the pen with a lag, which irons out hand tremor.
        const wx = lag ? last[0] + (rx - last[0]) * (1 - lag) : rx, wy = lag ? last[1] + (ry - last[1]) * (1 - lag) : ry;
        if (Math.hypot(wx - last[0], wy - last[1]) * this.view.s < 0.6) continue;
        const pr = e.pointerType === 'pen' ? (ce.pressure || 0.5) : 0.5;
        const pt = [wx, wy, last[2] * 0.6 + pr * 0.4];
        a.pts.push(pt);
        if (!a.interp) drawWetSegment(this.wctx, last, pt, width, color, isHl);
      }
      if (Math.hypot(sx - a.lastScreen[0], sy - a.lastScreen[1]) > 4) {
        a.lastScreen = [sx, sy];
        if (a.interp) { a.interp = null; this.redrawWetInk(); }
        this.armHold();
      }
      return;
    }
    const [wx, wy] = this.toWorld(sx, sy);
    if (a.kind === 'erase') {
      if (this.scribble && this.eraserGrows()) this.scribble.move(sx, sy, performance.now());
      this.eraseSegment(a.last, [wx, wy]);
      a.last = [wx, wy];
      this.drawEraserCursor(sx, sy);
    } else if (a.kind === 'move' || a.kind === 'resize') {
      a.dx = wx - a.start[0];
      a.dy = wy - a.start[1];
      this.requestRender();
    } else if (a.kind === 'marquee') {
      a.cur = [wx, wy];
      this.requestRender();
    }
  }

  moveGesture() {
    const a = this.action;
    const now = this.gestureSnapshot();
    if (!now || !a.snap) { a.snap = now; return; }
    if (now.n !== a.snap.n) { a.snap = now; return; }
    this.userMoved = true;
    this.view.ox += now.cx - a.snap.cx;
    this.view.oy += now.cy - a.snap.cy;
    if (now.n >= 2 && a.snap.d > 0 && now.d > 0) this.zoomAt(now.cx, now.cy, now.d / a.snap.d);
    a.snap = now;
    this.requestRender();
  }

  onpointerup(e) {
    this.pointers.delete(e.pointerId);
    const a = this.action;
    if (!a) return;
    if (a.kind === 'gesture') {
      if (![...this.pointers.values()].some((p) => p.type === 'touch' || this.tool === 'hand')) { this.action = null; this.settleVertical(); }
      else a.snap = this.gestureSnapshot();
      return;
    }
    if (a.pointerId !== e.pointerId) return;
    this.action = null;
    clearTimeout(this.holdTimer);
    if (a.kind === 'ext') a.up?.(e);
    else if (a.kind === 'pan') this.settleVertical();
    else if (a.kind === 'ink') this.finishInk(a);
    else if (a.kind === 'erase') {
      this.finishErase(a);
    } else if (a.kind === 'move') {
      if (Math.hypot(a.dx, a.dy) * this.view.s > 1) this.apply(opUpdate(this.page, this.selectedItems().map((it) => translateItem(it, a.dx, a.dy))));
      else this.requestRender();
    } else if (a.kind === 'resize') {
      this.apply(opUpdate(this.page, this.selectedItems().filter((it) => it.id === a.item.id).map((it) => this.resized(it, a))));
    } else if (a.kind === 'marquee') {
      const r = normRect(a.start, a.cur);
      this.sel = new Set(this.page.items.filter((it) => rectsIntersect(itemBounds(it), r)).map((it) => it.id));
      this.requestRender();
    }
  }

  onpointercancel(e) {
    this.pointers.delete(e.pointerId);
    if (this.action && (this.action.pointerId === e.pointerId || this.action.kind === 'gesture')) this.cancelAction();
  }

  cancelAction() {
    clearTimeout(this.holdTimer);
    if (this.action?.kind === 'ext') this.action.cancel?.();
    this.action = null;
    this.hidden.clear();
    this.liveItems = null;
    this.clearWet();
    this.requestRender();
  }

  onWheel(e) {
    e.preventDefault();
    const [sx, sy] = this.localXY(e);
    if (e.ctrlKey || e.metaKey) this.zoomAt(sx, sy, Math.exp(-e.deltaY * 0.01));
    else {
      this.userMoved = true;
      this.view.ox -= e.shiftKey ? e.deltaY : e.deltaX;
      const dy = e.shiftKey ? 0 : e.deltaY;
      this.view.oy -= dy;
      this.wheelEdge(dy);
      this.requestRender();
    }
  }

  // Resting range of the page's top edge on screen, or null on a boundless page.
  restRange() {
    const paper = pageSize(this.page);
    if (!paper) return null;
    const ph = paper.h * this.view.s;
    const hi = 16;
    const lo = ph + 32 <= this.H ? hi : this.H - 16 - ph;
    return { lo, hi };
  }

  // Wheel or trackpad scrolling stops at the page edge; scrolling on past it turns the page.
  // A burst that merely reaches the edge (or its inertia) never turns: only a fresh burst
  // that starts at the edge and keeps pushing does.
  wheelEdge(dy) {
    const r = this.restRange();
    if (!r || !dy) return;
    const now = performance.now();
    if (now - (this.wheelT || 0) > 180) {
      this.wheelArmed = this.view.oy + dy >= r.hi - 0.5 || this.view.oy + dy <= r.lo + 0.5;
      this.wheelAcc = 0;
    }
    this.wheelT = now;
    const oy = this.view.oy;
    const clamped = Math.min(r.hi, Math.max(r.lo, oy));
    this.view.oy = clamped;
    const over = oy - clamped; // > 0 pushed past the top, < 0 past the bottom
    if (!this.wheelArmed || now < (this.turnLockUntil || 0)) return;
    if (!over || (this.wheelAcc && Math.sign(over) !== Math.sign(this.wheelAcc))) { this.wheelAcc = over; return; }
    this.wheelAcc += over;
    if (Math.abs(this.wheelAcc) > 160) this.turnPage(this.wheelAcc < 0 ? 1 : -1);
  }

  // Release of a drag or touch pan: far enough past a page edge turns the page, else settle back.
  settleVertical() {
    const r = this.restRange();
    if (!r) return;
    const oy = this.view.oy;
    const th = this.H * 0.15;
    if (r.lo - oy > th && this.turnPage(1)) return;
    if (oy - r.hi > th && this.turnPage(-1)) return;
    const to = Math.min(r.hi, Math.max(r.lo, oy));
    if (to === oy) return;
    const from = oy, t0 = performance.now();
    const step = (t) => {
      const k = Math.min(1, (t - t0) / 200);
      this.view.oy = from + (to - from) * (1 - (1 - k) * (1 - k));
      this.requestRender();
      if (k < 1) requestAnimationFrame(step);
    };
    requestAnimationFrame(step);
  }

  // Go to the next (+1) or previous (-1) page; the previous one opens at its end.
  turnPage(dir) {
    const j = this.pageIds.indexOf(this.page.id) + dir;
    if (j < 0 || j >= this.pageIds.length) return false;
    this.turnLockUntil = performance.now() + 700;
    Editor.landAtEnd = dir < 0;
    this.goto(this.pageIds[j]);
    return true;
  }

  onDouble(e) {
    const [sx, sy] = this.localXY(e);
    const [wx, wy] = this.toWorld(sx, sy);
    const hit = this.hitTest(wx, wy);
    if (!hit) return;
    if (hit.type === 'text') this.editText(hit);
    else if (hit.type === 'math') this.editMath(hit);
    else if (hit.type === 'plot') this.editPlot(hit);
  }

  onKey(e) {
    const tag = e.target?.tagName;
    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || e.target?.isContentEditable || document.querySelector('.modal-back, .menu')) return;
    const mod = e.ctrlKey || e.metaKey;
    if (mod && e.key.toLowerCase() === 'z') { e.preventDefault(); e.shiftKey ? this.redo() : this.undo(); return; }
    if (mod && e.key.toLowerCase() === 'y') { e.preventDefault(); this.redo(); return; }
    if (mod && e.key.toLowerCase() === 'd' && this.sel.size) { e.preventDefault(); this.duplicateSelection(); return; }
    if (mod) return;
    if ((e.key === 'Delete' || e.key === 'Backspace') && this.sel.size) { e.preventDefault(); this.apply(opRemove(this.page, [...this.sel])); return; }
    if (e.key === 'Escape') { this.clearSelection(); return; }
    // Space pans only from the canvas, so it still activates a focused toolbar button.
    if (e.code === 'Space') { if (e.target.closest?.('button, a, [role="menuitem"]')) return; this.spaceDown = true; e.preventDefault(); return; }
    const keys = { p: 'pen', h: 'highlighter', e: 'eraser', v: 'select', s: 'select', t: 'text' };
    if (this.settings.mode === 'advanced') Object.assign(keys, { m: 'math', g: 'plot' });
    if (keys[e.key]) { this.setTool(keys[e.key]); return; }
    if (e.key === 'f' || e.key === 'F') { this.toggleFullscreen(); return; }
    if (e.key === '+' || e.key === '=') this.zoomAt(this.W / 2, this.H / 2, 1.2);
    if (e.key === '-') this.zoomAt(this.W / 2, this.H / 2, 1 / 1.2);
    if (e.key === '0') this.fit(true);
  }

  // ---------- ink ----------
  prepWet() {
    const { dpr, view } = this;
    this.wctx.setTransform(dpr * view.s, 0, 0, dpr * view.s, dpr * view.ox, dpr * view.oy);
  }
  clearWet() {
    this.wctx.setTransform(1, 0, 0, 1, 0, 0);
    this.wctx.clearRect(0, 0, this.wet.width, this.wet.height);
  }

  redrawWetInk() {
    const a = this.action;
    this.clearWet();
    this.prepWet();
    const color = this.currentColor(), width = this.currentWidth();
    if (a.interp) {
      drawStroke(this.wctx, { type: 'stroke', tool: this.tool, color, width, points: a.pts, interp: { ...a.interp, show: true } });
    } else {
      for (let i = 1; i < a.pts.length; i++) drawWetSegment(this.wctx, a.pts[i - 1], a.pts[i], width, color, this.tool === 'highlighter');
      if (a.pts.length === 1) drawWetSegment(this.wctx, a.pts[0], a.pts[0], width, color, this.tool === 'highlighter');
    }
  }

  // Hold the pen still for 550 ms at the end of a stroke to snap it into a shape.
  armHold() {
    clearTimeout(this.holdTimer);
    this.holdTimer = setTimeout(() => {
      const a = this.action;
      if (!a || a.kind !== 'ink' || a.pts.length < 4) return;
      const r = recognize(a.pts);
      if (r) { a.interp = this.ext?.snapInterp ? this.ext.snapInterp(r) : r; this.redrawWetInk(); navigator.vibrate?.(8); }
    }, 550);
  }

  // 0 (off) to ~0.7 (strong). Only with the Extras: the setting lives in their menu.
  stabilizeLag() { return this.ext ? [0, 0.4, 0.7][this.settings.stabilize | 0] || 0 : 0; }

  finishInk(a) {
    // With stabilisation the line ends a little before the pen: finish it where the pen was lifted.
    if (a.raw && this.stabilizeLag()) {
      const last = a.pts[a.pts.length - 1];
      if (Math.hypot(a.raw[0] - last[0], a.raw[1] - last[1]) * this.view.s > 0.6) a.pts.push([a.raw[0], a.raw[1], last[2]]);
    }
    let interp = a.interp;
    if (!interp && this.settings.autoShapes && this.settings.mode === 'advanced' && a.pts.length >= 4) interp = recognize(a.pts);
    if (interp && this.ext?.snapInterp) interp = this.ext.snapInterp(interp);
    const item = {
      id: uid(), type: 'stroke', tool: this.tool, color: this.currentColor(), width: this.currentWidth(),
      points: finishPoints(a.pts, this.view.s),
    };
    if (interp) item.interp = { ...interp, show: true };
    // Dashed or dotted ink: chosen in the Extras' tool options; solid (nothing stored) otherwise.
    if (this.ext && this.settings.lineStyle && this.settings.lineStyle !== 'solid') {
      item.dash = this.settings.lineStyle;
      Object.assign(item, this.ext.dashAdvanced?.() || {});
    }
    this.apply(opAdd(this.page, [item]));
    // Clear the wet layer once the committed stroke is on the main canvas.
    requestAnimationFrame(() => { if (!this.action) this.clearWet(); });
  }

  eraseSegment(a, b) {
    const r = this.currentWidth() * this.eraserScale() / 2 / this.view.s;
    const act = this.action;
    if (this.eraserMode() === 'part') return this.erasePart(a, b, r);
    // Ink only: wiping a word next to a plot, a photo or a text box must not delete them (Select + Delete does).
    for (const it of this.page.items) {
      if (it.type !== 'stroke' || act.removed.has(it.id)) continue;
      const pts = it.interp?.show ? interpPoints(it.interp) : it.points;
      if (segmentHitsPolyline(pts, a, b, r + it.width / 2)) { act.removed.add(it.id); this.hidden.add(it.id); }
    }
    this.requestRender();
  }

  // Partial eraser: cut the strokes where the eraser passes. While rubbing, the cut pieces are only a preview
  // (`liveItems`); lifting the pen makes one undo step: the strokes out, their pieces in, in the same place in the drawing order.
  erasePart(a, b, r) {
    const act = this.action;
    act.pieces ??= new Map();
    let changed = false;
    for (const it of this.page.items) {
      if (it.type !== 'stroke' || act.removed.has(it.id)) continue;
      if (it.interp?.show) { // a tidied shape is one object: it goes whole
        if (segmentHitsPolyline(interpPoints(it.interp), a, b, r + it.width / 2)) { act.removed.add(it.id); this.hidden.add(it.id); changed = true; }
        continue;
      }
      const cur = act.pieces.get(it.id) || [it];
      const next = [];
      let cut = false;
      for (const c of cur) {
        const res = erasePieces(c.points, a, b, r + it.width / 2);
        if (res === null) next.push(c);
        else { cut = true; for (const pts of res) next.push({ ...it, id: uid(), points: pts }); }
      }
      if (cut) { act.pieces.set(it.id, next); this.hidden.add(it.id); changed = true; }
    }
    if (changed) { this.liveItems = [...act.pieces.values()].flat(); this.requestRender(); }
  }

  finishErase(a) {
    this.clearWet();
    this.hidden.clear();
    this.liveItems = null;
    const pieces = a.pieces || new Map();
    const gone = new Set([...a.removed, ...pieces.keys()]);
    if (!gone.size) { this.requestRender(); return; }
    const ops = [opRemove(this.page, [...gone])];
    if (pieces.size) {
      const entries = [];
      let index = 0;
      for (const it of this.page.items) {
        if (pieces.has(it.id)) for (const piece of pieces.get(it.id)) entries.push({ index: index++, item: piece });
        else if (!gone.has(it.id)) index++;
      }
      ops.push({ t: 'add', entries });
    }
    this.apply(opBatch(ops));
  }

  drawEraserCursor(sx, sy) {
    this.clearWet();
    const c = this.wctx;
    c.setTransform(this.dpr, 0, 0, this.dpr, 0, 0);
    c.strokeStyle = 'rgba(30,30,30,0.5)';
    c.lineWidth = 1;
    c.beginPath();
    c.arc(sx, sy, this.currentWidth() * this.eraserScale() / 2, 0, Math.PI * 2);
    c.stroke();
  }

  // ---------- selection bar ----------
  positionSelectionBar() {
    const items = this.action ? [] : this.selectedItems();
    if (!items.length || this.tool !== 'select') { this.selBar?.remove(); this.selBar = null; this.selKey = ''; return; }
    const key = items.map((i) => i.id + (i.interp?.show ? '1' : '0')).join(',');
    if (this.selKey !== key) {
      this.selBar?.remove();
      this.selKey = key;
      const btns = [
        h('button', { class: 'icon-btn', title: t('delete'), 'aria-label': t('delete'), html: icon('trash'), onclick: () => this.apply(opRemove(this.page, [...this.sel])) }),
        h('button', { class: 'icon-btn', title: t('duplicate'), 'aria-label': t('duplicate'), html: icon('copy'), onclick: () => this.duplicateSelection() }),
      ];
      const one = items.length === 1 ? items[0] : null;
      if (one && ['text', 'math', 'plot'].includes(one.type)) {
        btns.push(h('button', { class: 'icon-btn', title: t('edit'), 'aria-label': t('edit'), html: icon('edit'),
          onclick: () => (one.type === 'text' ? this.editText(one) : one.type === 'math' ? this.editMath(one) : this.editPlot(one)) }));
      }
      const strokes = items.filter((i) => i.type === 'stroke');
      if (strokes.length) {
        const anyShown = strokes.some((s) => s.interp?.show);
        btns.push(h('button', { class: 'chip', onclick: () => this.toggleShapes(strokes, !anyShown) }, anyShown ? t('showRaw') : t('showShape')));
      }
      this.selBar = h('div', { class: 'sel-bar' }, btns);
      this.overlay.appendChild(this.selBar);
    }
    const b = unionBounds(items);
    const [sx, sy] = this.toScreen(b.x + b.w / 2, b.y);
    const bottom = this.toScreen(0, b.y + b.h)[1];
    const bw = this.selBar.offsetWidth || 120, bh = this.selBar.offsetHeight || 48;
    this.selBar.style.left = Math.max(8, Math.min(this.W - bw - 8, sx - bw / 2)) + 'px';
    // Above the selection; below it when there is no room above; never off the visible stage.
    const above = sy - bh - 12, below = bottom + 16;
    this.selBar.style.top = Math.max(8, Math.min(this.H - bh - 8, above >= 8 ? above : below)) + 'px';
  }

  toggleShapes(strokes, show) {
    const updated = [];
    for (const s of strokes) {
      if (show) {
        const interp = s.interp || recognize(s.points);
        if (interp) updated.push({ ...s, interp: { ...interp, show: true } });
      } else if (s.interp) updated.push({ ...s, interp: { ...s.interp, show: false } });
    }
    if (!updated.length) { toast(t('noShape')); return; }
    this.apply(opUpdate(this.page, updated));
  }

  duplicateSelection() {
    const copies = this.selectedItems().map((it) => ({ ...translateItem(it, 24, 24), id: uid() }));
    this.apply(opAdd(this.page, copies));
    this.sel = new Set(copies.map((c) => c.id));
    this.selKey = '';
    this.requestRender();
  }

  // ---------- paste, drop, full screen ----------
  // Ctrl+V works everywhere on the page, in either mode, with no button: an image (or screenshot) becomes an image,
  // text becomes a text box. Fields and dialogs keep their own paste.
  async onPaste(e) {
    const tag = e.target?.tagName;
    if (this.inline || tag === 'INPUT' || tag === 'TEXTAREA' || e.target?.isContentEditable || document.querySelector('.modal-back')) return;
    if (!this.stage.isConnected) return;
    const dt = e.clipboardData;
    if (!dt) return;
    const file = [...dt.files].find((f) => f.type.startsWith('image/'));
    if (file) { e.preventDefault(); await this.addImageFile(file); toast(t('pasted')); return; }
    const text = (dt.getData('text/plain') || '').trim();
    if (!text) return;
    e.preventDefault();
    if (text.length > 4000) { toast(t('pasteTooBig')); return; }
    const paper = pageSize(this.page);
    const [cx, cy] = this.toWorld(this.W / 2, this.H / 3);
    const x = paper ? Math.max(40, Math.min(cx - 200, paper.w - 460)) : cx - 200;
    const item = { id: uid(), type: 'text', x, y: cy, size: 20, color: this.settings.color || COLORS[0], text, w: paper ? Math.max(160, Math.min(520, paper.w - x - 40)) : 420, h: 28 };
    item.h = textHeight(this.ctx, item);
    this.apply(opAdd(this.page, [item]));
    this.setTool('select');
    this.sel = new Set([item.id]);
    this.requestRender();
    toast(t('pasted'));
  }

  async onDrop(e) {
    const file = [...(e.dataTransfer?.files || [])].find((f) => f.type.startsWith('image/'));
    if (!file) return;
    e.preventDefault();
    const [sx, sy] = this.localXY(e);
    await this.addImageFile(file, this.toWorld(sx, sy));
  }

  toggleFullscreen() {
    if (document.fullscreenElement) document.exitFullscreen?.();
    else document.documentElement.requestFullscreen?.().catch(() => {});
  }

  // ---------- inline editors ----------
  commitInline() {
    if (this.inline) { const f = this.inline.commit; this.inline = null; f(); }
  }

  editText(item, wx, wy) {
    this.commitInline();
    const paper = pageSize(this.page);
    const base = item || {
      id: uid(), type: 'text', x: wx, y: wy - 12, size: 20, color: this.settings.color || COLORS[0], text: '',
      w: paper ? Math.max(160, Math.min(520, paper.w - wx - 40)) : 420, h: 28,
    };
    if (item) { this.hidden.add(item.id); this.requestRender(); }
    const ta = h('textarea', { class: 'inline-text', placeholder: t('textPrompt'), 'aria-label': t('text') });
    ta.value = base.text;
    const place = () => {
      const [sx, sy] = this.toScreen(base.x, base.y);
      Object.assign(ta.style, {
        left: sx + 'px', top: sy + 'px', width: base.w * this.view.s + 'px',
        fontSize: base.size * this.view.s + 'px', color: base.color,
      });
      ta.style.height = 'auto';
      ta.style.height = Math.max(base.size * 1.5 * this.view.s, ta.scrollHeight) + 'px';
    };
    ta.addEventListener('input', place);
    ta.addEventListener('keydown', (e) => { if (e.key === 'Escape') { e.preventDefault(); this.commitInline(); } e.stopPropagation(); });
    ta.addEventListener('blur', () => setTimeout(() => { if (this.inline?.el === ta && document.activeElement !== ta) this.commitInline(); }, 0));
    this.overlay.appendChild(ta);
    place();
    // Focus after the pointer's compatibility mousedown, which would otherwise move focus back to the stage and commit at once.
    ta.focus();
    setTimeout(() => { if (this.inline?.el === ta && document.activeElement !== ta) ta.focus({ preventScroll: true }); }, 0);
    this.inline = {
      el: ta,
      commit: () => {
        ta.remove();
        this.hidden.delete(base.id);
        const text = ta.value.replace(/\s+$/, '');
        if (!text) { if (item) this.apply(opRemove(this.page, [item.id])); else this.requestRender(); return; }
        const next = { ...base, text };
        next.h = textHeight(this.ctx, next);
        this.apply(item ? opUpdate(this.page, [next]) : opAdd(this.page, [next]));
      },
    };
  }

  async editMath(item, wx, wy) {
    this.commitInline();
    const input = h('textarea', { class: 'field mono', rows: 3, placeholder: t('mathPrompt'), 'aria-label': t('math'), spellcheck: 'false' });
    input.value = item?.latex || '';
    const preview = h('div', { class: 'math-preview', 'aria-live': 'polite' });
    let seq = 0;
    const update = async () => {
      const my = ++seq;
      try {
        const { svg } = await texToSvg(input.value || '\\square', 30, '#1d1d1f');
        if (my === seq) preview.innerHTML = svg;
      } catch { preview.textContent = '…'; }
    };
    input.addEventListener('input', update);
    const snippets = h('div', { class: 'snippets' }, MATH_SNIPPETS.map((s) => h('button', {
      class: 'chip mono', onclick: () => {
        const a = input.selectionStart, b = input.selectionEnd;
        input.value = input.value.slice(0, a) + s + input.value.slice(b);
        input.focus();
        input.selectionStart = input.selectionEnd = a + s.length;
        update();
      },
    }, s)));
    update();
    const latex = await modal(t('math'), h('div', { class: 'math-editor' }, input, snippets, preview, h('p', { class: 'muted small' }, t('ctrlEnter'))), [
      { label: t('cancel'), value: null },
      { label: t('ok'), value: () => input.value.trim(), primary: true },
    ]);
    if (latex === null) return;
    if (!latex) { if (item) this.apply(opRemove(this.page, [item.id])); return; }
    const size = item?.size || 28;
    const color = item?.color || this.settings.color || COLORS[0];
    const { w, h: hh } = await texToSvg(latex, size, color);
    const next = item ? { ...item, latex, w, h: hh } : { id: uid(), type: 'math', latex, size, color, x: wx, y: wy - hh / 2, w, h: hh };
    this.apply(item ? opUpdate(this.page, [next]) : opAdd(this.page, [next]));
  }

  async editPlot(item, wx, wy) {
    this.commitInline();
    const exprs = h('textarea', { class: 'field mono', rows: 3, placeholder: t('plotExprs'), 'aria-label': t('plotExprs'), spellcheck: 'false' });
    // A new plot starts empty: OK with no function gives a bare frame (grid, axes, ticks) to write on.
    exprs.value = (item?.exprs || []).join('\n');
    const num = (v, label) => h('label', { class: 'num' }, label, h('input', { class: 'field', type: 'number', step: 'any', value: v, 'aria-label': label }));
    const fx0 = num(item?.x0 ?? -5, 'x min'), fx1 = num(item?.x1 ?? 5, 'x max'), fy0 = num(item?.y0 ?? -4, 'y min'), fy1 = num(item?.y1 ?? 4, 'y max');
    const val = (l) => Number(l.querySelector('input').value);
    // Say at once which line cannot be read, instead of drawing an empty plot.
    const problem = h('p', { class: 'field-error', 'aria-live': 'polite' });
    const check = () => {
      let msg = '';
      for (const line of exprs.value.split('\n').map((x) => x.trim()).filter(Boolean)) {
        try { compile(line); } catch (e) { msg = t('plotError', line, e.message); break; }
      }
      problem.textContent = msg;
      exprs.setAttribute('aria-invalid', String(!!msg));
    };
    exprs.addEventListener('input', check);
    check();
    const res = await modal(t('plotTitle'), h('div', { class: 'plot-editor' }, exprs, problem, h('div', { class: 'range' }, h('span', {}, t('range')), fx0, fx1, fy0, fy1)), [
      { label: t('cancel'), value: null },
      { label: t('ok'), value: () => ({ exprs: exprs.value.split('\n').map((s) => s.trim()).filter(Boolean), x0: val(fx0), x1: val(fx1), y0: val(fy0), y1: val(fy1) }), primary: true },
    ]);
    if (!res) return;
    if (!(res.x1 > res.x0)) [res.x0, res.x1] = [-5, 5];
    if (!(res.y1 > res.y0)) [res.y0, res.y1] = [-4, 4];
    const next = item ? { ...item, ...res } : { id: uid(), type: 'plot', x: wx, y: wy, w: 420, h: 300, ...res };
    this.apply(item ? opUpdate(this.page, [next]) : opAdd(this.page, [next]));
  }

  async insertImage() {
    const file = await pickFile('image/*');
    if (file) await this.addImageFile(file);
  }

  // From the picker, a paste (Ctrl+V, a screenshot) or a file dropped on the page; `at` is a world point to centre it on.
  async addImageFile(file, at = null) {
    const src = await downscaleImage(file, 1600);
    const img = new Image();
    img.src = src;
    await img.decode().catch(() => {});
    const maxW = 480;
    const k = Math.min(1, maxW / (img.naturalWidth || maxW));
    const w = (img.naturalWidth || 400) * k, hh = (img.naturalHeight || 300) * k;
    const [cx, cy] = at || this.toWorld(this.W / 2, this.H / 2);
    const item = { id: uid(), type: 'image', src, x: cx - w / 2, y: cy - hh / 2, w, h: hh };
    this.apply(opAdd(this.page, [item]));
    this.setTool('select');
    this.sel = new Set([item.id]);
    this.requestRender();
  }
}

// Fade cues on a scrolling toolbar strip, only on the side(s) with hidden content.
function fades(strip) {
  const max = strip.scrollWidth - strip.clientWidth;
  strip.classList.toggle('fade-l', strip.scrollLeft > 4);
  strip.classList.toggle('fade-r', strip.scrollLeft < max - 4);
}

function normRect(a, b) {
  return { x: Math.min(a[0], b[0]), y: Math.min(a[1], b[1]), w: Math.abs(a[0] - b[0]), h: Math.abs(a[1] - b[1]) };
}

// Re-encode large photos so pages stay light in storage.
export async function downscaleImage(file, max) {
  const src = await readAsDataURL(file);
  if (file.type === 'image/svg+xml') return src;
  const img = new Image();
  img.src = src;
  try { await img.decode(); } catch { return src; }
  const k = Math.min(1, max / Math.max(img.naturalWidth, img.naturalHeight));
  if (k === 1 && file.size < 600_000) return src;
  const c = document.createElement('canvas');
  c.width = Math.round(img.naturalWidth * k);
  c.height = Math.round(img.naturalHeight * k);
  c.getContext('2d').drawImage(img, 0, 0, c.width, c.height);
  return c.toDataURL(file.type === 'image/png' ? 'image/png' : 'image/jpeg', 0.86);
}
