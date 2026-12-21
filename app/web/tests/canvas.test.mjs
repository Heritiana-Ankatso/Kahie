import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';

// Every canvas in the app is layered (paper, wet ink, overlay), so each must composite normally with
// what lies under and over it. A desynchronized context may be sent straight to the display, skipping
// that compositing: on some Android phones the transparent wet-ink layer showed as solid black and hid
// the page at the first touch. Guard against the option coming back anywhere in the app.
const src = new URL('../src/', import.meta.url).pathname;
const files = (dir) => readdirSync(dir, { withFileTypes: true })
  .flatMap((d) => (d.isDirectory() ? files(join(dir, d.name)) : d.name.endsWith('.js') ? [join(dir, d.name)] : []));

test('no canvas context is created with desynchronized: true', () => {
  const offenders = [];
  for (const f of files(src)) {
    const code = readFileSync(f, 'utf8').replace(/\/\/.*$/gm, '');
    for (const m of code.matchAll(/getContext\s*\(([^)]*)\)/g)) if (/desynchronized/.test(m[1])) offenders.push(`${f}: ${m[0]}`);
  }
  assert.deepEqual(offenders, []);
});

test('the editor makes its wet-ink layer an ordinary 2D context', () => {
  const code = readFileSync(join(src, 'editor.js'), 'utf8');
  assert.match(code, /this\.wctx = this\.wet\.getContext\('2d'\);/);
});
