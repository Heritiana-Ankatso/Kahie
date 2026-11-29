// Kahie app shell: library, notebook view, routing, settings, import/export.

import * as store from './store.js';
import { t, setLang, getLang, LANGS } from './i18n.js';
import { h, modal, promptText, confirmBox, toast, menu, pickFile, shortDate, showHelp, applyTheme, THEMES } from './ui.js';
import { icon } from './icons.js';
import { newNotebook, newPage, uid, normaliseImport, TEMPLATES, PAGE_SIZES } from './model.js';
import { search } from './search.js';
import { drawPage, pageSize } from './render.js';
import { onMathReady, preloadMath } from './mathtex.js';
import { exportRect, notebookFile, download, safeName, printPages } from './export.js';
import { Editor } from './editor.js';

const COVERS = ['#3b6fd8', '#d1495b', '#2a9d8f', '#e09f3e', '#7b2cbf', '#3d405b', '#118ab2', '#8d6e63'];
const app = document.getElementById('app');
let editor = null;
let routeSeq = 0;
let settings = loadSettings();

function loadSettings() {
  let s = {};
  try { s = JSON.parse(localStorage.getItem('kahie.settings') || '{}'); } catch {}
  return { mode: 'simple', theme: 'auto', fingerDraw: true, penSeen: false, autoShapes: false, tool: 'pen', ...s };
}
function saveSettings() {
  try { localStorage.setItem('kahie.settings', JSON.stringify(settings)); } catch {}
}

// ---------- routing ----------
async function route() {
  if (editor) { editor.destroy(); editor = null; }
  document.querySelectorAll('.menu, .modal-back').forEach((m) => m.remove());
  const my = ++routeSeq;
  const hash = location.hash.slice(1);
  const [, kind, id] = hash.split('/');
  app.className = '';
  app.replaceChildren();
  try {
    if (kind === 'nb' && id) await showNotebook(id, my);
    else if (kind === 'page' && id) await showPage(id, my);
    else await showLibrary(my);
  } catch (e) {
    console.error(e);
    location.hash = '';
  }
}

const go = (hash) => { if (location.hash === hash) route(); else location.hash = hash; };

// ---------- library ----------
function emptyArt() {
  return `<svg class="art" viewBox="0 0 200 140" fill="none" aria-hidden="true">
    <ellipse cx="100" cy="128" rx="78" ry="7" fill="currentColor" opacity=".08"/>
    <rect x="34" y="40" width="34" height="84" rx="3" fill="#3b6fd8"/><rect x="34" y="40" width="6" height="84" rx="2" fill="#000" opacity=".18"/>
    <rect x="72" y="26" width="32" height="98" rx="3" fill="#d1495b"/><rect x="72" y="26" width="6" height="98" rx="2" fill="#000" opacity=".18"/>
    <rect x="108" y="48" width="30" height="76" rx="3" fill="#2a9d8f"/><rect x="108" y="48" width="6" height="76" rx="2" fill="#000" opacity=".18"/>
    <rect x="42" y="56" width="20" height="10" rx="1.5" fill="#fffbf2" opacity=".92"/><rect x="80" y="44" width="18" height="10" rx="1.5" fill="#fffbf2" opacity=".92"/>
    <rect x="115" y="62" width="16" height="10" rx="1.5" fill="#fffbf2" opacity=".92"/>
    <g transform="rotate(32 160 88)"><rect x="152" y="40" width="14" height="78" rx="3" fill="#e09f3e"/><path d="M152 118h14l-7 16z" fill="#f3dcb4"/><path d="M156 128h6l-3 6z" fill="#2b2620"/><rect x="152" y="40" width="14" height="10" rx="3" fill="#c0392b"/></g>
  </svg>`;
}

