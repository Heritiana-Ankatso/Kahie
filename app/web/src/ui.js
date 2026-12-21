// Small DOM helpers: element builder, modal dialogs, toasts, menus.

import { t, getLang } from './i18n.js';
import { icon } from './icons.js';
import { PAGE_SIZES, CUSTOM_MM, customSizeFromMm, sizeToMm } from './model.js';

export function h(tag, attrs = {}, ...children) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v === undefined || v === null || v === false) continue;
    if (k.startsWith('on')) el.addEventListener(k.slice(2).toLowerCase(), v);
    else if (k === 'html') el.innerHTML = v;
    else if (k === 'style' && typeof v === 'object') for (const [p, val] of Object.entries(v)) p.startsWith('--') ? el.style.setProperty(p, val) : (el.style[p] = val);
    else if (v === true) el.setAttribute(k, '');
    else el.setAttribute(k, v);
  }
  for (const c of children.flat()) {
    if (c === null || c === undefined || c === false) continue;
    el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
  return el;
}

// Generic modal. `body` is a node; buttons: [{ label, value, primary, danger }].
// Focus is trapped inside the dialog and returned to the opener on close.
let modalSeq = 0;
export function modal(title, body, buttons = [{ label: t('ok'), value: true, primary: true }]) {
  return new Promise((resolve) => {
    const prev = document.activeElement;
    const close = (v) => { back.remove(); document.removeEventListener('keydown', onKey, true); prev?.focus?.(); resolve(v); };
    const focusables = () => [...box.querySelectorAll('button:not([disabled]), input:not([disabled]), textarea:not([disabled]), select:not([disabled]), [tabindex]:not([tabindex="-1"])')].filter((el) => el.offsetParent !== null || el === document.activeElement);
    const onKey = (e) => {
      if (e.key === 'Escape') { e.stopPropagation(); close(null); }
      else if (e.key === 'Tab') {
        const f = focusables();
        if (!f.length) { e.preventDefault(); return; }
        const first = f[0], last = f[f.length - 1];
        if (!box.contains(document.activeElement)) { e.preventDefault(); first.focus(); }
        else if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
        else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
      } else if (e.key === 'Enter' && !(e.target instanceof HTMLButtonElement) && (!(e.target instanceof HTMLTextAreaElement) || e.ctrlKey || e.metaKey)) {
        // Enter confirms; in a multi-line field Ctrl/Cmd+Enter does, so Enter can still start a new line.
        const p = buttons.find((b) => b.primary);
        if (p) { e.preventDefault(); e.stopPropagation(); close(typeof p.value === 'function' ? p.value() : p.value); }
      }
    };
    const id = 'modal-title-' + ++modalSeq;
    const box = h('div', { class: 'modal', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': title ? id : null, 'aria-label': title ? null : (body.textContent || '').trim().slice(0, 120) || null },
      title ? h('h2', { id }, title) : null,
      body,
      h('div', { class: 'modal-actions' }, buttons.map((b) => h('button', {
        class: 'btn' + (b.primary ? ' primary' : '') + (b.danger ? ' danger' : ''), type: 'button',
        onclick: () => close(typeof b.value === 'function' ? b.value() : b.value),
      }, b.label))));
    const back = h('div', { class: 'modal-back', onpointerdown: (e) => { if (e.target === back) close(null); } }, box);
    document.body.appendChild(back);
    document.addEventListener('keydown', onKey, true);
    setTimeout(() => (box.querySelector('input,textarea,select') || box.querySelector('.btn.primary') || box.querySelector('button'))?.focus({ preventScroll: true }), 20);
  });
}

export async function promptText(title, value = '', placeholder = '') {
  const input = h('input', { class: 'field', value, placeholder, 'aria-label': title });
  const v = await modal(title, input, [
    { label: t('cancel'), value: null },
    { label: t('ok'), value: () => input.value, primary: true },
  ]);
  return v === null ? null : v.trim();
}

// `label` names the action ("Delete", "Clear page"…) so the button says what it will do.
export function confirmBox(text, { label = t('delete'), danger = true } = {}) {
  return modal('', h('p', {}, text), [
    { label: t('cancel'), value: false },
    { label, value: true, primary: true, danger },
  ]);
}

// A row of chips that behaves as one ARIA radio group: one tab stop, arrow keys move and select.
export function choiceGroup(values, current, groupLabel, onPick, labelOf = t) {
  const mark = (row, on) => row.querySelectorAll('.choice').forEach((b) => {
    const sel = b === on;
    b.classList.toggle('active', sel); b.setAttribute('aria-checked', String(sel)); b.tabIndex = sel ? 0 : -1;
  });
  return h('div', { class: 'choice-row', role: 'radiogroup', 'aria-label': groupLabel,
    onkeydown: (e) => {
      const d = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[e.key];
      if (!d) return;
      e.preventDefault();
      const bs = [...e.currentTarget.querySelectorAll('.choice')];
      const n = bs[(bs.indexOf(document.activeElement) + d + bs.length) % bs.length];
      n.focus(); n.click();
    } },
  values.map((v) => h('button', {
    class: 'choice' + (v === current ? ' active' : ''), type: 'button', role: 'radio', 'aria-checked': String(v === current), tabindex: v === current ? '0' : '-1',
    onclick: (e) => { onPick(v); mark(e.currentTarget.parentNode, e.currentTarget); },
  }, labelOf(v))));
}

// Paper size chooser shared by "New page" and "Page setup": the named sizes, a custom size in millimetres and the
// infinite canvas. `state` is { size, w, h } and is updated as the person chooses (w and h in page units, for 'custom').
export function sizePicker(state, groupLabel = t('size')) {
  const mmField = (label, value, onInput) => h('label', { class: 'mm-field' }, label,
    h('input', { class: 'field', type: 'number', inputmode: 'decimal', min: CUSTOM_MM.min, max: CUSTOM_MM.max, step: 'any', value, 'aria-label': label,
      oninput: (e) => onInput(parseFloat(e.target.value)) }), ' mm');
  const cur = state.size === 'custom' && state.w ? sizeToMm(state) : { w: 210, h: 297 };
  const mm = { ...cur };
  const note = h('p', { class: 'mm-note', role: 'status' });
  const apply = () => {
    const sz = customSizeFromMm(mm.w, mm.h);
    if (sz) { state.w = sz.w; state.h = sz.h; }
    note.textContent = sz ? '' : t('customBad', CUSTOM_MM.min, CUSTOM_MM.max);
  };
  const box = h('div', { class: 'mm-row' }, mmField(t('width'), mm.w, (v) => { mm.w = v; apply(); }), ' × ', mmField(t('height'), mm.h, (v) => { mm.h = v; apply(); }), note);
  const show = () => { box.hidden = state.size !== 'custom'; };
  show();
  const group = choiceGroup([...Object.keys(PAGE_SIZES), 'custom'], state.size, groupLabel, (v) => {
    state.size = v; if (v === 'custom') apply(); show();
  }, (v) => (v === 'custom' ? t('customSize') : t(v)));
  return h('div', {}, group, box);
}

// Keyboard shortcuts help (also shown from the library and editor menus, and with "?").
export function showHelp() {
  const rows = [
    [t('pen'), ['P']], [t('highlighter'), ['H']], [t('eraser'), ['E']], [t('select'), ['V']], [t('text'), ['T']],
    [t('math') + ' / ' + t('plot'), ['M', 'G']],
    [t('undo') + ' / ' + t('redo'), ['Ctrl', 'Z', '·', 'Ctrl', 'Shift', 'Z']],
    [t('scDelete'), ['Del']], [t('scDuplicate'), ['Ctrl', 'D']],
    [t('scZoom'), ['+', '−']], [t('fitPage'), ['0']], [t('fullscreen'), ['F']], [t('scPan'), ['Space']],
    [t('scDeselect'), ['Esc']], [t('scSearch'), ['/']], [t('shortcuts'), ['?']],
  ];
  const list = h('ul', { class: 'shortcuts' }, rows.map(([label, keys]) => h('li', {},
    h('span', { class: 'sc-label' }, label),
    h('span', { class: 'sc-keys' }, keys.map((k) => (k === '·' ? h('span', { class: 'muted' }, '·') : h('kbd', {}, k)))))));
  return modal(t('help'), h('div', {}, h('p', { class: 'muted' }, t('helpText')), h('h3', {}, t('shortcuts')), list));
}

let toastTimer;
export function toast(text, ms = 2600) {
  let el = document.getElementById('toast');
  if (!el) { el = h('div', { id: 'toast', role: 'status', 'aria-live': 'polite', 'aria-atomic': 'true' }); document.body.appendChild(el); }
  el.textContent = text;
  el.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.remove('show'), ms);
}

