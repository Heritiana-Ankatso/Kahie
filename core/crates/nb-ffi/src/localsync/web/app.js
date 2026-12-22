// Kahie in a browser on the tablet's Wi-Fi (local sync, step 3; docs/local-sync.md).
// The tablet does every merge: this page sends finished strokes and erasures and draws the
// items the tablet sends back. Nothing is kept once the tab is closed.
'use strict';
const base = location.pathname.replace(/[^/]*$/, '');
const $ = (id) => document.getElementById(id);
const SIZES = { a3: [1123, 1587], a4: [794, 1123], a5: [559, 794], letter: [816, 1056],
  'ratio-16x9': [1280, 720], 'ratio-16x10': [1280, 800], 'ratio-4x3': [1280, 960], 'ratio-3x2': [1280, 853], 'ratio-21x9': [1280, 549] };
const BOARDS = { chalk_black: '#1c1f1d', chalk_green: '#2b5a43', chalk_grey: '#3d4348' };
const COLORS = [0x1e2a3a, 0xd23c3c, 0x2f6fde, 0x2e9a4e];
let info = null, ws = null, nb = null, pageIx = 0;
let items = new Map(), order = [], paper = { template: 'blank', size: 'a4', layers: [], layerOf: {} };
let view = { s: 1, ox: 0, oy: 0 }, fitted = false;
let tool = 'pen', color = COLORS[0], penSeen = false;
const pens = new Map(), images = new Map(), hidden = new Set();
let wet = null, wetSent = 0, erasing = null;

const hex = (c) => '#' + (c & 0xffffff).toString(16).padStart(6, '0');
function pageSize(s) {
  if (s === 'infinite') return null;
  s = s || 'a4';
  const land = s.endsWith('-landscape');
  const k = s.replace('-landscape', '');
  const m = /^([\d.]+)x([\d.]+)mm$/.exec(k);
  const wh = m ? [Math.round(+m[1] * 96 / 25.4), Math.round(+m[2] * 96 / 25.4)] : (SIZES[k] || SIZES.a4);
  return land ? [wh[1], wh[0]] : wh;
}
function status(t) { $('status').textContent = t; }

async function load() {
  try {
    const r = await fetch(base + 'api/notebooks', { cache: 'no-store' });
    if (!r.ok) throw new Error(await r.text());
    info = await r.json();
  } catch (e) {
    $('list').innerHTML = '';
    const p = document.createElement('p'); p.className = 'note';
    p.textContent = 'The tablet did not answer. Check that Kahie is open on it and that this computer is on the same Wi-Fi. (' + e.message + ')';
    $('list').append(p);
    return;
  }
  $('title').textContent = 'Kahie on ' + info.host;
  status(info.canWrite ? '' : 'Read only');
  const list = $('list'); list.innerHTML = '';
  if (!info.notebooks.length) { const p = document.createElement('p'); p.className = 'note'; p.textContent = 'No notebooks yet.'; list.append(p); }
  for (const n of info.notebooks) {
    const d = document.createElement('div'); d.className = 'nb';
    const h = document.createElement('h2'); h.textContent = n.title || 'Untitled'; d.append(h);
    n.pages.forEach((p, i) => {
      const b = document.createElement('button'); b.textContent = 'Page ' + (i + 1);
      b.onclick = () => openPage(n, i); d.append(b);
    });
    list.append(d);
  }
}

function connect() {
  ws = new WebSocket((location.protocol === 'https:' ? 'wss:' : 'ws:') + '//' + location.host + base + 'ws');
  ws.onopen = () => {
    const name = sessionStorage.getItem('kahieName') || 'Browser';
    ws.send(JSON.stringify({ t: 'name', name }));
    if (nb) send({ t: 'open', nb: nb.id, page: nb.pages[pageIx] });
    status(info && !info.canWrite ? 'Read only' : '');
  };
  ws.onmessage = (e) => onMessage(JSON.parse(e.data));
  ws.onclose = () => { status('Reconnecting…'); setTimeout(connect, 1500); };
}
function send(m) { if (ws && ws.readyState === 1) ws.send(JSON.stringify(m)); }

