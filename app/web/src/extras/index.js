// Kahie Extras: the optional download. Loaded only when the user has downloaded it (see ../extras-store.js).
// The page editor asks for `create(editor)`; everything here reaches the editor through the small hooks it exposes
// (startTool, hover, render, toolChanged, snapInterp, toolbarButton, dispose), so the app works the same without it.

import { t, addStrings } from '../i18n.js';
import { registerTemplate } from '../render.js';
import { menu } from '../ui.js';
import { STRINGS } from './strings.js';
import { PAPERS } from './papers.js';
import { createInstruments } from './instruments.js';
import { createPresent } from './present.js';

const ICONS = {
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
  let layer = null, inst = null, present = null;

  const snap = (v) => Math.round(v / GRID_STEP) * GRID_STEP;
  const snapPt = (p) => [snap(p[0]), snap(p[1])];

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

    toolbarButton() {
      const active = ['ruler', 'protractor'].some((n) => inst?.isOn(n)) || ed.tool === 'laser' || ['curtain', 'timer', 'replay'].some((n) => present?.isOn(n));
      const b = document.createElement('button');
      b.type = 'button';
      b.className = 'tool' + (active ? ' active' : '');
      b.title = t('extras');
      b.setAttribute('aria-label', t('extras'));
      b.setAttribute('aria-haspopup', 'menu');
      b.innerHTML = toolIcon('toolbox');
      b.addEventListener('click', () => api.menu(b));
      return b;
    },

    menu(anchor) {
      const on = (n) => (inst.isOn(n) || present.isOn(n));
      const refresh = () => ed.renderToolbar();
      const stab = (v, label) => ({ label, checked: (ed.settings.stabilize | 0) === v, onClick: () => { ed.settings.stabilize = v; ed.saveSettings(); } });
      menu(anchor, [
        { header: t('exGeo') },
        { label: t('exRuler'), checked: on('ruler'), toggle: true, onClick: () => { inst.toggle('ruler'); refresh(); } },
        { label: t('exProtractor'), checked: on('protractor'), toggle: true, onClick: () => { inst.toggle('protractor'); refresh(); } },
        { sep: true }, { header: t('exPres') },
        { label: t('exLaser'), checked: ed.tool === 'laser', toggle: true, onClick: () => ed.setTool(ed.tool === 'laser' ? 'pen' : 'laser') },
        { label: t('exCurtain'), checked: on('curtain'), toggle: true, onClick: () => { present.curtain(); refresh(); } },
        { label: t('exTimer'), checked: on('timer'), toggle: true, onClick: () => { present.timer(); refresh(); } },
        { label: t('exReplay'), onClick: () => { present.replay(true); refresh(); } },
        { sep: true }, { header: t('exStab') },
        stab(0, t('exStabOff')), stab(1, t('exStabLight')), stab(2, t('exStabStrong')),
        { sep: true }, { header: t('exWrite') },
        { label: t('exSnap'), checked: !!ed.settings.snapGrid, toggle: true, onClick: () => { ed.settings.snapGrid = !ed.settings.snapGrid; ed.saveSettings(); } },
      ]);
    },

    // The pen on the ruler's edge, and the laser pointer, take the pointer before the normal tools.
    startTool(e, wx, wy, sx, sy, base) {
      if (ed.tool === 'laser') return present.laserStart(e, wx, wy, sx, sy, base);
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