// Popover menu anchored to a button. items: [{ label, onClick, checked, toggle, danger, sep, header, swatches, current, onPick }]
// Keyboard: Up/Down/Home/End move, Escape closes and returns focus to the anchor, Tab closes.
export function menu(anchor, items) {
  document.querySelectorAll('.menu').forEach((m) => m.remove());
  let closed = false;
  const close = (refocus = true) => {
    if (closed) return;
    closed = true;
    el.remove();
    document.removeEventListener('pointerdown', off, true);
    window.removeEventListener('resize', close);
    anchor.setAttribute?.('aria-expanded', 'false');
    if (refocus) anchor.focus?.();
  };
  const el = h('div', { class: 'menu', role: 'menu', onkeydown: (e) => {
    const btns = [...el.querySelectorAll('button')];
    const i = btns.indexOf(document.activeElement);
    const go = (n) => { e.preventDefault(); btns[(n + btns.length) % btns.length]?.focus(); };
    if (e.key === 'ArrowDown') go(i + 1);
    else if (e.key === 'ArrowUp') go(i < 0 ? btns.length - 1 : i - 1);
    else if (e.key === 'Home') go(0);
    else if (e.key === 'End') go(btns.length - 1);
    else if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); close(); }
    else if (e.key === 'Tab') close();
  } }, items.map((it) => {
    if (it.sep) return h('div', { class: 'menu-sep', role: 'separator' });
    if (it.header) return h('div', { class: 'menu-header', role: 'presentation' }, it.header);
    if (it.swatches) {
      return h('div', { class: 'menu-swatches', role: 'group', 'aria-label': it.label || null }, it.swatches.map((c) => h('button', {
        class: 'swatch' + (c === it.current ? ' active' : ''), style: { '--c': c }, role: 'menuitemradio', 'aria-checked': String(c === it.current),
        'aria-label': (it.label || '') + ' ' + c, title: c, onclick: () => { close(false); it.onPick(c); },
      })));
    }
    const isCheck = it.checked !== undefined;
    return h('button', {
      class: 'menu-item' + (it.danger ? ' danger' : ''), type: 'button', role: isCheck ? (it.toggle ? 'menuitemcheckbox' : 'menuitemradio') : 'menuitem',
      'aria-checked': isCheck ? String(!!it.checked) : null, tabindex: '-1',
      onclick: () => { close(false); it.onClick(); },
    }, h('span', { class: 'menu-check', html: it.checked ? icon('check', 16) : '' }), h('span', { class: 'menu-label' }, it.label), it.hint ? h('kbd', { class: 'menu-hint' }, it.hint) : null);
  }));
  document.body.appendChild(el);
  anchor.setAttribute?.('aria-haspopup', 'menu');
  anchor.setAttribute?.('aria-expanded', 'true');
  const r = anchor.getBoundingClientRect();
  const w = el.offsetWidth, hh = el.offsetHeight;
  el.style.left = Math.max(8, Math.min(window.innerWidth - w - 8, r.right - w)) + 'px';
  const below = r.bottom + 6, above = r.top - 6 - hh;
  const top = below + hh <= window.innerHeight - 8 ? below : above >= 8 ? above : Math.max(8, window.innerHeight - hh - 8);
  el.style.top = top + 'px';
  if (top < r.top) el.style.transformOrigin = 'bottom right';
  function off(e) { if (!el.contains(e.target) && !anchor.contains?.(e.target)) close(false); }
  setTimeout(() => document.addEventListener('pointerdown', off, true), 0);
  window.addEventListener('resize', close);
  (el.querySelector('[aria-checked="true"]') || el.querySelector('button'))?.focus();
  return el;
}

