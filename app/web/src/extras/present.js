// Presenting tools: laser pointer, a curtain to reveal the page step by step, a countdown timer, and a replay of the page.
// All of them float over the page and are never saved with it.

import { t } from '../i18n.js';
import { toast } from '../ui.js';

const div = (cls, attrs = {}, ...kids) => {
  const e = document.createElement('div');
  e.className = cls;
  for (const [k, v] of Object.entries(attrs)) { if (k.startsWith('on')) e.addEventListener(k.slice(2), v); else e.setAttribute(k, v); }
  e.append(...kids.flat().filter(Boolean));
  return e;
};
const btn = (label, onclick, attrs = {}) => {
  const b = document.createElement('button');
  b.type = 'button'; b.className = 'ex-btn'; b.textContent = label; b.addEventListener('click', onclick);
  for (const [k, v] of Object.entries(attrs)) b.setAttribute(k, v);
  return b;
};
// Drag a floating panel by its header.
function draggable(panel, handle, bounds) {
  handle.addEventListener('pointerdown', (e) => {
    if (e.target.closest('button')) return;
    e.preventDefault(); e.stopPropagation();
    handle.setPointerCapture(e.pointerId);
    const r = panel.getBoundingClientRect(), b = bounds().getBoundingClientRect();
    const dx = e.clientX - r.left, dy = e.clientY - r.top;
    const mv = (ev) => {
      panel.style.left = Math.max(0, Math.min(b.width - 40, ev.clientX - b.left - dx)) + 'px';
      panel.style.top = Math.max(0, Math.min(b.height - 30, ev.clientY - b.top - dy)) + 'px';
      panel.style.right = 'auto'; panel.style.bottom = 'auto';
    };
    const up = () => { handle.removeEventListener('pointermove', mv); handle.removeEventListener('pointerup', up); handle.removeEventListener('pointercancel', up); };
    handle.addEventListener('pointermove', mv); handle.addEventListener('pointerup', up); handle.addEventListener('pointercancel', up);
  });
}

