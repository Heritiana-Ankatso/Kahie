// The three size dots (small, medium, large) of each tool. The owner can set them for every tool on its own, e.g. a pen at
// 0.5 / 0.8 / 1.5 mm and a wide highlighter, and the choice is remembered in the settings (`sizes_<tool>`).
// Sizes are kept in page units (1/96 inch); the editor shows millimetres. Plain functions, easy to test.
import { MM } from './model.js';

export const DEFAULT_SIZES = { pen: [1.6, 3, 6], highlighter: [12, 20, 32], eraser: [8, 18, 40] };
export const SIZE_MM = { min: 0.1, max: 50 };

export const sizeTools = () => Object.keys(DEFAULT_SIZES);
export const toolKey = (tool) => (DEFAULT_SIZES[tool] ? tool : 'pen');

const valid = (a) => Array.isArray(a) && a.length === 3 && a.every((v) => Number.isFinite(v) && v > 0);
// The three sizes of a tool: the saved ones, or the defaults when nothing (or something broken) was saved.
export const sizesOf = (s, tool) => { const k = toolKey(tool), v = s['sizes_' + k]; return valid(v) ? v : DEFAULT_SIZES[k]; };
// The size in use: the chosen one if it is still one of the three, else the middle one.
export function currentSize(s, tool) {
  const k = toolKey(tool), w = s['w_' + k], list = sizesOf(s, k);
  return Number.isFinite(w) && list.some((x) => Math.abs(x - w) < 1e-6) ? w : list[1];
}

export const toMm = (units) => Math.round((units / MM) * 100) / 100;
export const fromMm = (mm) => (Number.isFinite(mm) && mm >= SIZE_MM.min && mm <= SIZE_MM.max ? mm * MM : null);

// Save new sizes (in mm, small to large) for a tool. Returns false when a value is out of range. The chosen dot stays chosen.
export function setSizesMm(s, tool, mms) {
  const k = toolKey(tool);
  const units = mms.map(fromMm);
  if (units.length !== 3 || units.some((u) => u === null)) return false;
  const was = sizesOf(s, k).findIndex((x) => Math.abs(x - currentSize(s, k)) < 1e-6);
  s['sizes_' + k] = units;
  s['w_' + k] = units[was < 0 ? 1 : was];
  return true;
}

export function resetSizes(s, tool) {
  const k = toolKey(tool);
  const was = sizesOf(s, k).findIndex((x) => Math.abs(x - currentSize(s, k)) < 1e-6);
  delete s['sizes_' + k];
  s['w_' + k] = DEFAULT_SIZES[k][was < 0 ? 1 : was];
}
