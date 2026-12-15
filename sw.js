// EchoVault service worker: makes the app installable and keeps a copy of the page for offline
// opens (Tailwind and fonts still come from their CDNs, so offline it looks unstyled).
// Only this app's own files (same origin, inside this folder) are handled, network first,
// so a new build shows up straight away. Whisper model files (Hugging Face / jsDelivr) are
// never touched here; transformers.js keeps its own cache for them.
const CACHE = 'echovault-shell-v2';
const SCOPE = new URL('./', self.location).href;
const SHELL = ['./', './index.html', './manifest.webmanifest', './icons/icon-192.png', './icons/icon-512.png'];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE)
      .then((cache) => cache.addAll(SHELL.map((p) => new URL(p, SCOPE).href)))
      .catch(() => {}) // never block install on a flaky network
      .then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k.startsWith('echovault-shell-') && k !== CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

// Android share sheet -> EchoVault: park the files, then open the page, which imports them.
async function receiveShare(request) {
  try {
    const form = await request.formData();
    const files = form.getAll('audio').filter((f) => f && typeof f === 'object' && 'size' in f);
    const cache = await caches.open('echovault-shared');
    let i = 0;
    for (const file of files) {
      const key = new URL(`./__shared/${Date.now()}_${i++}`, SCOPE).href;
      await cache.put(key, new Response(file, {
        headers: {
          'Content-Type': file.type || 'application/octet-stream',
          'X-File-Name': encodeURIComponent(file.name || 'shared-audio'),
          'X-Last-Modified': String(file.lastModified || Date.now())
        }
      }));
    }
  } catch (err) {
    // Fall through: the page will say nothing arrived.
  }
  return Response.redirect(new URL('./index.html?shared=1', SCOPE).href, 303);
}

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method === 'POST' && req.url.startsWith(new URL('./share-target', SCOPE).href)) {
    event.respondWith(receiveShare(req));
    return;
  }
  if (req.method !== 'GET' || !req.url.startsWith(SCOPE)) return;
  event.respondWith((async () => {
    try {
      const res = await fetch(req);
      if (res && res.ok && res.type === 'basic') {
        const copy = res.clone();
        const key = new URL(req.url); key.search = ''; // one copy per file, whatever ?record says
        caches.open(CACHE).then((c) => c.put(key.href, copy)).catch(() => {});
      }
      return res;
    } catch (err) {
      // Offline: the shortcut URL (?record=...) still opens the cached page.
      const cached = await caches.match(req, { ignoreSearch: true })
        || (req.mode === 'navigate' ? await caches.match(new URL('./index.html', SCOPE).href) : null);
      if (cached) return cached;
      throw err;
    }
  })());
});
