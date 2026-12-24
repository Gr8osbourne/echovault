// A note the phone's model wrote out offline is written out again by Gemini once online,
// with EchoVault closed too, and keeps one reminder (v0.43). Run: node tests/offline-draft.test.cjs index.html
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
let seed = null;
async function open(query, key = 'k') {
  const errors = [];
  const native = new Proxy({
    inboxList: () => JSON.stringify(inbox.map((name) => ({ name, size: 5, lastModified: Date.now() }))), inboxDone: (n) => { inbox = inbox.filter((x) => x !== n); },
    isOnline: () => online, appVisible: () => false, noteWritten: (text, outcome) => { written.push([outcome, text]); },
    scheduleReminder: (id, at) => { alarms[id] = at; }, cancelReminder: (id) => { delete alarms[id]; }, setWidgetNotes() {}, netCacheHas: () => false,
    phoneSpeechInfo: () => '{"available":false}',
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
  if (seed) { for (const m of seed) await w.__t.db.put(m); }
  const notes = await w.__t.db.getAll();
  w.close();
  return { last, notes, errors };
}
(async () => {
  const at = Math.ceil((Date.now() + 3 * 3600000) / 60000) * 60000;
  const iso = (ms) => new Date(ms - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 16);
  online = false;
  seed = [{ id: 'n1', createdAt: Date.now() - 60000, transcript: 'meeting malam ni', transcriptionTier: 'upgraded', transcribedBy: 'whisper-base', offlineDraft: true,
    audioBlob: new Blob(['audio'], { type: 'audio/mp4' }), audioMimeType: 'audio/mp4', entities: { places: [], times: [], contacts: [], keywords: ['meeting'] }, links: [], warmth: 1 }];
  let r = await open('?bg=1');
  seed = null;
  check('offline: the phone\'s text stays and Gemini is not asked', calls === 0 && r.notes[0].transcript === 'meeting malam ni', [calls, r.notes[0] && r.notes[0].transcript]);
  online = true;
  gemini = { transcript: 'Meeting malam ni dengan Aina.', language: 'ms', places: [], event: { title: 'Meeting', start: iso(at), time_said: true, place: '' } };
  r = await open('?bg=1');
  const n = r.notes[0];
  check('online: Gemini writes it out again with EchoVault closed', calls === 1 && n.transcript === 'Meeting malam ni dengan Aina.' && /^gemini /.test(n.transcribedBy) && !n.offlineDraft, [calls, n.transcript, n.transcribedBy, n.offlineDraft]);
  check('one reminder, at its time', Object.keys(alarms).length === 1 && alarms.n1 > Date.now(), alarms);
  calls = 0;
  r = await open('?bg=1');
  check('not written out a third time', calls === 0 && r.last === 'done', [calls, r.last]);
  console.log(failed ? `${failed} failed` : 'all offline draft tests passed');
  process.exit(failed ? 1 : 0);
})();
