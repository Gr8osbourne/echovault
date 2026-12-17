// Two notes straight after each other must both be saved whole. Run: node tests/back-to-back.test.cjs index.html (needs jsdom and fake-indexeddb).
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0;
const check = (name, ok, got) => { if (!ok) failed++; console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${ok ? '' : ` -> ${JSON.stringify(got)}`}`); };

(async () => {
  let w;
  const ev = (id, type, payload) => { if (w.__evSpeechEvent) w.__evSpeechEvent(id, type, payload || {}); };
  // Like NativeBridge: one recogniser; its last words come a little after stop; a new start cancels the old one.
  const mic = { id: -1, ended: true, text: '', say(t) { this.text = t; ev(this.id, 'result', { results: [{ t, f: false, c: 0 }] }); } };
  const end = (id) => { if (mic.id === id) mic.ended = true; setTimeout(() => ev(id, 'end'), 0); };
  let inbox = [];
  const calls = [];
  const done = [];
  const native = new Proxy({
    isOnline: () => true, appVersion: () => 'test', scheduleReminder() {}, cancelReminder() {}, setWidgetNotes() {},
    speechStart: (id) => { if (!mic.ended) end(mic.id); mic.id = id; mic.ended = false; mic.text = ''; setTimeout(() => ev(id, 'start'), 5); },
    speechStop: (id) => { const t = mic.text; setTimeout(() => { if (mic.id !== id || mic.ended) return; if (t) ev(id, 'result', { results: [{ t, f: true, c: 1 }] }); end(id); }, 700); },
    speechAbort: (id) => { if (mic.id === id && !mic.ended) end(id); },
    inboxList: () => JSON.stringify(inbox),
    inboxDone: (name) => { inbox = inbox.filter((x) => x.name !== name); }
  }, { get: (t, k) => (k in t ? t[k] : () => '') });
  const dom = new JSDOM(html, {
    runScripts: 'dangerously', url: 'https://appassets.androidplatform.net/index.html', virtualConsole: new VirtualConsole(), pretendToBeVisual: true,
    beforeParse(win) {
      win.matchMedia = () => ({ matches: false, addEventListener() {} });
      win.indexedDB = new fidb.IDBFactory(); win.IDBKeyRange = fidb.IDBKeyRange; win.structuredClone = structuredClone;
      Object.defineProperty(win.navigator, 'userAgent', { value: 'Mozilla/5.0 (Linux; Android 16; Pixel 10 Pro) Chrome/140 Mobile' });
      win.EchoVaultNative = native;
      // Node's own Blob can be stored by fake-indexeddb; jsdom's can't.
      win.Blob = Blob; win.File = File;
      win.FileReader = class { async readAsDataURL(b) { this.result = `data:;base64,${Buffer.from(await b.arrayBuffer()).toString('base64')}`; this.onload(); } };
      win.fetch = async (url) => {
        if (String(url).startsWith('inbox/')) return { ok: true, blob: async () => new Blob([`audio ${url}`]) };
        calls.push(Date.now());
        await sleep(1500); // Gemini writing one note out
        done.push(Date.now());
        return { ok: true, status: 200, json: async () => ({ candidates: [{ content: { parts: [{ text: JSON.stringify({ transcript: `widget note ${done.length}`, language: 'en', places: [], event: { title: '', start: '' } }) }] } }] }) };
      };
    }
  });
  w = dom.window;
  const d = w.document;
  await sleep(1500);
  const orb = d.getElementById('orbBtn') || d.querySelector('.orb-idle');
  const notes = async () => new Promise((res) => {
    const r = w.indexedDB.open('EchoVaultDB_v21');
    r.onsuccess = () => { const q = r.result.transaction('memories').objectStore('memories').getAll(); q.onsuccess = () => res(q.result.sort((a, b) => a.createdAt - b.createdAt).map((m) => m.transcript)); };
  });

  for (const gap of [0, 150, 600, 1800]) {
    const before = (await notes()).length;
    const [a, b] = [`first note ${gap}`, `second note ${gap}`];
    orb.click(); await sleep(60); mic.say(a); await sleep(60);
    orb.click(); await sleep(gap);                                   // stop the first
    orb.click(); await sleep(80); mic.say(b); await sleep(1700);     // straight on to the second
    orb.click(); await sleep(2200);
    const got = (await notes()).slice(before);
    check(`second note started ${gap} ms after the first stopped`, JSON.stringify(got) === JSON.stringify([a, b]), got);
  }
  // Record icon, app open: the second recording arrives while the first is being written out.
  w.localStorage.setItem('echovault_gemini_key', 'test');
  const before = (await notes()).length;
  inbox.push({ name: 'EchoVault_2030-01-01_10-00-00.m4a', lastModified: 1 });
  w.__evPullInbox(); await sleep(400);
  inbox.push({ name: 'EchoVault_2030-01-01_10-00-05.m4a', lastModified: 2 });
  w.__evPullInbox(); await sleep(300);
  check('a second Record-icon note shows up while the first is written out', (await notes()).length === before + 2, await notes());
  await sleep(4200);
  const got = (await notes()).slice(before);
  check('both are written out', JSON.stringify(got) === '["widget note 1","widget note 2"]', got);
  check('the second starts as soon as the first is done', calls[1] - done[0] < 1200, calls[1] - done[0]);
  console.log(failed ? `${failed} failed` : 'all back-to-back tests passed');
  process.exit(failed ? 1 : 0);
})();