async function showLibrary(my) {
  app.className = 'view-library';
  const notebooks = await store.listNotebooks();
  const pages = await store.allPages();
  const counts = new Map();
  pages.forEach((p) => counts.set(p.notebookId, (counts.get(p.notebookId) || 0) + 1));

  const results = h('div', { class: 'results', 'aria-live': 'polite' });
  const grid = h('div', { class: 'nb-grid' });
  const q = h('input', { class: 'search', type: 'search', placeholder: t('search'), 'aria-label': t('search'), 'aria-keyshortcuts': '/', enterkeyhint: 'search', autocomplete: 'off' });
  const clear = h('button', { class: 'icon-btn search-clear', type: 'button', title: t('clearSearch'), 'aria-label': t('clearSearch'), html: icon('close', 16), hidden: true,
    onclick: () => { q.value = ''; q.dispatchEvent(new Event('input')); q.focus(); } });
  const wrap = h('label', { class: 'search-wrap' }, h('span', { html: icon('search', 18), 'aria-hidden': 'true' }), q, clear, h('kbd', { class: 'search-hint', 'aria-hidden': 'true' }, '/'));
  const empty = notebooks.length === 0;
  q.addEventListener('input', () => {
    const term = q.value.trim();
    wrap.classList.toggle('has-value', !!q.value);
    clear.hidden = !q.value;
    const res = term ? search(notebooks, pages, q.value) : [];
    grid.hidden = !!term || empty; emptyBox.hidden = !!term || !empty;
    results.replaceChildren(...(term ? (res.length ? res.map(resultRow)
      : [h('div', { class: 'empty' }, h('span', { html: icon('search', 40), class: 'muted' }), h('h2', {}, t('noResultsFor', term)), h('p', {}, t('noResultsHint')),
        h('button', { class: 'btn', onclick: () => clear.click() }, t('clearSearch')))]) : []));
  });
  q.addEventListener('keydown', (e) => { if (e.key === 'Escape' && q.value) { e.stopPropagation(); clear.click(); } });

  const resultRow = (r) => h('button', { class: 'result', onclick: () => go(r.kind === 'page' ? `#/page/${r.page.id}` : `#/nb/${r.notebook.id}`) },
    h('span', { class: 'result-dot', style: { background: r.notebook.color } }),
    h('span', {}, h('strong', {}, r.kind === 'page' ? (r.page.title || t('untitled')) : r.notebook.title),
      r.kind === 'page' ? h('span', { class: 'muted' }, ' — ' + r.notebook.title) : null,
      r.text && r.kind === 'page' ? h('span', { class: 'snippet' }, r.text) : null));

  for (const nb of notebooks) {
    const n = counts.get(nb.id) || 0;
    const label = `${n} ${t(n === 1 ? 'pageOne' : 'pages')}`;
    grid.appendChild(h('div', { class: 'nb-card' },
      h('button', { class: 'nb-cover', style: { '--c': nb.color }, onclick: () => go(`#/nb/${nb.id}`), 'aria-label': `${t('open')} ${nb.title}, ${label}` },
        h('span', { class: 'nb-cover-title' }, nb.title),
        h('span', { class: 'nb-badge', title: label, 'aria-hidden': 'true' }, h('span', { html: icon('file', 12) }), String(n))),
      h('div', { class: 'nb-meta' },
        h('div', {}, h('div', { class: 'nb-title', title: nb.title }, nb.title), h('div', { class: 'muted small nb-date' }, shortDate(nb.updated))),
        h('button', { class: 'icon-btn', 'aria-label': `${t('more')}: ${nb.title}`, title: t('more'), html: icon('more'), onclick: (e) => notebookMenu(e.currentTarget, nb) }))));
  }
  grid.appendChild(h('button', { class: 'nb-card new', onclick: createNotebook },
    h('span', { class: 'nb-cover add' }, h('span', { class: 'add-icon', html: icon('plus', 28) })),
    h('div', { class: 'nb-title' }, t('newNotebook'))));
  grid.hidden = empty;

  const emptyBox = h('div', { class: 'empty', hidden: !empty },
    h('span', { html: emptyArt() }), h('h2', {}, t('emptyTitle')), h('p', {}, t('emptyText')),
    h('button', { class: 'btn primary', onclick: createNotebook, html: icon('plus', 18) + `<span style="display:inline">${t('newNotebook')}</span>` }));

  const top = h('header', { class: 'lib-top' },
    h('div', { class: 'brand' }, h('img', { src: 'icons/icon.svg', alt: '', width: 32, height: 32 }), h('span', {}, 'Kahie')),
    wrap,
    h('div', { class: 'lib-actions' },
      h('button', { class: 'btn primary', onclick: createNotebook, html: icon('plus', 18) + `<span>${t('newNotebook')}</span>`, title: t('newNotebook'), 'aria-label': t('newNotebook') }),
      h('button', { class: 'icon-btn', title: t('settings'), 'aria-label': t('settings'), html: icon('settings'), onclick: (e) => libraryMenu(e.currentTarget, notebooks, pages) })));
  if (my !== routeSeq) return;
  const warn = store.persistent() ? null : h('p', { class: 'warn', role: 'alert' }, h('span', { html: icon('warning', 18) }), t('notSaved'));
  app.append(top, h('main', { class: 'lib-main' }, warn, results, emptyBox, grid));
}

