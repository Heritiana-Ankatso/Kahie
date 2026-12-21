import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { newPage, History, opAdd, opRemove, opBatch, invert, EXTRA_TEMPLATES, TEMPLATES, normaliseImport, newNotebook } from '../src/model.js';
import { erasePieces, pathLength } from '../src/ink.js';

const stroke = (id, points) => ({ id, type: 'stroke', tool: 'pen', color: '#000', width: 3, points });
const line = (x0, x1, y = 0) => stroke('s', [[x0, y, 0.5], [x1, y, 0.5]]);

// ---- partial eraser ----
test('erasePieces: a miss returns null, a cut in the middle gives two pieces with a gap the size of the eraser', () => {
  const pts = [[0, 0, 0.5], [100, 0, 0.5]];
  assert.equal(erasePieces(pts, [50, 30], [50, 30], 5), null);
  const out = erasePieces(pts, [50, 0], [50, 0], 5);
  assert.equal(out.length, 2);
  const left = out[0], right = out[1];
  assert.ok(left[left.length - 1][0] <= 45.5 && left[left.length - 1][0] > 40, 'left piece ends at the eraser, not at the stored point');
  assert.ok(right[0][0] >= 54.5 && right[0][0] < 60);
  assert.ok(pathLength(left) + pathLength(right) > 80);
});

test('erasePieces: a sweep across the whole stroke leaves nothing; a cut at the end leaves one piece; pressure is kept', () => {
  const pts = [[0, 0, 0.2], [100, 0, 0.8]];
  assert.deepEqual(erasePieces(pts, [-10, 0], [110, 0], 5), []);
  const end = erasePieces(pts, [100, 0], [100, 0], 10);
  assert.equal(end.length, 1);
  assert.ok(end[0][0][2] >= 0.19 && end[0][end[0].length - 1][2] > 0.2 && end[0][end[0].length - 1][2] < 0.8, 'pressure interpolated');
});

test('erasePieces: a speck left by an eraser pass is dropped', () => {
  const out = erasePieces([[0, 0, 0.5], [10, 0, 0.5]], [6, 0], [30, 0], 5);
  assert.ok(out === null || out.every((p) => pathLength(p) >= 2));
});

// ---- batch ops ----
test('history: a batch (partial erase) is one undo step and keeps the drawing order', () => {
  const page = newPage('nb');
  const h = new History(page);
  h.do(opAdd(page, [stroke('a', [[0, 0]]), stroke('b', [[0, 10], [100, 10]]), stroke('c', [[0, 20]])]));
  // Erase the middle of b: b out, its two pieces in at b's place.
  const rm = opRemove(page, ['b']);
  const add = { t: 'add', entries: [{ index: 1, item: stroke('b1', [[0, 10], [40, 10]]) }, { index: 2, item: stroke('b2', [[60, 10], [100, 10]]) }] };
  assert.equal(h.do(opBatch([rm, add])), true);
  assert.deepEqual(page.items.map((i) => i.id), ['a', 'b1', 'b2', 'c']);
  h.undo();
  assert.deepEqual(page.items.map((i) => i.id), ['a', 'b', 'c'], 'one undo brings the whole stroke back, in place');
  h.redo();
  assert.deepEqual(page.items.map((i) => i.id), ['a', 'b1', 'b2', 'c']);
  assert.deepEqual(invert(invert(opBatch([rm]))).ops.length, 1);
});

test('history: an empty batch is ignored', () => {
  const page = newPage('nb');
  const h = new History(page);
  assert.equal(h.do(opBatch([opRemove(page, ['nothing'])])), false);
  assert.equal(h.canUndo, false);
});

// ---- papers ----
test('a page keeps an extra paper name through import, even without the extras', () => {
  const nb = newNotebook('x');
  const p = { ...newPage(nb.id, { template: 'planner' }) };
  const out = normaliseImport({ notebooks: [nb], pages: [p, { ...p, template: 'nonsense' }] });
  assert.equal(out.pages[0].template, 'planner');
  assert.equal(out.pages[1].template, 'blank');
  assert.ok(EXTRA_TEMPLATES.includes('music'));
  assert.ok(TEMPLATES.includes('seyes') && TEMPLATES.includes('cornell'), 'Seyès and Cornell are in the default app, as on Android');
});

