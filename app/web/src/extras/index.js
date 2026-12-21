// Kahie Extras: the optional download. Loaded only when the user has downloaded it (see ../extras-store.js).
// The page editor asks for `create(editor)`; everything here reaches the editor through the small hooks it exposes
// (startTool, hover, render, toolChanged, snapInterp, toolbarButton, dispose), so the app works the same without it.

import { t, addStrings } from '../i18n.js';
import { registerTemplate, drawWetSegment } from '../render.js';
import { uid, opAdd, opUpdate } from '../model.js';
import { STRINGS } from './strings.js';
import { PAPERS } from './papers.js';
import { createInstruments } from './instruments.js';
import { createPresent } from './present.js';

const ICONS = {
  ruler: '<path d="M21.3 15.3a2.4 2.4 0 0 1 0 3.4l-2.6 2.6a2.4 2.4 0 0 1-3.4 0L2.7 8.7a2.41 2.41 0 0 1 0-3.4l2.6-2.6a2.41 2.41 0 0 1 3.4 0Z" /><path d="m14.5 12.5 2-2" /><path d="m11.5 9.5 2-2" /><path d="m8.5 6.5 2-2" /><path d="m17.5 15.5 2-2" />',
  protractor: '<path d="M3 19a9 9 0 0 1 18 0Z" /><path d="M12 19v-3" /><path d="m7.5 17 1-1.7" /><path d="m16.5 17-1-1.7" />',
  laser: '<circle cx="12" cy="12" r="3" /><circle cx="12" cy="12" r="8" opacity=".45" />',
  curtain: '<rect x="3" y="4" width="18" height="16" rx="2" /><path d="M3 12h18" /><path d="m9 16 3 2 3-2" />',
  timer: '<path d="M10 2h4" /><path d="M12 14l3-3" /><circle cx="12" cy="14" r="8" />',
  replay: '<path d="M3 12a9 9 0 1 0 3-6.7L3 8" /><path d="M3 3v5h5" /><path d="m10 9 5 3-5 3z" />',
  arrow: '<path d="M5 19 19 5" /><path d="M10 5h9v9" />',
  darrow: '<path d="M5 19 19 5" /><path d="M10 5h9v9" /><path d="M14 19H5v-9" />',
  toolbox: '<path d="M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.8-3.8a6 6 0 0 1-7.9 7.9L6.9 19.1a2.1 2.1 0 0 1-3-3l7.7-7.7a6 6 0 0 1 7.9-7.9z" />',
};
function toolIcon(name, size = 22) {
  return `<svg class="icon" width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${ICONS[name]}</svg>`;
}

// Called each time the extras are (re)loaded: adds their strings and papers to the app.
export function activate() {
  addStrings(STRINGS);
  for (const [name, drawer] of Object.entries(PAPERS)) registerTemplate(name, drawer);
}

const GRID_STEP = 24; // the squared, dotted and axes papers
const GRID_PAPERS = ['grid', 'dots', 'axes'];