function libraryMenu(anchor, notebooks, pages) {
  const themeLabel = { auto: t('themeAuto'), light: t('themeLight'), dark: t('themeDark') };
  menu(anchor, [
    { label: t('import'), onClick: importFile },
    { label: t('backup'), onClick: () => download(notebookFile(notebooks, pages), `kahie-backup-${new Date().toISOString().slice(0, 10)}.kahie`) },
    { sep: true }, { header: t('theme') },
    ...THEMES.map((k) => ({ label: themeLabel[k], checked: settings.theme === k, onClick: () => { settings.theme = k; saveSettings(); applyTheme(k); } })),
    { sep: true }, { header: t('mode') },
    { label: t('simple'), checked: settings.mode !== 'advanced', onClick: () => { settings.mode = 'simple'; saveSettings(); } },
    { label: t('advanced'), checked: settings.mode === 'advanced', onClick: () => { settings.mode = 'advanced'; saveSettings(); } },
    { sep: true }, { header: t('language') },
    ...Object.entries(LANGS).map(([k, v]) => ({ label: v, checked: getLang() === k, onClick: () => { setLang(k); route(); } })),
    ...(deferredInstall ? [{ sep: true }, { label: t('install'), onClick: () => deferredInstall.prompt() }] : []),
    { sep: true }, { label: t('shortcuts'), hint: '?', onClick: showHelp },
  ]);
}

async function createNotebook() {
  const title = await promptText(t('newNotebook'), '', t('notebook'));
  if (title === null) return;
  const nb = newNotebook(title || t('notebook'), COVERS[Math.floor(Math.random() * COVERS.length)]);
  const page = newPage(nb.id, { template: 'lined' });
  await store.putMany([nb], [page]);
  go(`#/page/${page.id}`);
}

// From the page grid (`pages` given) the first item imports a PDF (the header button is hidden on phones); from the library it opens.
function notebookMenu(anchor, nb, pages = null) {
  menu(anchor, [
    pages ? { label: t('importPdf'), onClick: () => importPdf(nb, pages) } : { label: t('open'), onClick: () => go(`#/nb/${nb.id}`) },
    { label: t('rename'), onClick: async () => { const v = await promptText(t('rename'), nb.title); if (v) { nb.title = v; nb.updated = Date.now(); await store.putNotebook(nb); route(); } } },
    { header: t('color') },
    { label: t('color'), swatches: COVERS, current: nb.color, onPick: async (c) => { nb.color = c; await store.putNotebook(nb); route(); } },
    { sep: true },
    { label: t('exportNotebook'), onClick: async () => download(notebookFile([nb], await store.listPages(nb.id)), safeName(nb.title) + '.kahie') },
    { label: t('printNotebook'), onClick: async () => printPages(await store.listPages(nb.id)) },
    { sep: true },
    { label: t('delete'), danger: true, onClick: async () => { if (await confirmBox(t('confirmDeleteNotebook', nb.title))) { await store.deleteNotebook(nb.id); route(); } } },
  ]);
}

async function importFile() {
  const file = await pickFile('.kahie,.json,application/json');
  if (!file) return;
  try {
    const data = normaliseImport(JSON.parse(await file.text()));
    await store.putMany(data.notebooks, data.pages);
    toast(t('importDone', data.notebooks.length));
    route();
  } catch (e) {
    console.error(e);
    toast(t('importFail'));
  }
}

