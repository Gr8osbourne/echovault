// The phone's own speech recognition writing out recordings with no Gemini key (v0.39).
// Run: node tests/phone-speech.test.cjs index.html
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
let speech = { ok: true, text: 'Esok pukul 3 meeting dengan Ali.', mixed: true, lang: 'ms-MY' }; // the phone's answer
let speechCalls = [];
let win = null;
let writer = '';
async function open(query, key = 'k') {
  const errors = [];
  const native = new Proxy({
    inboxList: () => JSON.stringify(inbox.map((name) => ({ name, size: 5, lastModified: Date.now() }))), inboxDone: (n) => { inbox = inbox.filter((x) => x !== n); },
    isOnline: () => online, appVisible: () => false, noteWritten: (text, outcome) => { written.push([outcome, text]); },
    scheduleReminder: (id, at) => { alarms[id] = at; }, cancelReminder: (id) => { delete alarms[id]; }, setWidgetNotes() {}, netCacheHas: () => false,
    phoneSpeechInfo: () => '{"available":true,"sdk":36,"mix":true}',
    phoneSpeechFile: (id, b64, lang, mix) => { speechCalls.push([b64, lang, mix]); setTimeout(() => win.__evPhoneSpeechReply(id, JSON.stringify(speech)), 20); },
    phoneSpeechCheck: (id) => { setTimeout(() => win.__evPhoneSpeechReply(id, '{"available":true,"installed":["ms-MY"]}'), 5); },
    briefSettings: () => '{"on":true,"minute":450,"speak":true,"lang":"ms","volume":70}', reviewSettings: () => '{"on":false,"day":7,"minute":1260}', widgetDone: () => '{}', reviewAnswers: () => '{}', changeAnswers: () => '{}'
  }, { get: (t, k) => (k in t ? t[k] : () => '') });
  const vc = new VirtualConsole();
  vc.on('jsdomError', (e) => { if (!/Not implemented/.test(e.message)) errors.push(e.message); });
  const w = new JSDOM(html, {
    runScripts: 'dangerously', url: `https://appassets.androidplatform.net/index.html${query}`, virtualConsole: vc, pretendToBeVisual: true,
    beforeParse(x) {
      x.matchMedia = () => ({ matches: false, addEventListener() {} }); x.indexedDB = idb; x.IDBKeyRange = fidb.IDBKeyRange; x.structuredClone = structuredClone; x.EchoVaultNative = native; win = x;
      // The fake database doesn't keep a Blob's bytes; the real one does.
      x.FileReader = class { readAsDataURL() { this.result = 'data:audio/mp4;base64,YXVkaW8='; setTimeout(() => { if (this.onload) this.onload({ target: this }); if (this.onloadend) this.onloadend({ target: this }); }, 5); } };
      if (key) x.localStorage.setItem(GEMINI_KEY, key);
      if (writer) x.localStorage.setItem('echovault_writer', writer);
      x.localStorage.setItem('echovault.speechLang', 'ms-MY');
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
(async () => {
  inbox = ['EchoVault_2026-12-24_10-00-00.m4a'];
  let r = await open('?bg=1', '');
  const n = r.notes[0] || {};
  check('no key: the phone writes it out with the app closed', r.last === 'done' && r.notes.length === 1 && n.transcript === speech.text && /^phone speech ms\+en/.test(n.transcribedBy || ''), r);
  check('the recording went to the phone as Malay with English', speechCalls.length === 1 && speechCalls[0][0] === 'YXVkaW8=' && speechCalls[0][1] === 'ms-MY' && speechCalls[0][2] === true, speechCalls);
  check('Gemini is not asked', calls === 0, calls);
  check('no script errors', !r.errors.length, r.errors);

  writer = 'phone-speech'; calls = 0; speechCalls = [];
  gemini = { transcript: 'Gemini text.', language: 'ms', places: [], event: { title: '', start: '', time_said: false, place: '' } };
  inbox = ['EchoVault_2026-12-24_10-05-00.m4a'];
  r = await open('?bg=1', 'k');
  check('picked in Settings: the phone writes it out even with a key', r.last === 'done' && calls === 0 && speechCalls.length === 1 && r.notes.length === 2, [r.last, calls, speechCalls.length]);

  writer = ''; speech = { ok: false, error: 'language-not-supported' }; speechCalls = [];
  inbox = ['EchoVault_2026-12-24_10-10-00.m4a'];
  r = await open('?bg=1', 'k');
  check('with a key, Gemini comes first', calls === 1 && speechCalls.length === 0 && r.notes.some((m) => m.transcript === 'Gemini text.' && /^gemini /.test(m.transcribedBy)), [calls, speechCalls.length]);

  inbox = ['EchoVault_2026-12-24_10-15-00.m4a'];
  r = await open('?bg=1', '');
  check('the phone has no Malay: the note waits for another try', r.last === 'left' && r.notes.filter((m) => m.transcriptionTier === 'queued').length === 1 && speechCalls.length >= 1, [r.last, speechCalls.length]);
  console.log(failed ? `${failed} failed` : 'all phone speech tests passed');
  process.exit(failed ? 1 : 0);
})();
