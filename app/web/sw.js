// Offline cache for the app shell. Bump VERSION on every release.
const VERSION = 'kahie-v0.2.1';
const SHELL = [
  './', 'index.html', 'collect.html', 'styles.css', 'manifest.webmanifest',
  'icons/icon.svg', 'icons/icon-192.png', 'icons/icon-512.png', 'icons/maskable-192.png', 'icons/maskable-512.png',
  'src/app.js', 'src/collect.js', 'src/collect-prompts.js', 'src/editor.js', 'src/export.js', 'src/expr.js', 'src/i18n.js', 'src/icons.js', 'src/ink.js',
  'src/mathtex.js', 'src/model.js', 'src/render.js', 'src/search.js', 'src/shapes.js', 'src/store.js', 'src/ui.js',
  'vendor/mathjax/tex-svg-full.js',
  'vendor/pdfjs/pdf.min.mjs', 'vendor/pdfjs/pdf.worker.min.mjs',
  'vendor/fonts/inter/inter-latin-wght-normal.woff2', 'vendor/fonts/inter/inter-latin-ext-wght-normal.woff2',
];

self.addEventListener('install', (e) => {
  e.waitUntil(caches.open(VERSION).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting()));
});

self.addEventListener('activate', (e) => {
  e.waitUntil(caches.keys()
    .then((keys) => Promise.all(keys.filter((k) => k !== VERSION).map((k) => caches.delete(k))))
    .then(() => self.clients.claim()));
});

// Cache first (the app must work with no network); refresh in the background.
self.addEventListener('fetch', (e) => {
  const req = e.request;
  if (req.method !== 'GET' || new URL(req.url).origin !== location.origin) return;
  e.respondWith(caches.open(VERSION).then(async (cache) => {
    const hit = await cache.match(req, { ignoreSearch: true });
    const net = fetch(req).then((res) => {
      if (res.ok) cache.put(req, res.clone());
      return res;
    }).catch(() => null);
    if (hit) { e.waitUntil(net); return hit; }
    const res = await net;
    return res || (req.mode === 'navigate' ? cache.match('index.html') : Response.error());
  }));
});