function onMessage(m) {
  if (m.t === 'items') {
    for (const it of m.upsert) items.set(it.id, it);
    order = m.order;
    for (const id of [...items.keys()]) if (!order.includes(id)) items.delete(id);
    for (const id of [...hidden]) if (!items.has(id)) hidden.delete(id);
    paper = { template: m.template, size: m.size, layers: m.layers || [], layerOf: m.layerOf || {} };
    if (wet && m.upsert.length) wet = null;
    if (!fitted) fit();
    draw();
  } else if (m.t === 'pen') {
    pens.set(m.id, { ...m, at: performance.now() });
    draw();
  } else if (m.t === 'missing') {
    status('This page is not on the tablet any more');
  }
}

function openPage(n, i) {
  if (!sessionStorage.getItem('kahieName') && info.canWrite) {
    const name = (prompt('Your name, shown to others writing on this page:', '') || '').trim();
    sessionStorage.setItem('kahieName', name.slice(0, 40) || 'Browser');
    send({ t: 'name', name: sessionStorage.getItem('kahieName') });
  }
  nb = n; pageIx = i; items = new Map(); order = []; pens.clear(); hidden.clear(); fitted = false;
  $('home').classList.add('hide'); $('page').classList.remove('hide');
  for (const id of ['back', 'prev', 'next', 'pageno']) $(id).classList.remove('hide');
  $('tools').classList.toggle('hide', !info.canWrite);
  $('title').textContent = n.title || 'Untitled';
  $('pageno').textContent = (i + 1) + ' / ' + n.pages.length;
  send({ t: 'open', nb: n.id, page: n.pages[i] });
  resize();
}
function closePage() {
  nb = null;
  $('home').classList.remove('hide'); $('page').classList.add('hide');
  for (const id of ['back', 'prev', 'next', 'pageno', 'tools']) $(id).classList.add('hide');
  load();
}

// ---------- drawing ----------
const cv = $('page'), ctx = cv.getContext('2d');
function resize() {
  const r = devicePixelRatio || 1;
  cv.width = innerWidth * r; cv.height = (innerHeight - 52) * r;
  cv.style.width = innerWidth + 'px'; cv.style.height = (innerHeight - 52) + 'px';
  draw();
}
function fit() {
  const sz = pageSize(paper.size) || [794, 1123];
  const w = innerWidth, h = innerHeight - 52;
  view.s = Math.min(w / (sz[0] + 40), 2.5);
  view.ox = (w - sz[0] * view.s) / 2; view.oy = 20 * view.s;
  fitted = true;
}
const toPage = (x, y) => [(x - view.ox) / view.s, (y - view.oy) / view.s];

function drawPaper(sz) {
  const t = paper.template;
  const [w, h] = sz || [cv.width, cv.height];
  ctx.strokeStyle = t === 'seyes' ? '#9bb6e0' : '#c9d2e3'; ctx.lineWidth = 1 / view.s;
  const lines = (step, x0) => { for (let y = step * 2; y < h; y += step) { ctx.beginPath(); ctx.moveTo(x0, y); ctx.lineTo(w, y); ctx.stroke(); } };
  if (t === 'lined' || t === 'cornell') lines(30, 0);
  else if (t === 'seyes') lines(7.56, 0);
  else if (t === 'grid' || t === 'axes') {
    for (let x = 0; x < w; x += 18.9) { ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, h); ctx.stroke(); }
    for (let y = 0; y < h; y += 18.9) { ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(w, y); ctx.stroke(); }
  } else if (t === 'dots') {
    ctx.fillStyle = '#b4bccc';
    for (let x = 18.9; x < w; x += 18.9) for (let y = 18.9; y < h; y += 18.9) ctx.fillRect(x - 0.8, y - 0.8, 1.6, 1.6);
  }
}

