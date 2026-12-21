import test from 'node:test';
import assert from 'node:assert/strict';
import { barColors, addCustom, setAt, customColors, BASIC_PEN } from '../src/palette.js';

test('palette: four basic colours and no custom ones to start with', () => {
  assert.deepEqual(barColors({}, false), BASIC_PEN);
});

test('palette: a new colour goes first among the custom ones; two are kept by default; basic colours never move', () => {
  const s = {};
  addCustom(s, false, '#111111'); addCustom(s, false, '#222222'); addCustom(s, false, '#333333');
  assert.deepEqual(customColors(s, false), ['#333333', '#222222']);
  assert.deepEqual(barColors(s, false).slice(0, 4), BASIC_PEN);
  addCustom(s, false, BASIC_PEN[1]); addCustom(s, false, '#222222'); // already on the bar: nothing moves
  assert.deepEqual(customColors(s, false), ['#333333', '#222222']);
});

test('palette: the limit is a setting (0 keeps none), the highlighter has its own colours, setAt redefines in place', () => {
  const s = { customCount: 0 };
  addCustom(s, false, '#111111');
  assert.deepEqual(customColors(s, false), []);
  s.customCount = 3;
  addCustom(s, true, '#abcdef');
  assert.deepEqual(customColors(s, false), []);
  assert.deepEqual(customColors(s, true), ['#abcdef']);
  setAt(s, false, 0, '#000001');
  assert.equal(barColors(s, false)[0], '#000001');
  setAt(s, true, 4, '#fedcba');
  assert.deepEqual(customColors(s, true), ['#fedcba']);
});
