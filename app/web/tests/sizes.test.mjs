import test from 'node:test';
import assert from 'node:assert/strict';
import { sizesOf, currentSize, setSizesMm, resetSizes, DEFAULT_SIZES, toMm } from '../src/sizes.js';

test('defaults until a tool is customised', () => {
  assert.deepEqual(sizesOf({}, 'pen'), DEFAULT_SIZES.pen);
  assert.equal(currentSize({}, 'highlighter'), 20);
  assert.deepEqual(sizesOf({}, 'text'), DEFAULT_SIZES.pen);
});
test('each tool keeps its own sizes', () => {
  const s = {};
  assert.ok(setSizesMm(s, 'pen', [0.5, 0.8, 1.5]));
  assert.deepEqual(sizesOf(s, 'pen').map(toMm), [0.5, 0.8, 1.5]);
  assert.deepEqual(sizesOf(s, 'eraser'), DEFAULT_SIZES.eraser);
  assert.deepEqual(sizesOf(s, 'highlighter'), DEFAULT_SIZES.highlighter);
  assert.equal(toMm(currentSize(s, 'pen')), 0.8);
});
test('the chosen dot stays chosen when sizes change', () => {
  const s = { w_pen: 6 };
  setSizesMm(s, 'pen', [0.5, 0.8, 1.5]);
  assert.equal(toMm(currentSize(s, 'pen')), 1.5);
});
test('bad values are refused and broken saves ignored', () => {
  const s = {};
  assert.equal(setSizesMm(s, 'pen', [0, 1, 2]), false);
  assert.equal(setSizesMm(s, 'pen', [1, NaN, 2]), false);
  assert.equal(setSizesMm(s, 'pen', [1, 2, 999]), false);
  assert.equal(s.sizes_pen, undefined);
  assert.deepEqual(sizesOf({ sizes_pen: [1, 'x', 3] }, 'pen'), DEFAULT_SIZES.pen);
});
test('reset brings back the defaults', () => {
  const s = {};
  setSizesMm(s, 'eraser', [2, 4, 8]);
  resetSizes(s, 'eraser');
  assert.deepEqual(sizesOf(s, 'eraser'), DEFAULT_SIZES.eraser);
  assert.equal(currentSize(s, 'eraser'), 18);
});
