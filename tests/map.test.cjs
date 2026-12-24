// The memory map under real fingers, in a phone-sized Chrome. Run: node tests/map.test.cjs index.html [folder for pictures]
// Needs puppeteer-core, tailwindcss@3, postcss and Google Chrome.
const fs = require('fs');
const path = require('path');
const http = require('http');
const puppeteer = require('puppeteer-core');
const postcss = require('postcss');
const tailwind = require('tailwindcss');
const src = fs.readFileSync(process.argv[2] || 'index.html', 'utf8');
const shots = process.argv[3];
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0;
const check = (name, ok, got) => { if (!ok) failed++; console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${ok ? '' : ` -> ${JSON.stringify(got)}`}`); };
(async () => {
  // The page gets its styles from a CDN; here they're made from the same settings.
  const script = /<script>([^<]*tailwind\.config[\s\S]*?)<\/script>/.exec(src)[1];
  const sandbox = { tailwind: {}, window: {} };
  new Function('tailwind', 'window', script)(sandbox.tailwind, sandbox.window);
  const css = (await postcss([tailwind({ ...sandbox.tailwind.config, content: [{ raw: src }] })]).process('@tailwind base;@tailwind components;@tailwind utilities;', { from: undefined })).css;
  const html = src.replace('<script src="https://cdn.tailwindcss.com"></script>', () => `<script>window.tailwind={}</script><style>${css}</style>`)
    .replace('      function readChange(raw) {', '      window.__t = { get st() { return state; }, get map() { return graphEngine; }, x: (t) => extractEntities(t) };\n      function readChange(raw) {');
  const server = http.createServer((q, r) => { r.setHeader('content-type', 'text/html'); r.end(q.url.startsWith('/index') ? html : ''); }).listen(0);
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox'] });
  const page = await browser.newPage();
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await page.emulate({ viewport: { width: 412, height: 915, deviceScaleFactor: 2.6, isMobile: true, hasTouch: true }, userAgent: 'Mozilla/5.0 (Linux; Android 16; Pixel 10 Pro) AppleWebKit/537.36 Chrome/140 Mobile' });
  await page.emulateMediaFeatures([{ name: 'prefers-color-scheme', value: 'dark' }]);
  await page.setRequestInterception(true);
  page.on('request', (q) => (q.url().startsWith('http://localhost') || q.url().startsWith('blob:') ? q.continue() : q.abort()));
  // A saved key, so the Gemini key setup (v0.45) doesn't cover the map.
  await page.evaluateOnNewDocument(() => { try { localStorage.setItem('echovault_gemini_key', 'AIza' + 'x'.repeat(35)); } catch (_) {} });
  await page.goto(`http://localhost:${server.address().port}/index.html`);
  await sleep(1200);
  const texts = ['Bincang idea kedai kopi', 'Beli hadiah untuk diri sendiri', 'Besok hantar servis kereta', 'Planner, apa nak buat time cuti?', 'Nampak gaya meeting malam ni lepas Isyak kena postpone ke besok pagi',
    'Malam ni lepas Isyak ada meeting dengan Sid, Riana, Wani and also Aina online', 'Cuti kita pergi barbecue dekat Port Dickson, singgah Shah Alam', 'Minggu depan sebelum 22 hari bulan, boss Idham nak aku buat FA tokenization',
    'Jumpa Khushairi dekat Menara TM pasal meeting', 'Hello testing cubaan', 'Hello hello testing', 'Testing cubaan hello', 'Cubaan testing test', 'Hello cubaan tes', 'Call Riana pasal tokenization', 'Meeting dengan Idham di Menara TM'];
  const start = async (list) => {
    await page.evaluate((all) => {
      const T = window.__t;
      const mems = all.map((t, i) => ({ id: `n${i}`, createdAt: Date.now() - i * 3600000, transcript: t, entities: T.x(t), links: i > 8 && i < 13 ? [{ targetId: `n${i + 1}` }] : [] }));
      mems.push({ id: 'sf', createdAt: 1, transcript: 'Kopi dengan Khushairi', entities: { places: ['San Francisco Coffee', 'San Francisco Coffee Café in Menara TM'], contacts: ['Khushairi'], times: [], keywords: [] }, links: [] });
      T.st.memories = all.length ? mems : [];
      T.map.open(T.st.memories);
    }, list);
    await sleep(700);
  };
  const view = () => page.evaluate(() => { const m = window.__t.map; return { x: m.panX, y: m.panY, z: m.zoom, open: m.isOpen, busy: Boolean(m.rafId), heat: m.heat }; });
  const cdp = await page.createCDPSession();
  const touch = (type, pts) => cdp.send('Input.dispatchTouchEvent', { type, touchPoints: pts.map(([x, y], id) => ({ x, y, id })) });
  const swipe = async (from, to, steps = 12, wait = 12) => {
    await touch('touchStart', from);
    for (let i = 1; i <= steps; i++) { await touch('touchMove', from.map(([x, y], k) => [x + (to[k][0] - x) * i / steps, y + (to[k][1] - y) * i / steps])); await sleep(wait); }
  };
  const lift = () => touch('touchEnd', []);
  const shot = async (name) => { if (shots) await page.screenshot({ path: path.join(shots, `${name}.png`) }); };
  const reset = async () => { await page.evaluate(() => { const m = window.__t.map; m.fling = m.glide = null; m.fitView(0); }); await sleep(120); };

  await start(texts);
  for (let i = 0; i < 40 && (await view()).busy; i++) await sleep(100);
  await reset();
  await shot('map-dark');
  let a = await view();
  check('it settles and stops drawing', !a.busy && a.heat === 0, a);
  const inside = await page.evaluate(() => { const m = window.__t.map; const { w, h } = m.size(); const leg = document.getElementById('graphLegend').offsetHeight; return m.nodes.every((n) => { const s = m.spot(n, w, h); return s.x > 0 && s.x < w && s.y > 0 && s.y < h - leg; }); });
  check('everything fits above the legend when it opens', inside);
  const apart = await page.evaluate(() => { const m = window.__t.map; const { w, h } = m.size(); let n = 0; m.nodes.forEach((p, i) => m.nodes.slice(i + 1).forEach((q) => { const s = m.spot(p, w, h); const t = m.spot(q, w, h); if (Math.hypot(s.x - t.x, s.y - t.y) < s.r + t.r) n++; })); return n; });
  check('no two nodes overlap', apart === 0, apart);
  const named = await page.evaluate(() => { const m = window.__t.map; return m.nodes.filter((n) => n.kind === 'hub' && (n.hubType !== 'topic' || n.degree > 2) && !m.named.has(n.label)).map((n) => n.label); });
  check('every place, person and big topic has its name', named.length === 0, named);
  const cut = await page.evaluate(() => [...window.__t.map.cut]);
  check('no name is cut off by the edge', cut.length === 0, cut);
  const tall = await page.evaluate(() => { const ys = window.__t.map.nodes.map((n) => n.y * window.__t.map.zoom); return Math.max(...ys) - Math.min(...ys); });
  check('it uses the height of the screen', tall > 480, tall);
  check('every line joins a note to something in it', await page.evaluate(() => window.__t.map.edges.every((e) => e.source.kind === 'memory' && e.target.kind === 'hub')));
  check('two names of one place are one node', await page.evaluate(() => window.__t.map.nodes.filter((n) => /San Francisco/.test(n.label)).length) === 1);

  await swipe([[200, 300]], [[200, 700]], 40);
  let b = await view();
  check('one finger pans all the way', Math.abs(b.y - a.y - 400) < 12 && Math.abs(b.x - a.x) < 3, [a, b]);
  await lift(); await sleep(1700);
  let c = await view();
  check('and it glides on after a moving finger lifts', c.y - b.y > 20 && !c.busy, [b, c]);
  await reset(); a = await view();
  const node = await page.evaluate(() => { const m = window.__t.map; const { w, h } = m.size(); const r = document.getElementById('brainCanvas').getBoundingClientRect(); const n = m.nodes.find((x) => x.label === 'Menara TM'); const s = m.spot(n, w, h); return [s.x + r.left, s.y + r.top, n.x, n.y]; });
  await swipe([[node[0], node[1]]], [[node[0] - 90, node[1] + 60]], 15);
  await sleep(150); await lift(); await sleep(100);
  b = await view();
  const after = await page.evaluate(() => { const n = window.__t.map.nodes.find((x) => x.label === 'Menara TM'); return [n.x, n.y]; });
  check('a finger that starts on a node pans too', b.open && Math.abs(b.x - a.x + 90) < 4 && Math.abs(b.y - a.y - 60) < 4 && after[0] === node[2], [a, b, after]);

  await reset(); a = await view();
  await swipe([[180, 400], [230, 400]], [[80, 400], [330, 400]]);
  b = await view(); await lift();
  check('fingers apart: zooms in', b.z / a.z > 3 && b.z <= 4, [a, b]);
  await shot('map-zoomed');
  await swipe([[80, 400], [330, 400]], [[180, 400], [230, 400]]);
  c = await view(); await lift();
  check('fingers together: zooms out', c.z < b.z / 3, [b, c]);
  await reset(); a = await view();
  await swipe([[100, 300], [140, 360]], [[60, 240], [300, 600]]);
  b = await view(); await lift();
  const r = await page.evaluate(() => { const q = document.getElementById('brainCanvas').getBoundingClientRect(); return [q.left + q.width / 2, q.top + q.height / 2]; });
  const world = (v, x, y) => [(x - r[0] - v.x) / v.z, (y - r[1] - v.y) / v.z];
  const w0 = world(a, 120, 330); const w1 = world(b, 180, 420);
  check('what is between the fingers stays between them', Math.hypot(w0[0] - w1[0], w0[1] - w1[1]) * b.z < 45, [w0, w1]);
  await reset(); a = await view();
  await swipe([[160, 600], [260, 600]], [[160, 450], [260, 450]]);
  b = await view(); await lift();
  check('two fingers up: zooms in', b.z / a.z > 1.8, [a, b]);
  await swipe([[160, 400], [260, 400]], [[160, 600], [260, 600]]);
  c = await view(); await lift();
  check('two fingers down: zooms out', c.z < b.z * 0.6, [b, c]);
  await reset(); a = await view();
  await touch('touchStart', [[150, 400], [250, 400]]); await touch('touchMove', [[100, 400], [300, 400]]);
  b = await view();
  await touch('touchEnd', [[300, 400]]);
  await sleep(50); c = await view();
  check('lifting one of two fingers does not jump', Math.abs(c.x - b.x) < 2 && Math.abs(c.y - b.y) < 2, [b, c]);
  await lift();

  await reset(); a = await view();
  const empty = await page.evaluate(() => { for (let y = 120; y < 700; y += 10) for (let x = 20; x < 390; x += 10) if (!window.__t.map.hitTest(x, y, 24)) return [x, y]; return null; });
  await touch('touchStart', [empty]); await lift(); await sleep(60); await touch('touchStart', [empty]); await lift(); await sleep(500);
  b = await view();
  check('double-tap zooms in', b.open && b.z / a.z > 1.6, [empty, a, b]);
  await reset(); a = await view();
  await page.tap('#graphZoomInBtn'); await sleep(450); b = await view();
  check('the + button zooms in', b.z / a.z > 1.4, [a, b]);
  await page.tap('#graphZoomOutBtn'); await page.tap('#graphZoomOutBtn'); await sleep(500); c = await view();
  check('the - button, twice, zooms out twice', c.z < a.z * 0.75, [a, c]);
  await page.tap('#graphResetViewBtn'); await sleep(600); b = await view();
  check('the frame button shows everything again', Math.abs(b.z - a.z) < 0.02 && Math.abs(b.x - a.x) < 2, [a, b]);

  const colors = await page.evaluate(() => [...document.querySelectorAll('#graphLegend button')].map((q) => q.style.borderColor));
  const rgb = colors.map((q) => q.match(/\d+/g).map(Number));
  let near = 999;
  rgb.forEach((p, i) => rgb.slice(i + 1).forEach((q) => { near = Math.min(near, Math.hypot(...p.map((v, k) => v - q[k]))); }));
  check('the four colours are far apart', rgb.length === 4 && near > 100, [colors, near]);
  await page.tap('#graphLegend [data-kind="topic"]'); await sleep(200);
  check('a tap in the legend hides that kind', await page.evaluate(() => { const m = window.__t.map; return m.hidden.has('topic') && document.querySelector('[data-kind="topic"]').getAttribute('aria-pressed') === 'false'; }));
  await page.tap('#graphResetViewBtn'); await sleep(500);
  await shot('map-no-topics');
  await page.tap('#graphLegend [data-kind="topic"]'); await reset();
  const spot = await page.evaluate(() => { const m = window.__t.map; const { w, h } = m.size(); const q = document.getElementById('brainCanvas').getBoundingClientRect(); const s = m.spot(m.nodes.find((x) => x.label === 'Menara TM'), w, h); return [s.x + q.left, s.y + q.top]; });
  await touch('touchStart', [spot]); await lift(); await sleep(400);
  check('a tap on a node opens its notes', !(await view()).open && await page.evaluate(() => document.getElementById('askSearchInput').value) === 'Menara TM', await view());

  await page.emulateMediaFeatures([{ name: 'prefers-color-scheme', value: 'light' }]);
  await sleep(200); await start(texts); await reset(); await shot('map-light');
  // Many notes: the layout is still spreading when it shows
  const whole = () => page.evaluate(() => { const m = window.__t.map; const { w, h } = m.size(); const leg = document.getElementById('graphLegend').offsetHeight; return m.nodes.filter((n) => { const s = m.spot(n, w, h); return s.x < 0 || s.x > w || s.y < 0 || s.y > h - leg; }).length; });
  const words = 'alpha bravo charlie delta echo foxtrot golf hotel india juliet kilo lima mike november oscar papa quebec romeo sierra tango'.split(' ');
  const lots = Array.from({ length: 260 }, (_, i) => `${words[i % 20]}${i % 37} ${words[(i * 7) % 20]}${i % 29} ${words[(i * 3) % 20]}`);
  await page.evaluate(() => { window.__t.map.close(); window.__t.map.places.clear(); }); await start(lots);
  const early = [(await view()).heat > 0, await whole()];
  await sleep(1500);
  check('many notes: all in view from the start and while it settles', early[0] && early[1] === 0 && await whole() === 0, [early, await whole()]);
  await swipe([[200, 300]], [[200, 500]]); a = await view(); await touch('touchEnd', []);
  check('a touch takes over', !(await page.evaluate(() => window.__t.map.fitted)));
  await page.evaluate(() => window.__t.map.close()); await start(texts);
  check('opened again after moving it: fits again', await whole() === 0 && await page.evaluate(() => window.__t.map.fitted));
  // Into a note and back: the same place and zoom
  await page.evaluate(() => { const m = window.__t.map; m.close(); document.getElementById('graphModal').classList.add('hidden'); }); await start(texts); await sleep(300);
  const tapNode = async () => {
    const p = await page.evaluate(() => { const m = window.__t.map; const { w, h } = m.size(); const q = document.getElementById('brainCanvas').getBoundingClientRect(); const s = m.nodes.map((n) => [m.spot(n, w, h), n.id]).filter(([t]) => t.x > 60 && t.x < w - 80 && t.y > 60 && t.y < h - 260)[0]; return s && [s[0].x + q.left, s[0].y + q.top, s[1]]; });
    await touch('touchStart', [[p[0], p[1]]]); await lift(); await sleep(350);
    return p[2];
  };
  await swipe([[180, 400], [230, 400]], [[130, 420], [280, 420]]); await lift(); await sleep(100);
  for (const [name, close] of [['the search ✕', () => page.tap('#clearSearchBtn')], ['the Memories ✕', () => page.tap('#closeNotesBtn')], ['Back', () => page.evaluate(() => window.__evBack())]]) {
    a = await view();
    const id = await tapNode();
    const gone = !(await view()).open;
    await close(); await sleep(300);
    b = await view();
    check(`${name} after a note goes back to the same spot`, gone && b.open && Math.abs(b.x - a.x) < 1 && Math.abs(b.y - a.y) < 1 && b.z === a.z, [gone, a, b]);
    check('  with that one lit up', await page.evaluate((x) => (window.__t.map.hoveredNode || {}).id === x, id));
  }
  await tapNode();
  await page.tap('#notesTabTimeline'); await sleep(150);
  await page.evaluate(() => window.__evBack()); await sleep(150);
  check('after going to a tab, Back is the usual Back', !(await view()).open);
  await page.evaluate(() => window.__t.map.close()); await start([]); await sleep(200);
  check('no script errors', !errors.length, errors);
  console.log(failed ? `${failed} failed` : 'all map tests passed');
  await browser.close(); server.close();
  process.exit(failed ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