test('extra papers: every drawer returns lines inside the page, and texts are readable sizes', async () => {
  const { PAPERS, MM } = await import('../src/extras/papers.js');
  assert.deepEqual(Object.keys(PAPERS).sort(), [...EXTRA_TEMPLATES].sort(), 'one drawer per declared paper');
  const paper = { w: 794, h: 1123 };
  for (const [name, draw] of Object.entries(PAPERS)) {
    const { lines = [], texts = [] } = draw({ x: 0, y: 0, ...paper }, paper);
    assert.ok(lines.length > 5, name + ' has lines');
    for (const l of lines) for (const q of [l.a, l.b]) assert.ok(q[0] >= -0.01 && q[0] <= paper.w + 0.01 && q[1] >= -0.01 && q[1] <= paper.h + 0.01, `${name}: line point ${q} on the paper`);
    for (const tx of texts) assert.ok(tx.size >= 12 && tx.x >= 0 && tx.y <= paper.h, `${name}: text "${tx.s}" fits`);
    // On an infinite canvas only the ruled and squared papers draw (as on Android); the others stay blank rather than guessing a size.
    const inf = draw({ x: -500, y: -500, w: 1000, h: 1000 }, null);
    if (!['squares5', 'graph', 'graph_red', 'graph_grey'].includes(name)) assert.deepEqual(inf.lines, []);
    else assert.ok(inf.lines.length > 5, name + ' draws on an infinite canvas');
  }
  const { BASIC_PAPERS } = await import('../src/papers.js');
  assert.deepEqual(Object.keys(BASIC_PAPERS).sort(), ['cornell', 'seyes']);
  for (const [name, draw] of Object.entries(BASIC_PAPERS)) assert.ok(draw({ x: 0, y: 0, ...paper }, paper).lines.length > 5, name + ' draws');
  const { lines } = BASIC_PAPERS.seyes({ x: 0, y: 0, w: 100, h: 100 }, null);
  const ys = [...new Set(lines.filter((l) => l.a[1] === l.b[1]).map((l) => Math.round(l.a[1] * 100) / 100))].sort((a, b) => a - b);
  assert.ok(Math.abs(ys[1] - ys[0] - 2 * MM) < 0.02, 'a line every 2 mm');
  const sq = PAPERS.squares5({ x: 0, y: 0, ...paper }, paper).lines.filter((l) => l.a[0] === l.b[0]).map((l) => l.a[0]);
  assert.ok(Math.abs(sq[1] - sq[0] - 5 * MM) < 0.01, 'squares every 5 mm');
});

// ---- instruments ----
test('instruments: local/world frames are inverse, the ruler edge is hit only near the long edges, angles snap to 15°', async () => {
  const { toLocal, toWorld, edgeHit, snapAngle, RULER, CM, lengthCm } = await import('../src/extras/instruments.js');
  const r = { x: 100, y: 50, a: Math.PI / 6 };
  const w = toWorld(r, 30, -12);
  const [u, v] = toLocal(r, w[0], w[1]);
  assert.ok(Math.abs(u - 30) < 1e-9 && Math.abs(v + 12) < 1e-9);
  const top = toWorld(r, 10, -RULER.W / 2);
  const hit = edgeHit(r, top[0], top[1] + 3, 8);
  assert.equal(hit.side, -1);
  assert.ok(Math.abs(hit.u - 10) < 2);
  assert.equal(edgeHit(r, ...toWorld(r, 10, 0), 8), null, 'the middle of the ruler is not an edge');
  assert.equal(edgeHit(r, ...toWorld(r, RULER.L, -RULER.W / 2), 8), null, 'beyond the end');
  assert.ok(Math.abs(snapAngle(0.02)) < 1e-12);
  assert.ok(Math.abs(snapAngle(Math.PI / 4 + 0.03) - Math.PI / 4) < 1e-12);
  assert.equal(snapAngle(0.1), 0.1);
  assert.ok(Math.abs(lengthCm([0, 0], [CM * 3, 0]) - 3) < 1e-9);
});