// ---------- notebook ----------
async function showNotebook(id, my) {
  const nb = (await store.listNotebooks()).find((n) => n.id === id);
  if (!nb) { go(''); return; }
  const pages = await store.listPages(id);
  if (my !== routeSeq) return;
  app.className = 'view-notebook';
  const grid = h('div', { class: 'page-grid' });
  const thumbs = [];
  pages.forEach((p, i) => {
    const c = h('canvas', { class: 'thumb' });
    thumbs.push([c, p]);
    const name = p.title || t('untitled');
    grid.appendChild(h('div', { class: 'page-card' },
      h('button', { class: 'thumb-btn', onclick: () => go(`#/page/${p.id}`), 'aria-label': `${t('page')} ${i + 1}: ${name}` }, c),
      h('div', { class: 'page-meta' },
        h('span', { class: 'page-num', 'aria-hidden': 'true' }, String(i + 1)),
        h('span', { class: 'page-name' + (p.title ? '' : ' muted'), title: name, 'aria-hidden': 'true' }, name),
        h('button', { class: 'icon-btn', 'aria-label': `${t('more')}: ${t('page')} ${i + 1}`, title: t('more'), html: icon('more', 18), onclick: (e) => pageMenu(e.currentTarget, nb, pages, i) }))));
  });
  grid.appendChild(h('button', { class: 'page-card new', onclick: () => newPageDialog(nb, pages) },
    h('span', { class: 'add-icon', html: icon('plus', 28) }), h('span', {}, t('newPage'))));

  const rename = async () => {
    const v = await promptText(t('renameNotebook'), nb.title);
    if (v) { nb.title = v; nb.updated = Date.now(); await store.putNotebook(nb); route(); }
  };
  const count = `${pages.length} ${t(pages.length === 1 ? 'pageOne' : 'pages')}`;
  app.append(
    h('header', { class: 'lib-top nb-top' },
      h('button', { class: 'icon-btn', title: t('library'), 'aria-label': t('library'), html: icon('back'), onclick: () => go('') }),
      h('div', { class: 'nb-head' },
        h('span', { class: 'nb-swatch', style: { background: nb.color }, 'aria-hidden': 'true' }),
        h('div', { class: 'nb-head-text' },
          h('h1', { class: 'nb-heading' }, h('button', { class: 'nb-heading-btn', type: 'button', title: t('renameNotebook'), onclick: rename },
            h('span', { class: 'nb-heading-text' }, nb.title), h('span', { class: 'nb-heading-edit', 'aria-hidden': 'true', html: icon('edit', 16) }))),
          h('span', { class: 'muted small' }, count))),
      h('div', { class: 'lib-actions' },
        h('button', { class: 'btn pdf-btn', onclick: () => importPdf(nb, pages), html: icon('upload', 18) + '<span>PDF</span>', title: t('importPdf'), 'aria-label': t('importPdf') }),
        h('button', { class: 'btn primary', onclick: () => newPageDialog(nb, pages), html: icon('plus', 18) + `<span>${t('newPage')}</span>`, title: t('newPage'), 'aria-label': t('newPage') }),
        h('button', { class: 'icon-btn', title: t('more'), 'aria-label': `${t('more')}: ${nb.title}`, html: icon('more'), onclick: (e) => notebookMenu(e.currentTarget, nb, pages) }))),
    h('main', { class: 'lib-main' }, grid));
  const draw = () => thumbs.forEach(([c, p]) => drawThumb(c, p));
  draw();
  const off = onMathReady(draw);
  window.addEventListener('hashchange', off, { once: true });
}

function drawThumb(canvas, page) {
  const r = exportRect(page);
  const W = 180, k = W / r.w, H = Math.min(260, Math.round(r.h * k));
  const dpr = window.devicePixelRatio || 1;
  canvas.width = W * dpr; canvas.height = H * dpr;
  canvas.style.width = W + 'px'; canvas.style.height = H + 'px';
  const ctx = canvas.getContext('2d');
  ctx.setTransform(k * dpr, 0, 0, k * dpr, -r.x * k * dpr, -r.y * k * dpr);
  drawPage(ctx, page, { visible: r, scale: k, paperShadow: false });
}

function pageMenu(anchor, nb, pages, i) {
  const p = pages[i];
  const reorder = async (j) => {
    if (j < 0 || j >= pages.length) return;
    [pages[i], pages[j]] = [pages[j], pages[i]];
    pages.forEach((pg, k) => (pg.order = k));
    await store.putMany([], pages);
    route();
  };
  menu(anchor, [
    { label: t('open'), onClick: () => go(`#/page/${p.id}`) },
    { label: t('rename'), onClick: async () => { const v = await promptText(t('rename'), p.title); if (v !== null) { p.title = v; await store.putPage(p); route(); } } },
    { label: t('duplicate'), onClick: async () => {
      const copy = { ...structuredClone(p), id: uid(), order: p.order + 0.5, created: Date.now(), updated: Date.now() };
      const all = [...pages, copy].sort((a, b) => a.order - b.order);
      all.forEach((pg, k) => (pg.order = k));
      await store.putMany([], all);
      route();
    } },
    { label: t('moveUp'), onClick: () => reorder(i - 1) },
    { label: t('moveDown'), onClick: () => reorder(i + 1) },
    { sep: true },
    { label: t('delete'), danger: true, onClick: async () => { if (await confirmBox(t('confirmDeletePage'))) { await store.deletePage(p.id); route(); } } },
  ]);
}

