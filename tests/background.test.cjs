// The Record icon with EchoVault closed: the page with ?bg=1. Run: node tests/background.test.cjs index.html
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>')
  .replace('      function readChange(raw) {', '      window.__t = { get db() { return dbApi; } };\n      function readChange(raw) {');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0;
const check = (name, ok, got) => { if (!ok) failed++; console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${ok ? '' : ` -> ${JSON.stringify(got)}`}`); };
const GEMINI_KEY = /const GEMINI_KEY_KEY = '([^']+)'/.exec(html)[1];
const idb = new fidb.IDBFactory();
const alarms = {};
let inbox = [];
let online = true;
let gemini = null; // the answer, or null to fail
let calls = 0;
let written = [];
async function open(query, key = 'k') {
  const errors = [];
  const native = new Proxy({
    inboxList: () => JSON.stringify(inbox.map((name) => ({ name, size: 5, lastModified: Date.now() }))), inboxDone: (n) => { inbox = inbox.filter((x) => x !== n); },
    isOnline: () => online, appVisible: () => false, noteWritten: (text, outcome) => { written.push([outcome, text]); },
    scheduleReminder: (id, at) => { alarms[id] = at; }, cancelReminder: (id) => { delete alarms[id]; }, setWidgetNotes() {}, netCacheHas: () => false,
    briefSettings: () => '{"on":true,"minute":450,"speak":true,"lang":"ms","volume":70}', reviewSettings: () => '{"on":false,"day":7,"minute":1260}', widgetDone: () => '{}', reviewAnswers: () => '{}', changeAnswers: () => '{}'
  }, { get: (t, k) => (k in t ? t[k] : () => '') });
  const vc = new VirtualConsole();
  vc.on('jsdomError', (e) => { if (!/Not implemented/.test(e.message)) errors.push(e.message); });
  const w = new JSDOM(html, {
    runScripts: 'dangerously', url: `https://appassets.androidplatform.net/index.html${query}`, virtualConsole: vc, pretendToBeVisual: true,
    beforeParse(x) {
      x.matchMedia = () => ({ matches: false, addEventListener() {} }); x.indexedDB = idb; x.IDBKeyRange = fidb.IDBKeyRange; x.structuredClone = structuredClone; x.EchoVaultNative = native;
      // The fake database doesn't keep a Blob's bytes; the real one does.
      x.FileReader = class { readAsDataURL() { this.result = 'data:audio/mp4;base64,YXVkaW8='; setTimeout(() => { if (this.onload) this.onload({ target: this }); if (this.onloadend) this.onloadend({ target: this }); }, 5); } };
      if (key) x.localStorage.setItem(GEMINI_KEY, key);
      x.fetch = async (url) => {
        if (/^inbox\//.test(url)) return { ok: true, blob: async () => new x.Blob(['audio'], { type: 'audio/mp4' }) };
        if (/generativelanguage/.test(url)) {
          calls++;
          if (!gemini) return { ok: false, status: 400, text: async () => '{}', json: async () => ({ error: { message: 'no' } }) };
          const body = { candidates: [{ content: { parts: [{ text: JSON.stringify(gemini) }] }, finishReason: 'STOP' }] };
          return { ok: true, status: 200, json: async () => body, text: async () => JSON.stringify(body) };
        }
        throw new Error(`unexpected ${url}`);
      };
    }
  }).window;
  // As BackgroundWork does: ask until it has said the same three times.
  let last = '';
  let calm = 0;
  for (let i = 0; i < 60 && calm < 3; i++) {
    await sleep(400);
    const s = w.__evWork ? w.__evWork() : '';
    calm = s && s !== 'busy' && s === last ? calm + 1 : s && s !== 'busy' ? 1 : 0;
    last = s;
  }
  const notes = await w.__t.db.getAll();
  w.close();
  return { last, notes, errors };
}
const iso = (ms) => new Date(ms - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 16);
(async () => {
  const at = Math.ceil((Date.now() + 2 * 3600000) / 60000) * 60000;
  inbox = ['EchoVault_2026-12-17_22-00-00.m4a'];
  gemini = { transcript: 'Call Ali nanti.', language: 'ms', places: [], event: { title: 'Call Ali', start: iso(at), time_said: true, place: '' } };
  let r = await open('?bg=1');
  check('a recording is written out and its reminder set', r.last === 'done' && r.notes.length === 1 && r.notes[0].transcript === 'Call Ali nanti.' && alarms[r.notes[0].id] > Date.now(), [r, alarms]);
  check('the recording is taken in once', inbox.length === 0);
  check('its notification says so', written.length === 1 && /^Reminder set: /.test(written[0][0]) && written[0][1] === 'Call Ali nanti.', written);
  check('no script errors', !r.errors.length, r.errors);

  online = false; calls = 0;
  inbox = ['EchoVault_2026-12-17_22-10-00.m4a'];
  r = await open('?bg=1');
  check('offline: it waits, and Gemini is not asked', r.last === 'left' && calls === 0 && r.notes.filter((m) => m.transcriptionTier === 'queued').length === 1, r);
  online = true; gemini = null;
  r = await open('?bg=1');
  check('Gemini fails: still waiting, no phone model', r.last === 'left' && calls > 0 && r.notes.filter((m) => m.transcriptionTier === 'queued').length === 1, r);
  r = await open('?bg=1', '');
  check('no key: only the app can', r.last === 'app', r.last);
  gemini = { transcript: 'Beli susu.', language: 'ms', places: [], event: { title: '', start: '', time_said: false, place: '' } };
  r = await open('?bg=1');
  check('the next try writes it out', r.last === 'done' && r.notes.length === 2 && r.notes.some((m) => m.transcript === 'Beli susu.'), r);
  check('and says it has no time', written.length === 2 && /no time/.test(written[1][0]), written);
  console.log(failed ? `${failed} failed` : 'all background tests passed');
  process.exit(failed ? 1 : 0);
})();