export function createPresent(ed, layer) {
  const state = { laser: null, curtain: null, timer: null, replay: null };

  // ---------- laser pointer ----------
  // A red dot follows the pointer; pressing leaves a trail that fades by itself. Nothing is written on the page.
  const TRAIL_MS = 1400;
  function laser() {
    if (state.laser) return state.laser;
    const cv = document.createElement('canvas');
    cv.className = 'ex-laser';
    cv.style.cssText = 'position:absolute;inset:0;width:100%;height:100%;pointer-events:none';
    layer.appendChild(cv);
    const L = { cv, trail: [], pos: null, down: false, raf: 0 };
    const frame = () => {
      L.raf = 0;
      const dpr = window.devicePixelRatio || 1, w = Math.round(ed.W * dpr), h = Math.round(ed.H * dpr);
      if (cv.width !== w || cv.height !== h) { cv.width = w; cv.height = h; }
      const g = cv.getContext('2d');
      g.setTransform(dpr, 0, 0, dpr, 0, 0);
      g.clearRect(0, 0, ed.W, ed.H);
      const now = performance.now();
      L.trail = L.trail.filter((p) => now - p.t < TRAIL_MS || p.brk);
      g.lineCap = 'round'; g.lineJoin = 'round';
      for (let i = 1; i < L.trail.length; i++) {
        const a = L.trail[i - 1], b = L.trail[i];
        if (b.brk) continue;
        const k = Math.max(0, 1 - (now - b.t) / TRAIL_MS);
        g.strokeStyle = `rgba(255,40,40,${0.15 + 0.7 * k})`;
        g.lineWidth = 3 + 5 * k;
        g.beginPath(); g.moveTo(a.x, a.y); g.lineTo(b.x, b.y); g.stroke();
      }
      if (L.pos) {
        g.fillStyle = 'rgba(255,40,40,.25)'; g.beginPath(); g.arc(L.pos[0], L.pos[1], 16, 0, 7); g.fill();
        g.fillStyle = '#ff2828'; g.beginPath(); g.arc(L.pos[0], L.pos[1], 6, 0, 7); g.fill();
      }
      if (L.trail.length) L.raf = requestAnimationFrame(frame);
    };
    L.kick = () => { if (!L.raf) L.raf = requestAnimationFrame(frame); };
    L.kick();
    state.laser = L;
    return L;
  }
  function laserOff() {
    const L = state.laser;
    if (!L) return;
    cancelAnimationFrame(L.raf); L.cv.remove(); state.laser = null;
  }
  const laserStart = (e, wx, wy, sx, sy, base) => {
    const L = laser();
    L.trail.push({ x: sx, y: sy, t: performance.now(), brk: true });
    L.pos = [sx, sy]; L.kick();
    return {
      ...base, kind: 'ext',
      move(ev, mx, my, x, y) { L.pos = [x, y]; L.trail.push({ x, y, t: performance.now() }); L.kick(); },
      up() { L.kick(); },
    };
  };
  const laserHover = (e, sx, sy) => {
    const L = sx === null ? state.laser : laser();
    if (!L) return;
    L.pos = sx === null ? null : [sx, sy]; L.kick();
  };

  // ---------- curtain ----------
  function curtain(on = !state.curtain) {
    if (!on) { state.curtain?.el.remove(); state.curtain = null; return; }
    if (state.curtain) return;
    const C = { dir: 'v', pos: Math.round(ed.H * 0.35) };
    const handle = div('ex-curtain-handle', { role: 'separator', 'aria-label': t('exCurtainHint') });
    const label = div('ex-curtain-label', {}, t('exCurtainHint'));
    handle.append(label,
      btn('⇄', (e) => { e.stopPropagation(); C.dir = C.dir === 'v' ? 'h' : 'v'; C.pos = Math.round((C.dir === 'v' ? ed.H : ed.W) * 0.35); paint(); }, { title: t('exCurtainTurn'), 'aria-label': t('exCurtainTurn') }),
      btn('✕', (e) => { e.stopPropagation(); curtain(false); ed.ext?.changed?.(); }, { title: t('exCloseTool'), 'aria-label': t('exCloseTool') }));
    const el = div('ex-curtain', {}, handle);
    const paint = () => {
      const max = C.dir === 'v' ? ed.H : ed.W;
      C.pos = Math.max(34, Math.min(max, C.pos));
      el.classList.toggle('ex-curtain-h', C.dir === 'h');
      if (C.dir === 'v') { el.style.width = '100%'; el.style.height = C.pos + 'px'; } else { el.style.height = '100%'; el.style.width = C.pos + 'px'; }
    };
    handle.addEventListener('pointerdown', (e) => {
      if (e.target.closest('button')) return;
      e.preventDefault(); e.stopPropagation();
      handle.setPointerCapture(e.pointerId);
      const mv = (ev) => { const [x, y] = ed.localXY(ev); C.pos = C.dir === 'v' ? y + 14 : x + 14; paint(); };
      const up = () => { handle.removeEventListener('pointermove', mv); handle.removeEventListener('pointerup', up); handle.removeEventListener('pointercancel', up); };
      handle.addEventListener('pointermove', mv); handle.addEventListener('pointerup', up); handle.addEventListener('pointercancel', up);
    });
    el.addEventListener('pointerdown', (e) => e.stopPropagation()); // the covered page takes no input
    layer.appendChild(el);
    C.el = el; C.paint = paint;
    state.curtain = C;
    paint();
  }

  // ---------- timer ----------
  const fmt = (s) => `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
  function beep() {
    try {
      const A = window.AudioContext || window.webkitAudioContext;
      const ctx = new A();
      [0, 0.28, 0.56].forEach((d) => {
        const o = ctx.createOscillator(), g = ctx.createGain();
        o.frequency.value = 880; o.connect(g); g.connect(ctx.destination);
        g.gain.setValueAtTime(0.0001, ctx.currentTime + d); g.gain.exponentialRampToValueAtTime(0.25, ctx.currentTime + d + 0.02); g.gain.exponentialRampToValueAtTime(0.0001, ctx.currentTime + d + 0.22);
        o.start(ctx.currentTime + d); o.stop(ctx.currentTime + d + 0.25);
      });
      setTimeout(() => ctx.close?.(), 1200);
    } catch { /* no sound: the panel still flashes */ }
  }
  function timer(on = !state.timer) {
    if (!on) { clearInterval(state.timer?.iv); state.timer?.el.remove(); state.timer = null; return; }
    if (state.timer) return;
    const T = { left: 0, running: false, iv: 0 };
    const big = div('ex-timer-time', { role: 'timer', 'aria-live': 'off' }, '0:00');
    const status = div('ex-timer-status', { 'aria-live': 'assertive' });
    const run = btn(t('exStart'), () => { if (T.running) pause(); else if (T.left > 0) start(); });
    const paint = () => { big.textContent = fmt(T.left); run.textContent = T.running ? t('exPause') : t('exStart'); run.disabled = T.left <= 0 && !T.running; };
    const pause = () => { T.running = false; clearInterval(T.iv); paint(); };
    const start = () => {
      T.running = true; el.classList.remove('ex-timer-done'); status.textContent = '';
      clearInterval(T.iv);
      T.iv = setInterval(() => {
        T.left = Math.max(0, T.left - 1);
        if (T.left === 0) { pause(); el.classList.add('ex-timer-done'); status.textContent = t('exTimeUp'); beep(); }
        paint();
      }, 1000);
      paint();
    };
    const head = div('ex-panel-head', {}, div('ex-panel-title', {}, t('exTimer')), btn('✕', () => { timer(false); ed.ext?.changed?.(); }, { title: t('exCloseTool'), 'aria-label': t('exCloseTool') }));
    const presets = div('ex-timer-presets', {}, [1, 2, 5, 10].map((m) => btn(t('exMin', m), () => { pause(); T.left = m * 60; el.classList.remove('ex-timer-done'); status.textContent = ''; start(); })),
      btn(t('exAddMin'), () => { T.left += 60; el.classList.remove('ex-timer-done'); status.textContent = ''; paint(); }));
    const el = div('ex-panel ex-timer', {}, head, big, status, presets, div('ex-timer-ctl', {}, run));
    el.addEventListener('pointerdown', (e) => e.stopPropagation());
    draggable(el, head, () => layer);
    layer.appendChild(el);
    T.el = el;
    state.timer = T;
    paint();
  }

  // ---------- replay ----------
  // Shows the page's items again one by one, in the order they were made. Editing is paused meanwhile.
  function replay(on = !state.replay) {
    if (!on) {
      const R = state.replay;
      if (!R) return;
      clearInterval(R.iv); R.el.remove(); R.block.remove();
      ed.hidden.clear(); ed.requestRender();
      state.replay = null;
      return;
    }
    if (state.replay) return;
    const items = ed.page.items.slice();
    if (!items.length) { toast(t('exReplayEmpty')); return false; }
    const R = { n: 0, playing: false, iv: 0 };
    const show = (n) => {
      R.n = Math.max(0, Math.min(items.length, n));
      ed.hidden = new Set(items.slice(R.n).map((i) => i.id));
      ed.requestRender();
      bar.style.setProperty('--p', (R.n / items.length) * 100 + '%');
      count.textContent = `${R.n} / ${items.length}`;
      play.textContent = R.playing ? '❚❚' : '▶';
      play.setAttribute('aria-label', R.playing ? t('exPause') : t('exPlay'));
    };
    const stop = () => { R.playing = false; clearInterval(R.iv); show(R.n); };
    const go = () => {
      if (R.n >= items.length) R.n = 0;
      R.playing = true; clearInterval(R.iv);
      R.iv = setInterval(() => { if (R.n >= items.length) return stop(); show(R.n + 1); if (R.n >= items.length) stop(); }, 550);
      show(R.n);
    };
    const bar = div('ex-replay-bar', {}, div('ex-replay-fill'));
    const count = div('ex-replay-count');
    const play = btn('▶', () => (R.playing ? stop() : go()), { title: t('exPlay') });
    const el = div('ex-panel ex-replay', {}, bar,
      div('ex-replay-ctl', {},
        btn('⏮', () => { stop(); show(0); }, { 'aria-label': t('exPrev') }),
        btn('◀', () => { stop(); show(R.n - 1); }, { title: t('exPrev'), 'aria-label': t('exPrev') }),
        play,
        btn('▶|', () => { stop(); show(R.n + 1); }, { title: t('exNext'), 'aria-label': t('exNext') }),
        count,
        btn('✕', () => { replay(false); ed.ext?.changed?.(); }, { title: t('exCloseTool'), 'aria-label': t('exCloseTool') })));
    const block = div('ex-block'); // takes the pointer so nothing is drawn while replaying
    el.addEventListener('pointerdown', (e) => e.stopPropagation());
    block.addEventListener('pointerdown', (e) => e.stopPropagation());
    layer.append(block, el);
    R.el = el; R.block = block;
    state.replay = R;
    show(0);
    go();
  }

  return {
    laserStart, laserHover, laserOff,
    curtain, timer, replay,
    isOn: (n) => !!state[n],
    dispose() { laserOff(); if (state.curtain) curtain(false); if (state.timer) timer(false); if (state.replay) replay(false); },
  };
}