export function pickFile(accept, multiple = false) {
  return new Promise((resolve) => {
    const input = h('input', { type: 'file', accept, style: { display: 'none' } });
    if (multiple) input.multiple = true;
    input.addEventListener('change', () => { resolve(multiple ? [...input.files] : input.files[0] || null); input.remove(); });
    document.body.appendChild(input);
    input.click();
  });
}

export function readAsDataURL(file) {
  return new Promise((resolve, reject) => {
    const r = new FileReader();
    r.onload = () => resolve(r.result);
    r.onerror = () => reject(r.error);
    r.readAsDataURL(file);
  });
}

// Short, single-line date: "today", "3 days ago", "12 Nov", "12 Nov 2024".
export function shortDate(ts) {
  const d = new Date(ts), now = new Date();
  const day = (x) => Math.floor(new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime() / 864e5);
  const diff = day(now) - day(d);
  const lang = getLang();
  if (diff >= 0 && diff < 7) return new Intl.RelativeTimeFormat(lang, { numeric: 'auto' }).format(-diff, 'day');
  const sameYear = d.getFullYear() === now.getFullYear();
  return d.toLocaleDateString(lang, { day: 'numeric', month: 'short', ...(sameYear ? {} : { year: 'numeric' }) });
}

// ---------- theme: Light / Dark / Auto ----------
// <html data-theme> forces a theme; absent = follow the OS. index.html applies the saved choice before first paint.
export const THEMES = ['auto', 'light', 'dark'];
const BAR = { light: '#f6f3ec', dark: '#16181c' };

export function applyTheme(theme) {
  const root = document.documentElement;
  if (theme === 'light' || theme === 'dark') root.dataset.theme = theme;
  else delete root.dataset.theme;
  document.querySelectorAll('meta[name="theme-color"]').forEach((m) => {
    const scheme = /dark/.test(m.getAttribute('media') || '') ? 'dark' : 'light';
    m.content = BAR[theme === 'light' || theme === 'dark' ? theme : scheme];
  });
}
