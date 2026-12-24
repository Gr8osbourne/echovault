// A new tester from start to reminder, Gemini only (v0.47): key setup in Malay and English, a
// Record icon note written out by Gemini through the model chain (3.5 used up -> 3.1), its reminder;
// then a note saved offline: the reminder picker, the job for later, and Gemini writing it out with
// EchoVault closed while the picked reminder stays the only one.
// Run: node tests/new-user.test.cjs index.html (needs jsdom and fake-indexeddb).
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>')
  .replace('      function readChange(raw) {', '      window.__t = { get db() { return dbApi; }, commit: (o) => commitCapturedMemory(o) };\n      function readChange(raw) {');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0;
const check = (name, ok, got) => { if (!ok) failed++; console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${ok ? '' : ` -> ${JSON.stringify(got)}`}`); };
const KEY = 'GKey' + 'y'.repeat(35);
const iso = (ms) => new Date(ms - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 16);
let online = true;
let inbox = [];
let alarms = {};
let writeOutJobs = 0;
let clip = '';
let gemini = null;
const modelsAsked = [];
function makeWindow(query, idb, lang, keep = {}) {
  const errors = [];
  const native = new Proxy({
    isOnline: () => online, readClipboard: () => clip, openExternal() {}, appVisible: () => !/bg=1/.test(query),
    inboxList: () => JSON.stringify(inbox.map((name) => ({ name, size: 5, lastModified: Date.now() }))), inboxDone: (n) => { inbox = inbox.filter((x) => x !== n); },
    scheduleReminder: (id, at) => { alarms[id] = at; }, cancelReminder: (id) => { delete alarms[id]; }, setWidgetNotes() {}, netCacheHas: () => false,
    scheduleWriteOut: () => { writeOutJobs++; return true; }, noteWritten() {},
    briefSettings: () => '{"on":false,"minute":450,"speak":true,"lang":"ms","volume":70}', reviewSettings: () => '{"on":false,"day":7,"minute":1260}', widgetDone: () => '{}', reviewAnswers: () => '{}', changeAnswers: () => '{}'
  }, { get: (t, k) => (k in t ? t[k] : () => '') });
  const vc = new VirtualConsole();
  vc.on('jsdomError', (e) => { if (!/Not implemented/.test(e.message)) errors.push(e.message); });
  const w = new JSDOM(html, {
    runScripts: 'dangerously', url: `https://appassets.androidplatform.net/index.html${query}`, virtualConsole: vc, pretendToBeVisual: true,
    beforeParse(x) {
      x.matchMedia = () => ({ matches: false, addEventListener() {} }); x.indexedDB = idb; x.IDBKeyRange = fidb.IDBKeyRange; x.structuredClone = structuredClone; x.EchoVaultNative = native;
      x.FileReader = class { readAsDataURL() { this.result = 'data:audio/mp4;base64,YXVkaW8='; setTimeout(() => { if (this.onload) this.onload({ target: this }); if (this.onloadend) this.onloadend({ target: this }); }, 5); } };
      x.localStorage.setItem('echovault.speechLang', lang);
      for (const [k, v] of Object.entries(keep)) x.localStorage.setItem(k, v);
      x.fetch = async (url) => {
        if (/^inbox\//.test(url)) return { ok: true, blob: async () => new x.Blob(['audio'], { type: 'audio/mp4' }) };
        const m = /models\/([^:/?]+):generateContent/.exec(url);
        if (m) {
          modelsAsked.push(m[1]);
          if (m[1] === 'gemini-3.5-flash-lite') return { ok: false, status: 429, json: async () => ({ error: { message: 'Quota exceeded' } }), text: async () => '{}' };
          const text = gemini ? JSON.stringify(gemini) : 'OK';
          const body = { candidates: [{ content: { parts: [{ text }] }, finishReason: 'STOP' }] };
          return { ok: true, status: 200, json: async () => body, text: async () => JSON.stringify(body) };
        }
        throw new Error(`unexpected ${url}`);
      };
    }
  }).window;
  return { w, errors };
}
async function run(lang) {
  const idb = new fidb.IDBFactory();
  alarms = {}; writeOutJobs = 0; online = true; gemini = null; modelsAsked.length = 0;
  const L = lang === 'ms-MY' ? 'Malay' : 'English';
  let { w, errors } = makeWindow('', idb, lang);
  const d = w.document;
  await sleep(2000);
  const box = () => d.getElementById('keySetup');
  const tap = async (act) => { const b = box() && box().querySelector(`[data-act="${act}"]`); if (b) b.click(); await sleep(150); return !!b; };
  check(`${L}: the setup opens in ${L}`, !!box() && (lang === 'ms-MY' ? /Sediakan/ : /Set up/).test(box().textContent), box() && box().textContent.slice(0, 40));
  check(`${L}: no Fast, phone speech or phone model in Settings`, d.getElementById('modeChoice').classList.contains('hidden') && d.getElementById('phoneSpeechBox').classList.contains('hidden') && d.getElementById('whisperModelSelect').hidden && d.getElementById('offlineModelBox').classList.contains('hidden'), null);
  check(`${L}: no "live text" left in Settings`, !/live text/i.test(d.getElementById('settingsSheet').textContent.replace(/\s+/g, ' ')), null);
  await tap('no');
  check(`${L}: no Google account -> a way to make one`, !!box().querySelector('[data-act="makeacc"]'), null);
  await tap('made');
  await tap('copied');
  clip = ` '${KEY}' `;
  await tap('paste');
  await tap('check');
  await sleep(400);
  check(`${L}: the key is cleaned, checked through the model chain and saved`, w.localStorage.getItem('echovault_gemini_key') === KEY && modelsAsked.includes('gemini-3.1-flash-lite') && !!box().querySelector('[data-act="done"]'), [w.localStorage.getItem('echovault_gemini_key'), modelsAsked]);
  await tap('done');
  check(`${L}: the record button says Gemini writes it out`, /Gemini/.test(d.getElementById('captureStatusText').textContent), d.getElementById('captureStatusText').textContent);
  // A Record icon note with a time in it.
  const at = Math.ceil((Date.now() + 3 * 3600000) / 60000) * 60000;
  gemini = { transcript: 'Meeting dengan Aina pukul 8.', language: 'ms', places: [], event: { title: 'Meeting', start: iso(at), time_said: true, place: '' } };
  modelsAsked.length = 0;
  inbox = ['EchoVault_2026-12-24_20-00-00.m4a'];
  await w.__evPullInbox();
  await sleep(2500);
  let notes = await w.__t.db.getAll();
  const n1 = notes.find((m) => m.importedFrom);
  check(`${L}: the note is written out by Gemini 3.1 after 3.5 is used up`, n1 && n1.transcript === gemini.transcript && /3\.1/.test(n1.transcribedBy) && modelsAsked[0] === 'gemini-3.5-flash-lite', [n1 && n1.transcript, n1 && n1.transcribedBy, modelsAsked]);
  check(`${L}: its reminder is set`, n1 && alarms[n1.id] > Date.now() && alarms[n1.id] <= at, alarms);
  // Offline: a recorded note waits, asks for a reminder and asks Android to write it out later.
  online = false;
  await w.__t.commit({ audioBlob: new w.Blob(['audio'], { type: 'audio/mp4' }), audioMimeType: 'audio/mp4', transcript: '', isAudioCapture: true });
  await sleep(1200);
  const picker = d.getElementById('timeEditor');
  check(`${L}: offline, "When should I remind you?" opens`, !!picker && /remind you/.test(picker.textContent), picker && picker.textContent.slice(0, 60));
  check(`${L}: offline, Android is asked to write it out later`, writeOutJobs === 1, writeOutJobs);
  const tomorrow = picker && picker.querySelector('[data-at]:last-of-type');
  const pickedAt = tomorrow ? Number(tomorrow.dataset.at) : 0;
  if (tomorrow) tomorrow.click();
  await sleep(800);
  notes = await w.__t.db.getAll();
  const n2 = notes.find((m) => m.transcriptionTier === 'queued');
  check(`${L}: the picked reminder rings at the picked time`, n2 && alarms[n2.id] === pickedAt, [n2 && alarms[n2.id], pickedAt]);
  check(`${L}: no script errors in the app`, !errors.length, errors);
  w.close();
  // Back online with EchoVault closed: Gemini writes it out, the picked reminder stays the only one.
  online = true;
  gemini = { transcript: 'Hantar laporan malam ni.', language: 'ms', places: [], event: { title: 'Laporan', start: iso(Date.now() + 5 * 3600000), time_said: true, place: '' } };
  ({ w, errors } = makeWindow('?bg=1', idb, lang, { echovault_gemini_key: KEY }));
  let last = ''; let calm = 0;
  for (let i = 0; i < 40 && calm < 3; i++) { await sleep(400); const s = w.__evWork ? w.__evWork() : ''; calm = s && s !== 'busy' && s === last ? calm + 1 : s && s !== 'busy' ? 1 : 0; last = s; }
  notes = await w.__t.db.getAll();
  const n2b = notes.find((m) => n2 && m.id === n2.id);
  check(`${L}: back online, closed app: Gemini writes it out`, last === 'done' && n2b && n2b.transcript === gemini.transcript, [last, n2b && n2b.transcript]);
  check(`${L}: one reminder per note, the picked one kept`, n2b && alarms[n2b.id] === pickedAt && Object.keys(alarms).length === 2, alarms);
  check(`${L}: no script errors with the app closed`, !errors.length, errors);
  w.close();
}
(async () => {
  await run('ms-MY');
  await run('en-US');
  console.log(failed ? `${failed} failed` : 'all new user tests passed');
  process.exit(failed ? 1 : 0);
})();
