// Geometry instruments: a ruler and a protractor, in centimetres (1 cm = 96 / 2.54 px on the page, so a printed A4 page is true size).
// They float over the page, are not saved with it, and the pen can follow the ruler's edge for a straight line.

import { t, getLang } from '../i18n.js';
import { uid, opAdd } from '../model.js';
import { drawWetSegment } from '../render.js';

export const CM = 96 / 2.54;
const NS = 'http://www.w3.org/2000/svg';

// Ruler length and width in px, and the protractor's radius.
export const RULER = { L: 15 * CM, W: 3.2 * CM };
export const PROT_R = 6 * CM;

const rad = (d) => (d * Math.PI) / 180;

// Where world point (wx, wy) is in the instrument's own frame: u along its length, v across it.
export function toLocal(inst, wx, wy) {
  const dx = wx - inst.x, dy = wy - inst.y, c = Math.cos(inst.a), s = Math.sin(inst.a);
  return [dx * c + dy * s, -dx * s + dy * c];
}
export function toWorld(inst, u, v) {
  const c = Math.cos(inst.a), s = Math.sin(inst.a);
  return [inst.x + u * c - v * s, inst.y + u * s + v * c];
}

// If a pen touching down at (wx, wy) is on one of the ruler's long edges, say which edge and where along it.
// `tol` is a distance in world px (the caller converts a comfortable finger/pen distance at the current zoom).
export function edgeHit(ruler, wx, wy, tol) {
  const [u, v] = toLocal(ruler, wx, wy);
  if (Math.abs(u) > RULER.L / 2 + tol) return null;
  const side = v < 0 ? -1 : 1;
  if (Math.abs(Math.abs(v) - RULER.W / 2) > tol) return null;
  return { side, u: Math.max(-RULER.L / 2, Math.min(RULER.L / 2, u)) };
}

// Round an angle (radians) to a multiple of 15° when it is within 2.5° of one, so "horizontal" and "45°" are easy to hit.
export function snapAngle(a) {
  const step = rad(15), k = Math.round(a / step);
  return Math.abs(a - k * step) < rad(2.5) ? k * step : a;
}

export const lengthCm = (a, b) => Math.hypot(b[0] - a[0], b[1] - a[1]) / CM;

function el(name, attrs = {}, parent = null) {
  const e = document.createElementNS(NS, name);
  for (const [k, v] of Object.entries(attrs)) e.setAttribute(k, v);
  parent?.appendChild(e);
  return e;
}