export function create(ed) {
  let layer = null, inst = null, present = null, advOpen = false;

  const snap = (v) => Math.round(v / GRID_STEP) * GRID_STEP;
  const snapPt = (p) => [snap(p[0]), snap(p[1])];

  // The line style of the next strokes and arrows; also applied to the strokes selected now (one undo step).
  function setLineStyle(v) {
    ed.settings.lineStyle = v;
    const next = ed.selectedItems().filter((it) => it.type === 'stroke').map((it) => {
      const { dash, dashLen, dashGap, ...rest } = it;
      return v === 'solid' ? rest : { ...rest, dash: v, ...dashAdvanced() };
    });
    if (next.length) ed.apply(opUpdate(ed.page, next));
  }

  // The advanced pattern (stretch of the dashes and of the gaps, 1 = usual): only the values that differ are stored.
  const clampScale = (v) => (Number.isFinite(v) ? Math.min(4, Math.max(0.25, v)) : 1);
  function dashAdvanced() {
    const len = clampScale(ed.settings.dashLen), gap = clampScale(ed.settings.dashGap);
    return { ...(len !== 1 ? { dashLen: len } : {}), ...(gap !== 1 ? { dashGap: gap } : {}) };
  }
  function setDashAdvanced(key, v) {
    ed.settings[key] = clampScale(v);
    const next = ed.selectedItems().filter((it) => it.type === 'stroke' && it.dash).map((it) => {
      const { dashLen, dashGap, ...rest } = it;
      return { ...rest, ...dashAdvanced() };
    });
    if (next.length) ed.apply(opUpdate(ed.page, next));
  }

  // Arrow tools: drag a straight line with a head at the end (or at both ends).
  function arrowStart(wx, wy, base) {
    const both = ed.tool === 'darrow';
    const color = ed.currentColor(), width = ed.currentWidth();
    const a = [wx, wy];
    let b = a;
    const draw = () => {
      ed.clearWet(); ed.prepWet();
      drawWetSegment(ed.wctx, [a[0], a[1], 0.5], [b[0], b[1], 0.5], width, color, false);
    };
    draw();
    return {
      ...base, kind: 'ext',
      move(ev, mx, my) { b = [mx, my]; draw(); },
      up() {
        if (Math.hypot(b[0] - a[0], b[1] - a[1]) * ed.view.s >= 12) {
          let ip = { kind: 'line', a, b };
          if (api.snapInterp) ip = api.snapInterp(ip);
          const item = {
            id: uid(), type: 'stroke', tool: 'pen', color, width, points: [[ip.a[0], ip.a[1], 0.5], [ip.b[0], ip.b[1], 0.5]],
            interp: { ...ip, show: true }, arrow: both ? 'both' : 'end',
          };
          if (ed.settings.lineStyle && ed.settings.lineStyle !== 'solid') Object.assign(item, { dash: ed.settings.lineStyle }, dashAdvanced());
          ed.apply(opAdd(ed.page, [item]));
        }
        requestAnimationFrame(() => { if (!ed.action) ed.clearWet(); });
      },
      cancel() { ed.clearWet(); },
    };
  }

  const api = {
    // Called by the editor once its page is built.
    attach() {
      layer = document.createElement('div');
      layer.className = 'ex-layer';
      layer.style.pointerEvents = 'none';
      ed.overlay.appendChild(layer);
      inst = createInstruments(ed, layer);
      present = createPresent(ed, layer);
    },

    // The extras' tools, for the editor's toolbar and Tools panel (same shape as the editor's own).
    defs() {
      const mk = (id, cat, icon, label, extra) => ({ id, cat, level: 3, kind: 'toggle', icon: id, iconHtml: toolIcon(icon), label, ...extra });
      const refresh = () => ed.renderToolbar();
      return [
        mk('ruler', 'geometry', 'ruler', t('exRuler'), { active: () => !!inst?.isOn('ruler'), run: () => { inst.toggle('ruler'); refresh(); } }),
        mk('protractor', 'geometry', 'protractor', t('exProtractor'), { active: () => !!inst?.isOn('protractor'), run: () => { inst.toggle('protractor'); refresh(); } }),
        mk('arrow', 'geometry', 'arrow', t('exArrow'), { kind: 'tool' }),
        mk('darrow', 'geometry', 'darrow', t('exDArrow'), { kind: 'tool' }),
        mk('laser', 'present', 'laser', t('exLaser'), { kind: 'tool' }),
        mk('curtain', 'present', 'curtain', t('exCurtain'), { active: () => !!present?.isOn('curtain'), run: () => { present.curtain(); refresh(); } }),
        mk('timer', 'present', 'timer', t('exTimer'), { active: () => !!present?.isOn('timer'), run: () => { present.timer(); refresh(); } }),
        mk('replay', 'present', 'replay', t('exReplay'), { kind: 'action', run: () => { present.replay(true); refresh(); } }),
      ];
    },

    // The advanced dash pattern of the line style now chosen, for the editor to put on the strokes it draws.
    dashAdvanced,

    // Writing comfort, shown in the Tools panel: stabilisation and grid snapping.
    optionsEl() {
      const wrap = document.createElement('div');
      wrap.className = 'tp-options';
      const paint = () => {
        const chip = (label, on, fn) => {
          const b = document.createElement('button');
          b.type = 'button'; b.className = 'chip' + (on ? ' active' : ''); b.setAttribute('aria-pressed', String(on)); b.textContent = label;
          b.addEventListener('click', () => { fn(); ed.saveSettings(); paint(); });
          return b;
        };
        const lbl = document.createElement('span');
        lbl.className = 'tp-lead'; lbl.textContent = t('exStab');
        const ls = document.createElement('span');
        ls.className = 'tp-lead'; ls.textContent = t('exLineStyle');
        const style = (ed.settings.lineStyle || 'solid');
        // Advanced (closed until opened): how long the dashes are and how far apart, for dashed and dotted lines only.
        const adv = document.createElement('details');
        adv.className = 'tp-adv';
        adv.open = !!advOpen;
        adv.addEventListener('toggle', () => { advOpen = adv.open; });
        const sum = document.createElement('summary');
        sum.textContent = t('exAdvanced');
        adv.append(sum);
        const slider = (labelKey, key) => {
          const row = document.createElement('label');
          row.className = 'tp-adv-row';
          const name = document.createElement('span');
          name.textContent = t(labelKey);
          const input = document.createElement('input');
          input.type = 'range'; input.min = '0.25'; input.max = '4'; input.step = '0.05';
          input.value = String(clampScale(ed.settings[key]));
          const val = document.createElement('output');
          val.textContent = '×' + (+input.value).toFixed(2).replace(/\.?0+$/, '');
          input.addEventListener('input', () => { val.textContent = '×' + (+input.value).toFixed(2).replace(/\.?0+$/, ''); });
          input.addEventListener('change', () => { setDashAdvanced(key, +input.value); ed.saveSettings(); });
          row.append(name, input, val);
          return row;
        };
        if (style === 'dashed') adv.append(slider('exDashLen', 'dashLen'));
        adv.append(slider(style === 'dotted' ? 'exDotGap' : 'exDashGap', 'dashGap'));
        const reset = document.createElement('button');
        reset.type = 'button'; reset.className = 'chip'; reset.textContent = t('exDashReset');
        reset.addEventListener('click', () => { setDashAdvanced('dashLen', 1); setDashAdvanced('dashGap', 1); ed.saveSettings(); paint(); });
        adv.append(reset);
        wrap.replaceChildren(ls,
          ...[['solid', 'exSolid'], ['dashed', 'exDashed'], ['dotted', 'exDotted']].map(([v, k]) => chip(t(k), style === v, () => setLineStyle(v))),
          ...(style === 'solid' ? [] : [adv]),
          lbl,
          ...[[0, 'exStabOff'], [1, 'exStabLight'], [2, 'exStabStrong']].map(([v, k]) => chip(t(k), (ed.settings.stabilize | 0) === v, () => { ed.settings.stabilize = v; })),
          chip(t('exSnap'), !!ed.settings.snapGrid, () => { ed.settings.snapGrid = !ed.settings.snapGrid; }));
      };
      paint();
      return wrap;
    },

    // The pen on the ruler's edge, and the laser pointer, take the pointer before the normal tools.
    startTool(e, wx, wy, sx, sy, base) {
      if (ed.tool === 'laser') return present.laserStart(e, wx, wy, sx, sy, base);
      if (ed.tool === 'arrow' || ed.tool === 'darrow') return arrowStart(wx, wy, base);
      return inst?.startEdge(e, wx, wy, base) || null;
    },
    hover(e, sx, sy) { if (ed.tool === 'laser') present?.laserHover(e, sx, sy); },
    render() { inst?.place(); },
    changed() { ed.renderToolbar(); },
    toolChanged(name, prev) {
      if (prev === 'laser' && name !== 'laser') present?.laserOff();
    },

    // Tidy shapes land on the grid when the page has one and the option is on.
    snapInterp(ip) {
      if (!ed.settings.snapGrid || !GRID_PAPERS.includes(ed.page.template)) return ip;
      if (ip.kind === 'line') { const a = snapPt(ip.a), b = snapPt(ip.b); return a[0] === b[0] && a[1] === b[1] ? ip : { ...ip, a, b }; }
      if (ip.kind === 'polygon') {
        const points = ip.points.map(snapPt);
        const distinct = new Set(points.map((p) => p.join(','))).size === points.length;
        return distinct ? { ...ip, points } : ip;
      }
      if (ip.kind === 'ellipse') return { ...ip, cx: snap(ip.cx), cy: snap(ip.cy) };
      return ip;
    },

    dispose() { inst?.dispose(); present?.dispose(); layer?.remove(); },
  };
  return api;
}
