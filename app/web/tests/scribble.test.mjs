import test from 'node:test';
import assert from 'node:assert/strict';
import { ScribbleGrow, SCRIBBLE_MAX } from '../src/scribble.js';

test('scribble: a straight stroke never grows the eraser', () => {
  const s = new ScribbleGrow();
  for (let i = 0; i < 60; i++) s.move(i * 10, 0, i * 16);
  assert.equal(s.scale, 1);
});

test('scribble: rubbing back and forth grows it up to the cap, then calming down shrinks it', () => {
  const s = new ScribbleGrow();
  let t = 0;
  for (let i = 0; i < 80; i++) { s.move(i % 2 ? 0 : 40, 0, (t += 16)); }
  assert.ok(s.scale > 1.5);
  for (let i = 0; i < 400; i++) s.move(i % 2 ? 0 : 40, 0, (t += 16));
  assert.equal(s.scale, SCRIBBLE_MAX);
  for (let i = 0; i < 300; i++) s.move(1000 + i * 10, 0, (t += 16));
  assert.equal(s.scale, 1);
});

test('scribble: slow wiggles and jitter do not count', () => {
  const s = new ScribbleGrow();
  for (let i = 0; i < 40; i++) s.move(i % 2, 0, i * 16);
  for (let i = 0; i < 10; i++) s.move(i % 2 ? 0 : 40, 0, 1000 + i * 400);
  assert.equal(s.scale, 1);
});