export function createInstruments(ed, layer) {
  const svg = el('svg', { class: 'ex-svg', width: '100%', height: '100%' });
  svg.style.cssText = 'position:absolute;inset:0;pointer-events:none;overflow:hidden';
  layer.appendChild(svg);
  const tip = document.createElement('div');
  tip.className = 'ex-tip';
  tip.hidden = true;
  layer.appendChild(tip);
  const st = { ruler: null, protractor: null };
  const nodes = {};

  // ----- markup (rebuilt only when the zoom changes enough to change what is worth drawing) -----
  function rulerMarkup(g, s) {
    const { L, W } = RULER;
    el('rect', { x: -L / 2, y: -W / 2, width: L, height: W, rx: 6, fill: 'rgba(250,224,150,.55)', stroke: '#9a7b1c', 'stroke-width': 1.2, 'vector-effect': 'non-scaling-stroke' }, g);
    const mm = CM / 10;
    const showMm = mm * s >= 4;
    for (const side of [-1, 1]) {
      const y0 = side * W / 2;
      for (let i = 0; i <= Math.round((L / CM) * 10); i++) {
        const u = -L / 2 + i * mm;
        const cmTick = i % 10 === 0, half = i % 5 === 0;
        if (!cmTick && !half && !showMm) continue;
        const len = cmTick ? 14 : half ? 10 : 6;
        el('line', { x1: u, x2: u, y1: y0, y2: y0 - side * len, stroke: '#5b4a10', 'stroke-width': cmTick ? 1.3 : 1, 'vector-effect': 'non-scaling-stroke' }, g);
      }
    }
    // Numbers every cm along the upper edge, readable whatever the turn (they are in the ruler's frame).
    const fs = 11 / s;
    for (let c = 0; c <= Math.round(L / CM); c++) {
      if (c % (s < 0.5 ? 2 : 1)) continue;
      const tx = el('text', { x: -L / 2 + c * CM, y: -W / 2 + 16 + fs, 'text-anchor': 'middle', 'font-size': fs, fill: '#5b4a10', 'font-family': 'system-ui, sans-serif' }, g);
      tx.textContent = String(c);
    }
    const lab = el('text', { x: 0, y: 6 / s, 'text-anchor': 'middle', 'font-size': 11 / s, fill: '#7a6620', 'font-family': 'system-ui, sans-serif' }, g);
    lab.textContent = 'cm';
  }

  function protractorMarkup(g, s) {
    const R = PROT_R;
    el('path', { d: `M ${-R} 0 A ${R} ${R} 0 0 1 ${R} 0 Z`, fill: 'rgba(160,205,235,.42)', stroke: '#2f6a94', 'stroke-width': 1.2, 'vector-effect': 'non-scaling-stroke' }, g);
    el('circle', { cx: 0, cy: 0, r: 3 / s, fill: '#2f6a94' }, g);
    const step = R * rad(1) * s >= 3 ? 1 : 5;
    for (let d = 0; d <= 180; d += step) {
      const major = d % 10 === 0, half = d % 5 === 0;
      const len = major ? 14 : half ? 10 : 6;
      const c = Math.cos(rad(d)), sn = -Math.sin(rad(d));
      el('line', { x1: R * c, y1: R * sn, x2: (R - len) * c, y2: (R - len) * sn, stroke: '#1e4766', 'stroke-width': major ? 1.3 : 1, 'vector-effect': 'non-scaling-stroke' }, g);
      if (major && d % (s < 0.6 ? 30 : 10) === 0) {
        const fs = 10 / s;
        const tx = el('text', { x: (R - 26) * c, y: (R - 26) * sn + fs / 3, 'text-anchor': 'middle', 'font-size': fs, fill: '#1e4766', 'font-family': 'system-ui, sans-serif' }, g);
        tx.textContent = String(d);
        if (d % 30 === 0 && d > 0 && d < 180) { // the other scale (from the right), the one used from the other end of the baseline
          const t2 = el('text', { x: (R - 42) * c, y: (R - 42) * sn + fs / 3, 'text-anchor': 'middle', 'font-size': fs * 0.9, fill: '#4b7da1', 'font-family': 'system-ui, sans-serif' }, g);
          t2.textContent = String(180 - d);
        }
      }
    }
  }

  // ----- one instrument = a group that moves, and handles (turn, close) that stay one size on screen -----
  function build(name) {
    const g = el('g', { class: 'ex-inst ex-' + name });
    const body = el('g', { style: 'pointer-events:all;cursor:move' }, g);
    const handles = el('g', {}, g);
    const turn = el('g', { style: 'pointer-events:all;cursor:grab' }, handles);
    el('circle', { r: 16, fill: 'rgba(255,255,255,.92)', stroke: '#444', 'stroke-width': 1.2 }, turn);
    const arrow = el('path', { d: 'M -6 3 A 7 7 0 1 1 6 3 M 6 3 L 6 -2 M 6 3 L 1 3', fill: 'none', stroke: '#222', 'stroke-width': 1.5, 'stroke-linecap': 'round' }, turn);
    arrow.setAttribute('transform', 'translate(0 -1)');
    const close = el('g', { style: 'pointer-events:all;cursor:pointer' }, handles);
    el('circle', { r: 14, fill: 'rgba(255,255,255,.92)', stroke: '#444', 'stroke-width': 1.2 }, close);
    el('path', { d: 'M -5 -5 L 5 5 M 5 -5 L -5 5', stroke: '#222', 'stroke-width': 1.8, 'stroke-linecap': 'round' }, close);
    const title = (n, txt) => { const tt = el('title', {}, n); tt.textContent = txt; };
    title(turn, t('exTurn')); title(close, t('exCloseTool')); title(body, t('exMove'));
    svg.appendChild(g);
    nodes[name] = { g, body, turn, close, key: '' };
    wire(name);
  }

  function place(name) {
    const inst = st[name], n = nodes[name];
    if (!inst || !n) return;
    const s = ed.view.s;
    const key = String(Math.round(Math.log2(s) * 4));
    if (n.key !== key) { n.key = key; n.body.replaceChildren(); (name === 'ruler' ? rulerMarkup : protractorMarkup)(n.body, s); }
    const [sx, sy] = ed.toScreen(inst.x, inst.y);
    n.g.setAttribute('transform', `translate(${sx} ${sy}) rotate(${(inst.a * 180) / Math.PI})`);
    n.body.setAttribute('transform', `scale(${s})`);
    // The handles keep one size on screen: turn at the right-hand end, close at the left-hand end.
    const half = ((name === 'ruler' ? RULER.L : 2 * PROT_R) / 2) * s;
    n.turn.setAttribute('transform', `translate(${half + 26} 0)`);
    n.close.setAttribute('transform', `translate(${-half - 26} 0)`);
  }

  // With the pen (or highlighter) the ruler's long edges are for drawing, not for moving it: that touch goes to the page.
  const penOnEdge = (e) => {
    const r = st.ruler;
    if (!r || (ed.tool !== 'pen' && ed.tool !== 'highlighter')) return false;
    const [wx, wy] = ed.toWorld(...ed.localXY(e));
    return !!edgeHit(r, wx, wy, 16 / ed.view.s);
  };

  function wire(name) {
    const n = nodes[name];
    const stop = (e) => { if (name === 'ruler' && penOnEdge(e)) return; e.stopPropagation(); };
    n.g.addEventListener('pointerdown', stop); // so the page underneath never sees a touch that was on an instrument
    n.close.addEventListener('pointerdown', (e) => { e.preventDefault(); toggle(name, false); });
    n.body.addEventListener('pointerdown', (e) => {
      if (name === 'ruler' && penOnEdge(e)) return;
      e.preventDefault();
      const [sx, sy] = ed.localXY(e), [wx, wy] = ed.toWorld(sx, sy), inst = st[name];
      const off = [wx - inst.x, wy - inst.y];
      n.body.setPointerCapture(e.pointerId);
      const mv = (ev) => { const [mx, my] = ed.toWorld(...ed.localXY(ev)); inst.x = mx - off[0]; inst.y = my - off[1]; place(name); };
      const up = () => { n.body.removeEventListener('pointermove', mv); n.body.removeEventListener('pointerup', up); n.body.removeEventListener('pointercancel', up); };
      n.body.addEventListener('pointermove', mv); n.body.addEventListener('pointerup', up); n.body.addEventListener('pointercancel', up);
    });
    n.turn.addEventListener('pointerdown', (e) => {
      e.preventDefault();
      n.turn.setPointerCapture(e.pointerId);
      const inst = st[name];
      const mv = (ev) => {
        const [mx, my] = ed.toWorld(...ed.localXY(ev));
        let a = Math.atan2(my - inst.y, mx - inst.x);
        if (!ev.altKey) a = snapAngle(a);
        inst.a = a;
        place(name);
        const deg = ((Math.round((-a * 180) / Math.PI) % 360) + 360) % 360;
        showTip(ev, `${deg}°`);
      };
      const up = () => { tip.hidden = true; n.turn.removeEventListener('pointermove', mv); n.turn.removeEventListener('pointerup', up); n.turn.removeEventListener('pointercancel', up); };
      n.turn.addEventListener('pointermove', mv); n.turn.addEventListener('pointerup', up); n.turn.addEventListener('pointercancel', up);
    });
  }

  function showTip(e, text) {
    const [sx, sy] = ed.localXY(e);
    tip.textContent = text;
    tip.hidden = false;
    tip.style.left = sx + 16 + 'px';
    tip.style.top = sy - 34 + 'px';
  }

  function toggle(name, on = !st[name]) {
    if (on && !st[name]) {
      // Start in the middle of what is on screen, a little above centre so the page below stays in view.
      const [cx, cy] = ed.toWorld(ed.W / 2, ed.H * (name === 'protractor' ? 0.62 : 0.36));
      st[name] = { x: cx, y: cy, a: 0 };
      build(name);
      place(name);
    } else if (!on && st[name]) {
      st[name] = null;
      nodes[name].g.remove();
      delete nodes[name];
    }
    ed.ext?.changed?.();
  }

  // ----- pen along the ruler's edge -----
  // Returns an editor action, or null when the pen did not land on the ruler's edge.
  function startEdge(e, wx, wy, base) {
    const r = st.ruler;
    if (!r || (ed.tool !== 'pen' && ed.tool !== 'highlighter')) return null;
    const hit = edgeHit(r, wx, wy, 16 / ed.view.s);
    if (!hit) return null;
    const color = ed.currentColor(), width = ed.currentWidth(), hl = ed.tool === 'highlighter';
    const a = toWorld(r, hit.u, hit.side * RULER.W / 2);
    let b = a;
    const draw = () => {
      ed.clearWet(); ed.prepWet();
      drawWetSegment(ed.wctx, [a[0], a[1], 0.5], [b[0], b[1], 0.5], width, color, hl);
    };
    draw();
    navigator.vibrate?.(5);
    return {
      ...base, kind: 'ext',
      move(ev, mx, my, sx, sy) {
        const [u] = toLocal(r, mx, my);
        b = toWorld(r, Math.max(-RULER.L / 2, Math.min(RULER.L / 2, u)), hit.side * RULER.W / 2);
        draw();
        showTip(ev, lengthCm(a, b).toLocaleString(getLang(), { minimumFractionDigits: 1, maximumFractionDigits: 1 }) + ' cm');
      },
      up() {
        tip.hidden = true;
        if (lengthCm(a, b) * CM >= 3) {
          const n = Math.max(2, Math.ceil(Math.hypot(b[0] - a[0], b[1] - a[1]) / 40));
          const points = Array.from({ length: n + 1 }, (_, i) => [a[0] + ((b[0] - a[0]) * i) / n, a[1] + ((b[1] - a[1]) * i) / n, 0.5].map((v) => Math.round(v * 100) / 100));
          ed.apply(opAdd(ed.page, [{ id: uid(), type: 'stroke', tool: ed.tool, color, width, points }]));
        }
        requestAnimationFrame(() => { if (!ed.action) ed.clearWet(); });
      },
      cancel() { tip.hidden = true; },
    };
  }

  return {
    toggle, place: () => { place('ruler'); place('protractor'); },
    isOn: (n) => !!st[n], startEdge, rulerOn: () => !!st.ruler,
    dispose() { svg.remove(); tip.remove(); },
  };
}