async function newPageDialog(nb, pages, after = null) {
  let template = settings.lastTemplate || 'lined', size = settings.lastSize || 'A4';
  // ARIA radio group: one tab stop, arrow keys move and select.
  const opts = (list, cur, label, set) => h('div', { class: 'choice-row', role: 'radiogroup', 'aria-label': label,
    onkeydown: (e) => {
      const d = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[e.key];
      if (!d) return;
      e.preventDefault();
      const bs = [...e.currentTarget.querySelectorAll('.choice')];
      const n = bs[(bs.indexOf(document.activeElement) + d + bs.length) % bs.length];
      n.focus(); n.click();
    } },
    list.map((v) => h('button', {
      class: 'choice' + (v === cur ? ' active' : ''), type: 'button', role: 'radio', 'aria-checked': String(v === cur), tabindex: v === cur ? '0' : '-1',
      onclick: (e) => { set(v); e.currentTarget.parentNode.querySelectorAll('.choice').forEach((b) => { const on = b === e.currentTarget; b.classList.toggle('active', on); b.setAttribute('aria-checked', String(on)); b.tabIndex = on ? 0 : -1; }); },
    }, t(v))));
  const ok = await modal(t('newPage'), h('div', {},
    h('h3', {}, t('template')), opts(TEMPLATES, template, t('template'), (v) => (template = v)),
    h('h3', {}, t('size')), opts(Object.keys(PAGE_SIZES), size, t('size'), (v) => (size = v))),
  [{ label: t('cancel'), value: false }, { label: t('ok'), value: true, primary: true }]);
  if (!ok) return null;
  settings.lastTemplate = template; settings.lastSize = size; saveSettings();
  return insertPage(nb, pages, after, { template, size });
}

async function insertPage(nb, pages, after, opts) {
  const idx = after ? pages.findIndex((p) => p.id === after.id) + 1 : pages.length;
  const page = newPage(nb.id, { ...opts, order: idx });
  const all = [...pages.slice(0, idx), page, ...pages.slice(idx)];
  all.forEach((p, k) => (p.order = k));
  nb.updated = Date.now();
  await store.putMany([nb], all);
  go(`#/page/${page.id}`);
  return page;
}

async function importPdf(nb, pages) {
  const file = await pickFile('application/pdf');
  if (!file) return;
  let created;
  try { created = await pdfToPages(nb, pages, await file.arrayBuffer(), file.name.replace(/\.pdf$/i, ''), (n, total) => toast(t('pdfLoading', n, total), 60000)); }
  catch (e) { console.error(e); toast(t('importFail')); return; }
  toast('✓', 1200);
  if (created[0]) go(`#/page/${created[0].id}`);
}

// Each PDF page becomes a Kahie page with the rendered PDF as its background.
export async function pdfToPages(nb, pages, data, name, onProgress = () => {}) {
  const pdfjs = await import('../vendor/pdfjs/pdf.min.mjs');
  pdfjs.GlobalWorkerOptions.workerSrc = new URL('../vendor/pdfjs/pdf.worker.min.mjs', import.meta.url).href;
  const doc = await pdfjs.getDocument({ data, isEvalSupported: false }).promise;
  const created = [];
  for (let n = 1; n <= doc.numPages; n++) {
    onProgress(n, doc.numPages);
    const pg = await doc.getPage(n);
    const vp1 = pg.getViewport({ scale: 1 });
    const w = 794, k = w / vp1.width, hh = Math.round(vp1.height * k);
    const vp = pg.getViewport({ scale: k * 2 });
    const c = document.createElement('canvas');
    c.width = Math.round(vp.width); c.height = Math.round(vp.height);
    const ctx = c.getContext('2d');
    ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, c.width, c.height);
    // 'print' intent renders without requestAnimationFrame, so imports finish in background tabs.
    await pg.render({ canvasContext: ctx, viewport: vp, intent: 'print' }).promise;
    const page = newPage(nb.id, { title: `${name} — ${n}`, template: 'blank', size: 'custom', order: pages.length + n });
    page.w = w; page.h = hh;
    page.background = { src: c.toDataURL('image/jpeg', 0.85), w, h: hh };
    created.push(page);
  }
  const all = [...pages, ...created];
  all.forEach((p, k) => (p.order = k));
  nb.updated = Date.now();
  await store.putMany([nb], all);
  return created;
}