function drawStroke(c) {
  const p = c.points || [];
  if (!p.length) return;
  const hl = c.tool === 'highlighter';
  ctx.strokeStyle = ctx.fillStyle = hex(c.color);
  ctx.globalAlpha = hl ? 0.35 : 1;
  ctx.lineCap = hl ? 'butt' : 'round'; ctx.lineJoin = 'round';
  const w = c.width;
  ctx.setLineDash(c.dash === 'dashed' ? [3 * w, 2.2 * w] : c.dash === 'dotted' ? [0.01, 2.2 * w] : []);
  if (hl || c.dash || p.length > 1500) {
    ctx.lineWidth = w; ctx.beginPath(); let started = false;
    for (const q of p) {
      if (q.x == null) { started = false; continue; }
      if (!started) { ctx.moveTo(q.x, q.y); started = true; } else ctx.lineTo(q.x, q.y);
    }
    ctx.stroke();
  } else if (p.length === 1) {
    ctx.beginPath(); ctx.arc(p[0].x, p[0].y, w * (0.4 + 0.6 * (p[0].p ?? 0.5)) / 2, 0, 7); ctx.fill();
  } else {
    // Pressure: each segment at the width of its points.
    for (let i = 1; i < p.length; i++) {
      const a = p[i - 1], b = p[i];
      if (a.x == null || b.x == null) continue;
      ctx.lineWidth = w * (0.4 + 0.6 * (((a.p ?? 0.5) + (b.p ?? 0.5)) / 2));
      ctx.beginPath(); ctx.moveTo(a.x, a.y); ctx.lineTo(b.x, b.y); ctx.stroke();
    }
  }
  ctx.setLineDash([]); ctx.globalAlpha = 1;
}
function wrapText(text, r, size, font) {
  ctx.font = font; let y = r.y + size;
  for (const para of String(text).split('\n')) {
    let line = '';
    for (const word of para.split(' ')) {
      const t = line ? line + ' ' + word : word;
      if (ctx.measureText(t).width > r.w && line) { ctx.fillText(line, r.x, y); y += size * 1.3; line = word; } else line = t;
    }
    ctx.fillText(line, r.x, y); y += size * 1.3;
  }
}
function drawItem(it) {
  const c = it.content;
  switch (c.type) {
    case 'stroke': drawStroke(c); break;
    case 'text': ctx.fillStyle = hex(c.color); wrapText(c.text, c.rect, c.size, c.size + 'px system-ui, sans-serif'); break;
    case 'math': ctx.fillStyle = hex(c.color); wrapText(c.latex, c.rect, c.size, 'italic ' + c.size + 'px serif'); break;
    case 'plot':
      ctx.strokeStyle = '#8a93a6'; ctx.lineWidth = 1; ctx.strokeRect(c.rect.x, c.rect.y, c.rect.w, c.rect.h);
      ctx.fillStyle = '#5b6273'; wrapText(c.exprs.map((e) => 'y = ' + e).join('\n'), { ...c.rect, x: c.rect.x + 6 }, 13, '13px system-ui');
      break;
    case 'image': {
      let img = images.get(c.asset);
      if (!img) {
        img = new Image(); img.onload = draw; img.src = base + 'asset/' + nb.id + '/' + nb.pages[pageIx] + '/' + c.asset; images.set(c.asset, img);
      }
      if (img.complete && img.naturalWidth) ctx.drawImage(img, c.rect.x, c.rect.y, c.rect.w, c.rect.h);
      break;
    }
    case 'attachment':
      ctx.strokeStyle = '#8a93a6'; ctx.strokeRect(c.rect.x, c.rect.y, c.rect.w, c.rect.h);
      ctx.fillStyle = '#5b6273'; wrapText(c.name, { ...c.rect, x: c.rect.x + 6 }, 13, '13px system-ui');
      break;
  }
}
function visible(id) {
  const l = paper.layerOf[id] || 'base';
  const layer = paper.layers.find((x) => x.id === l);
  return !layer || layer.visible !== false;
}
function draw() {
  if (!nb) return;
  const r = devicePixelRatio || 1;
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.clearRect(0, 0, cv.width, cv.height);
  ctx.setTransform(r * view.s, 0, 0, r * view.s, r * view.ox, r * view.oy);
  const sz = pageSize(paper.size);
  if (sz) { ctx.fillStyle = BOARDS[paper.template] || '#ffffff'; ctx.shadowColor = 'rgba(0,0,0,.2)'; ctx.shadowBlur = 6; ctx.fillRect(0, 0, sz[0], sz[1]); ctx.shadowBlur = 0; }
  ctx.save(); if (sz) { ctx.beginPath(); ctx.rect(0, 0, sz[0], sz[1]); ctx.clip(); }
  drawPaper(sz);
  // Layers bottom to top, then the items' own order within a layer.
  const layerIx = (id) => { const i = paper.layers.findIndex((x) => x.id === (paper.layerOf[id] || 'base')); return i < 0 ? 0 : i; };
  const ids = order.filter((id) => items.has(id) && !hidden.has(id) && visible(id));
  ids.sort((a, b) => layerIx(a) - layerIx(b) || order.indexOf(a) - order.indexOf(b));
  for (const id of ids) drawItem(items.get(id));
  if (wet) drawStroke(wet);
  ctx.restore();
  // Other people's pens.
  const now = performance.now();
  ctx.setTransform(r, 0, 0, r, 0, 0);
  for (const [id, p] of pens) {
    const age = (now - p.at) / 3000;
    if (age > 1) { pens.delete(id); continue; }
    const x = p.x * view.s + view.ox, y = p.y * view.s + view.oy;
    ctx.globalAlpha = (p.active ? 1 : 0.6) * (1 - age * age);
    ctx.fillStyle = '#2f6fde'; ctx.beginPath(); ctx.arc(x, y, 5, 0, 7); ctx.fill();
    ctx.strokeStyle = '#fff'; ctx.lineWidth = 1.5; ctx.stroke();
    ctx.font = '12px system-ui'; const w = ctx.measureText(p.name).width;
    ctx.fillRect(x - w / 2 - 4, y - 30, w + 8, 18); ctx.fillStyle = '#fff'; ctx.fillText(p.name, x - w / 2, y - 17);
    ctx.globalAlpha = 1;
  }
  if (pens.size) setTimeout(() => requestAnimationFrame(draw), 100);
}

