// The colour bar: a few basic colours that stay where they are (the owner's palette), then a few custom ones
// (2 by default, 0 to 4 in More). A colour picked or captured that is not on the bar goes first among the custom ones
// and pushes the oldest out. Plain functions on the settings object, so they are easy to test.

export const BASIC_PEN = ['#1d1d1f', '#2b59c3', '#d1495b', '#2a9d8f'];
export const BASIC_HL = ['#ffe066', '#9be564', '#7cc6fe', '#ff99c8'];
export const MAX_CUSTOM = 4;
export const DEFAULT_CUSTOM = 2;

const key = (hl, kind) => kind + (hl ? 'Hl' : 'Pen');
const same = (a, b) => String(a).toLowerCase() === String(b).toLowerCase();

export const customMax = (s) => Math.max(0, Math.min(MAX_CUSTOM, Number.isInteger(s.customCount) ? s.customCount : DEFAULT_CUSTOM));
export const basicColors = (s, hl) => (Array.isArray(s[key(hl, 'basic')]) && s[key(hl, 'basic')].length === 4 ? s[key(hl, 'basic')] : (hl ? BASIC_HL : BASIC_PEN));
export const customColors = (s, hl) => (Array.isArray(s[key(hl, 'custom')]) ? s[key(hl, 'custom')] : []).slice(0, customMax(s));
// What the bar shows, left to right.
export const barColors = (s, hl) => [...basicColors(s, hl), ...customColors(s, hl)];

// Colour c was picked or captured: unchanged when it is already on the bar, otherwise first of the custom colours.
export function addCustom(s, hl, c) {
  if (barColors(s, hl).some((x) => same(x, c))) return;
  s[key(hl, 'custom')] = [c, ...customColors(s, hl)].slice(0, customMax(s));
}

// Redefine the colour at bar position i (a basic one stays basic, a custom one is replaced in place).
export function setAt(s, hl, i, c) {
  const basic = basicColors(s, hl);
  if (i < basic.length) { s[key(hl, 'basic')] = basic.map((x, j) => (j === i ? c : x)); return; }
  const custom = customColors(s, hl);
  if (i - basic.length >= custom.length) return addCustom(s, hl, c);
  s[key(hl, 'custom')] = custom.map((x, j) => (j === i - basic.length ? c : x)).filter((x, j, a) => a.findIndex((y) => same(x, y)) === j);
}