// ---------- page ----------
async function showPage(id, my) {
  const page = await store.getPage(id);
  if (!page) { go(''); return; }
  const nb = (await store.listNotebooks()).find((n) => n.id === page.notebookId);
  if (!nb) { go(''); return; }
  const pages = await store.listPages(nb.id);
  if (my !== routeSeq) return;
  app.className = 'view-editor';
  editor = new Editor(app, {
    page, notebook: nb, pageIds: pages.map((p) => p.id), settings,
    saveSettings,
    save: async (p) => { await store.putPage(p); nb.updated = Date.now(); await store.putNotebook(nb); },
    back: () => go(`#/nb/${nb.id}`),
    goto: (pid) => go(`#/page/${pid}`),
    addPage: (cur) => insertPage(nb, pages, cur, { template: cur.template, size: cur.size === 'custom' ? 'A4' : cur.size }),
  });
  editor.stage.dataset.tool = editor.tool;
  if (/[?&]debug/.test(location.search)) window.kahieEditor = editor;
}

// ---------- first run ----------
async function firstRun() {
  if ((await store.listNotebooks()).length) return false;
  const nb = newNotebook(t('myNotebook'), COVERS[0]);
  const page = newPage(nb.id, { template: 'lined', title: '' });
  await store.putMany([nb], [page]);
  location.hash = `#/page/${page.id}`;
  return true;
}

// ---------- PWA ----------
let deferredInstall = null;
window.addEventListener('beforeinstallprompt', (e) => { e.preventDefault(); deferredInstall = e; });
if ('serviceWorker' in navigator && location.protocol !== 'file:' && !/[?&]nosw/.test(location.search)) {
  navigator.serviceWorker.register('sw.js').catch((e) => console.warn('SW', e));
}

// ---------- global keys, first-run hint ----------
function typing(e) {
  const el = e.target;
  return el instanceof HTMLInputElement || el instanceof HTMLTextAreaElement || el instanceof HTMLSelectElement || el?.isContentEditable;
}
document.addEventListener('keydown', (e) => {
  if (e.defaultPrevented || e.ctrlKey || e.metaKey || e.altKey || typing(e) || document.querySelector('.modal-back, .menu')) return;
  if (e.key === '/' && app.classList.contains('view-library')) { e.preventDefault(); app.querySelector('.search')?.focus(); }
  else if (e.key === '?') { e.preventDefault(); showHelp(); }
});

// A dismissible card instead of a toast, so it never hides the page for long.
function showHint() {
  if (settings.hintSeen) return;
  const done = () => { card.remove(); settings.hintSeen = true; saveSettings(); };
  const card = h('div', { class: 'hint-card', role: 'region', 'aria-label': t('welcome') },
    h('span', { class: 'hint-icon', html: icon('sparkle', 22) }),
    h('div', { style: { flex: 1 } }, h('strong', {}, t('welcome')), h('p', {}, t('welcomeText'))),
    h('button', { class: 'icon-btn', title: t('dismiss'), 'aria-label': t('dismiss'), html: icon('close', 18), onclick: done }));
  document.body.appendChild(card);
  // It is about the page editor: leaving the page (or 20 s) dismisses it, so it never sits over the library.
  const leave = () => { if (!location.hash.startsWith('#/page/')) { window.removeEventListener('hashchange', leave); if (card.isConnected) done(); } };
  window.addEventListener('hashchange', leave);
  setTimeout(() => card.isConnected && done(), 20000);
}

// ---------- boot ----------
(async function boot() {
  setLang(getLang());
  applyTheme(settings.theme);
  await store.open();
  window.addEventListener('hashchange', route);
  const fresh = await firstRun();
  if (!fresh) await route();
  if (fresh) showHint();
  setTimeout(preloadMath, 1500);
})();