// ---- the optional download ----
test('extras are downloaded on request: every file of src/extras is listed, and none is precached by the service worker', async () => {
  const { EXTRAS_FILES, EXTRAS_CACHE } = await import('../src/extras-store.js');
  const onDisk = fs.readdirSync(new URL('../src/extras/', import.meta.url)).map((f) => 'extras/' + f).sort();
  assert.deepEqual([...EXTRAS_FILES].sort(), onDisk);
  const sw = fs.readFileSync(new URL('../sw.js', import.meta.url), 'utf8');
  assert.ok(sw.includes(`'${EXTRAS_CACHE}'`), 'the service worker knows the extras cache and keeps it when the app updates');
  assert.ok(!/'src\/extras\//.test(sw), 'not precached');
});

test('the app shell never imports the extras statically (so the default app does not need them)', () => {
  for (const f of fs.readdirSync(new URL('../src/', import.meta.url)).filter((x) => x.endsWith('.js'))) {
    const src = fs.readFileSync(new URL('../src/' + f, import.meta.url), 'utf8');
    assert.ok(!/^\s*import\s[^;]*from\s+'\.\/extras\//m.test(src), `${f} imports extras statically`);
  }
});

test('extras strings: English and French have the same keys', async () => {
  const { STRINGS } = await import('../src/extras/strings.js');
  assert.deepEqual(Object.keys(STRINGS.fr).sort(), Object.keys(STRINGS.en).sort());
});

// ---- tools by category and level ----
test('tools: the strip follows the profile, gathers by category and adds the latest other tools', async () => {
  const { stripIds, usable, byCategory, pushRecent, PROFILES, CATEGORIES } = await import('../src/tools.js');
  const d = (id, cat, level) => ({ id, cat, level });
  const all = [d('pen', 'write', 1), d('highlighter', 'write', 1), d('eraser', 'erase', 1), d('select', 'erase', 1), d('hand', 'erase', 2), d('text', 'insert', 1),
    d('image', 'insert', 2), d('math', 'maths', 2), d('plot', 'maths', 2), d('shapes', 'maths', 2), d('ruler', 'geometry', 3)];
  const simple = usable(all, 'simple');
  assert.deepEqual(simple.map((x) => x.id), ['pen', 'highlighter', 'eraser', 'select', 'text', 'ruler']);
  // No profile: unchanged default (basic tools); Advanced adds the advanced ones, still gathered by category.
  assert.deepEqual(stripIds({ defs: usable(all, 'simple').filter((x) => x.level < 3) }), ['pen', 'highlighter', 'eraser', 'select', 'text']);
  assert.deepEqual(stripIds({ defs: usable(all, 'advanced').filter((x) => x.level < 3) }), ['pen', 'highlighter', 'eraser', 'select', 'hand', 'text', 'image', 'math', 'plot', 'shapes']);
  // A profile lists its pins that exist; ones that do not (no extras) are skipped.
  const maths = stripIds({ profile: 'maths', defs: usable(all, 'advanced') });
  assert.deepEqual(maths, ['pen', 'eraser', 'select', 'math', 'plot', 'shapes', 'ruler']);
  // Recent tools join after the pins (in their category), at most two, the active one first.
  assert.deepEqual(stripIds({ profile: 'notes', defs: usable(all, 'advanced'), active: 'math', recent: ['hand', 'plot'] }), ['pen', 'highlighter', 'eraser', 'select', 'hand', 'text', 'math']);
  assert.deepEqual(byCategory(usable(all, 'advanced')).map((g) => g.cat), ['write', 'erase', 'insert', 'maths', 'geometry']);
  assert.deepEqual(byCategory(all).find((g) => g.cat === 'erase').items.map((x) => x.id), ['eraser', 'select', 'hand'], 'basic before advanced');
  assert.deepEqual(pushRecent(['a', 'b', 'c'], 'b'), ['b', 'a', 'c']);
  assert.equal(pushRecent(['1', '2', '3', '4', '5', '6'], '7').length, 6);
  for (const p of Object.values(PROFILES)) assert.ok(p.pins.length >= 5 && ['simple', 'advanced'].includes(p.mode));
  assert.equal(CATEGORIES.length, 6);
});

test('tools: every category and profile has an English and a French label', async () => {
  const src = fs.readFileSync(new URL('../src/i18n.js', import.meta.url), 'utf8');
  for (const k of ['cWrite', 'cErase', 'cInsert', 'cMaths', 'cGeometry', 'cPresent', 'pNotes', 'pMaths', 'pTeach', 'pSketch', 'allTools']) {
    assert.equal(src.split(`${k}:`).length - 1, 2, `${k} in both languages`);
  }
});

// ---- PDF pages as vectors ----
test('pdf backdrop: zoom steps are half-octaves, so a small zoom change reuses what is drawn', async () => {
  const { quantise } = await import('../src/pdfbg.js');
  assert.equal(quantise(1), 1);
  assert.ok(quantise(1.05) > 1.05 && quantise(1.05) <= 1.05 * 1.42);
  assert.equal(quantise(quantise(3.3)), quantise(3.3), 'stable');
  assert.ok(quantise(0.01) > 0);
});

// ---- line styles and arrows ----
test('drawStroke: the advanced dash length and gap stretch the pattern (kept between 0.25 and 4)', async () => {
  const { drawStroke } = await import('../src/render.js');
  const dashOf = (item) => {
    let d = null;
    const ctx = new Proxy({}, { get: (o, k) => (...a) => { if (k === 'setLineDash' && a[0].length) d = a[0]; }, set: () => true });
    drawStroke(ctx, { id: 'a', type: 'stroke', tool: 'pen', color: '#000', width: 3, points: [[0, 0, 0.5], [100, 0, 0.5]], ...item });
    return d;
  };
  const [on, off] = dashOf({ dash: 'dashed' });
  assert.deepEqual(dashOf({ dash: 'dashed', dashLen: 2, dashGap: 0.5 }), [on * 2, off * 0.5]);
  assert.deepEqual(dashOf({ dash: 'dashed', dashLen: 99, dashGap: 'x' }), [on * 4, off]);
  const dot = dashOf({ dash: 'dotted' });
  assert.deepEqual(dashOf({ dash: 'dotted', dashLen: 3, dashGap: 2 }), [dot[0], dot[1] * 2], 'dots keep their size; only the space changes');
});

test('drawStroke: dashed and dotted strokes set a dash pattern, an arrow adds a head, a plain stroke keeps filling its outline', async () => {
  const { drawStroke } = await import('../src/render.js');
  const mk = () => {
    const calls = [];
    return new Proxy({ calls }, { get: (o, k) => (k === 'calls' ? calls : (...a) => { calls.push([k, a]); }), set: (o, k, v) => { calls.push(['set:' + k, v]); return true; } });
  };
  const base = { id: 'a', type: 'stroke', tool: 'pen', color: '#000', width: 3, points: [[0, 0, 0.5], [100, 0, 0.5]] };
  const dashed = mk(); drawStroke(dashed, { ...base, dash: 'dashed' });
  assert.ok(dashed.calls.some(([k, a]) => k === 'setLineDash' && a[0].length === 2 && a[0][0] > 1));
  const dotted = mk(); drawStroke(dotted, { ...base, dash: 'dotted' });
  assert.ok(dotted.calls.some(([k, a]) => k === 'setLineDash' && a[0][0] < 0.1));
  const arrow = mk(); drawStroke(arrow, { ...base, arrow: 'both', interp: { kind: 'line', a: [0, 0], b: [100, 0], show: true } });
  assert.equal(arrow.calls.filter(([k]) => k === 'fill').length, 2, 'a head at each end');
  globalThis.Path2D ??= class { moveTo() {} lineTo() {} closePath() {} quadraticCurveTo() {} arc() {} };
  const plain = mk(); drawStroke(plain, base);
  assert.ok(!plain.calls.some(([k]) => k === 'setLineDash'));
});