// ---------- input ----------
const touches = new Map();
let gesture = null, lastPen = 0;
function penAt(x, y, active) {
  const now = performance.now();
  if (active && now - lastPen < 50) return;
  lastPen = now; send({ t: 'pen', x, y, active });
}
function hits(px, py, radius) {
  const out = [];
  for (const id of order) {
    const it = items.get(id);
    if (!it || hidden.has(id) || it.content.type !== 'stroke' || !visible(id)) continue;
    const r = radius + it.content.width / 2;
    if (it.content.points.some((q) => q.x != null && Math.hypot(q.x - px, q.y - py) < r)) out.push(id);
  }
  return out;
}
cv.addEventListener('pointerdown', (e) => {
  cv.setPointerCapture(e.pointerId);
  if (e.pointerType === 'pen') penSeen = true;
  touches.set(e.pointerId, [e.offsetX, e.offsetY]);
  const drawsHere = info.canWrite && (e.pointerType !== 'touch' || !penSeen) && touches.size === 1 && e.button === 0;
  if (touches.size === 2) { wet = null; erasing = null; gesture = startGesture(); return; }
  if (!drawsHere) { gesture = startGesture(); return; }
  const [x, y] = toPage(e.offsetX, e.offsetY);
  if (tool === 'eraser') { erasing = new Set(hits(x, y, 8 / view.s)); erasing.forEach((id) => hidden.add(id)); draw(); return; }
  wet = { type: 'stroke', tool: tool === 'hl' ? 'highlighter' : 'pen', color: tool === 'hl' ? 0xf5d300 : color, width: tool === 'hl' ? 14 : 2.2, points: [{ x, y, p: e.pressure || 0.5 }] };
  penAt(x, y, true); draw();
});
cv.addEventListener('pointermove', (e) => {
  if (!touches.has(e.pointerId)) {
    if (e.pointerType === 'pen' && nb) { const [x, y] = toPage(e.offsetX, e.offsetY); penAt(x, y, false); }
    return;
  }
  touches.set(e.pointerId, [e.offsetX, e.offsetY]);
  if (gesture) { moveGesture(); return; }
  const [x, y] = toPage(e.offsetX, e.offsetY);
  if (erasing) { for (const id of hits(x, y, 8 / view.s)) { erasing.add(id); hidden.add(id); } draw(); return; }
  if (wet) {
    for (const ev of (e.getCoalescedEvents ? e.getCoalescedEvents() : [e])) {
      const [cx, cy] = toPage(ev.offsetX, ev.offsetY);
      wet.points.push({ x: cx, y: cy, p: ev.pressure || 0.5 });
    }
    penAt(x, y, true); draw();
  }
});
function up(e) {
  touches.delete(e.pointerId);
  if (gesture) { if (touches.size === 0) gesture = null; else gesture = startGesture(); return; }
  if (erasing) { if (erasing.size) send({ t: 'erase', ids: [...erasing] }); erasing = null; return; }
  if (wet) {
    const pts = []; for (const q of wet.points) pts.push(q.x, q.y, q.p);
    send({ t: 'stroke', tool: wet.tool, color: wet.color, width: wet.width, points: pts });
    const [x, y] = toPage(e.offsetX, e.offsetY); penAt(x, y, false);
    const mine = wet; setTimeout(() => { if (wet === mine) { wet = null; draw(); } }, 2500);
  }
}
cv.addEventListener('pointerup', up);
cv.addEventListener('pointercancel', up);
function startGesture() {
  const p = [...touches.values()];
  const c = p.length === 2 ? [(p[0][0] + p[1][0]) / 2, (p[0][1] + p[1][1]) / 2] : p[0];
  const d = p.length === 2 ? Math.hypot(p[0][0] - p[1][0], p[0][1] - p[1][1]) : 0;
  return { c, d, view: { ...view } };
}
function moveGesture() {
  const p = [...touches.values()], g = gesture;
  const c = p.length === 2 ? [(p[0][0] + p[1][0]) / 2, (p[0][1] + p[1][1]) / 2] : p[0];
  let s = g.view.s;
  if (p.length === 2 && g.d > 0) s = Math.min(8, Math.max(0.2, g.view.s * Math.hypot(p[0][0] - p[1][0], p[0][1] - p[1][1]) / g.d));
  view.s = s;
  view.ox = c[0] - (g.c[0] - g.view.ox) * s / g.view.s;
  view.oy = c[1] - (g.c[1] - g.view.oy) * s / g.view.s;
  draw();
}
cv.addEventListener('wheel', (e) => {
  e.preventDefault();
  if (e.ctrlKey || e.metaKey) {
    const f = Math.exp(-e.deltaY / 300), s = Math.min(8, Math.max(0.2, view.s * f));
    view.ox = e.offsetX - (e.offsetX - view.ox) * s / view.s; view.oy = e.offsetY - (e.offsetY - view.oy) * s / view.s; view.s = s;
  } else { view.ox -= e.deltaX; view.oy -= e.deltaY; }
  draw();
}, { passive: false });

// ---------- bar ----------
function setTool(t) {
  tool = t;
  for (const [id, v] of [['t-pen', 'pen'], ['t-hl', 'hl'], ['t-eraser', 'eraser']]) $(id).classList.toggle('on', v === t);
}
$('t-pen').onclick = () => setTool('pen');
$('t-hl').onclick = () => setTool('hl');
$('t-eraser').onclick = () => setTool('eraser');
for (const c of COLORS) {
  const b = document.createElement('button'); b.className = 'swatch' + (c === color ? ' on' : '');
  b.style.background = hex(c); b.setAttribute('aria-label', 'Colour ' + hex(c));
  b.onclick = () => { color = c; setTool('pen'); document.querySelectorAll('.swatch').forEach((x) => x.classList.toggle('on', x === b)); };
  $('colors').append(b);
}
$('back').onclick = closePage;
$('prev').onclick = () => { if (nb && pageIx > 0) openPage(nb, pageIx - 1); };
$('next').onclick = () => { if (nb && pageIx < nb.pages.length - 1) openPage(nb, pageIx + 1); };
addEventListener('resize', resize);
load().then(connect);
