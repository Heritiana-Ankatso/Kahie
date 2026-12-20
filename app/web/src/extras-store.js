// Kahie Extras: an optional download. The app is complete without it; the extras add instruments, presenting tools,
// more papers and writing comforts. This module only installs, removes and loads them: it knows nothing of what they do.
//
// "Download" fetches the files in `extras/` once and keeps them in their own cache ('kahie-extras', which app updates
// never delete), so they then work with no network, like the rest of the app. Until then nothing from `extras/` is
// requested at all, and the service worker does not precache it.

export const EXTRAS_VERSION = '1';
export const EXTRAS_CACHE = 'kahie-extras';
// Paths relative to src/. A test checks that this lists every file of src/extras/.
export const EXTRAS_FILES = ['extras/index.js', 'extras/instruments.js', 'extras/present.js', 'extras/papers.js', 'extras/strings.js'];
const KEY = 'kahie.extras';

// { v, bytes } when the extras are installed on this device, otherwise null.
export function extrasState() {
  try {
    const s = JSON.parse(localStorage.getItem(KEY) || 'null');
    return s && typeof s.v === 'string' ? s : null;
  } catch { return null; }
}

const url = (f) => new URL('./' + f, import.meta.url);

// Fetch every file and keep it. Throws (and keeps nothing marked as installed) if one cannot be fetched.
export async function installExtras(onProgress = () => {}) {
  const cache = 'caches' in globalThis ? await caches.open(EXTRAS_CACHE) : null;
  const staged = [];
  let bytes = 0;
  for (let i = 0; i < EXTRAS_FILES.length; i++) {
    const u = url(EXTRAS_FILES[i]);
    // ?fresh makes the service worker go to the network instead of answering with an older copy.
    const res = await fetch(u.href + '?fresh=' + Date.now(), { cache: 'reload' });
    if (!res.ok) throw new Error(`${EXTRAS_FILES[i]}: HTTP ${res.status}`);
    bytes += (await res.clone().blob()).size;
    staged.push([u.href, res]);
    onProgress(i + 1, EXTRAS_FILES.length);
  }
  if (cache) for (const [href, res] of staged) await cache.put(href, res);
  try { localStorage.setItem(KEY, JSON.stringify({ v: EXTRAS_VERSION, bytes })); } catch {}
  return bytes;
}

export async function removeExtras() {
  try { localStorage.removeItem(KEY); } catch {}
  if ('caches' in globalThis) await caches.delete(EXTRAS_CACHE);
}

let loaded = null;
// The extras module when installed (and readable), otherwise null. A failure is never fatal: the app just runs without them.
export async function loadExtras() {
  const st = extrasState();
  if (!st) return null;
  try {
    loaded ??= await import('./extras/index.js');
    loaded.activate(); // registers its papers and strings (again after a removal and a new download)
    // An older copy than this version of the app: fetch the new one in the background, used from the next start.
    if (st.v !== EXTRAS_VERSION && navigator.onLine) installExtras().catch(() => {});
    return loaded;
  } catch (e) {
    console.warn('Kahie Extras could not be loaded', e);
    return null;
  }
}

export function formatBytes(n) {
  return n < 1024 * 100 ? Math.max(1, Math.round(n / 1024)) + ' KB' : (n / 1048576).toFixed(1) + ' MB';
}
