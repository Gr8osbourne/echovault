// Gemini only (v0.45): no key -> the guided key setup, recording waits for a key, and a pasted key is
// checked and saved. Run: node tests/key-setup.test.cjs index.html (needs jsdom and fake-indexeddb).
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0;
const check = (name, ok, got) => { if (!ok) failed++; console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${ok ? '' : ` -> ${JSON.stringify(got)}`}`); };
const KEY = 'GKey' + 'x'.repeat(35); // any one-word key goes to Google; AIza isn't required
let clip = '';
let geminiCalls = 0;
(async () => {
  const errors = [];
  const vc = new VirtualConsole();
  vc.on('jsdomError', (e) => { if (!/Not implemented/.test(e.message)) errors.push(e.message); });
  const native = new Proxy({ isOnline: () => true, readClipboard: () => clip, openExternal() {}, scheduleReminder() {}, cancelReminder() {}, setWidgetNotes() {}, inboxList: () => '[]' },
    { get: (t, k) => (k in t ? t[k] : () => '') });
  const w = new JSDOM(html, {
    runScripts: 'dangerously', url: 'https://appassets.androidplatform.net/index.html', virtualConsole: vc, pretendToBeVisual: true,
    beforeParse(x) {
      x.matchMedia = () => ({ matches: false, addEventListener() {} }); x.indexedDB = new fidb.IDBFactory(); x.IDBKeyRange = fidb.IDBKeyRange; x.structuredClone = structuredClone; x.EchoVaultNative = native;
      x.fetch = async (url) => { if (/generativelanguage/.test(url)) { geminiCalls++; return { ok: true, status: 200, json: async () => ({}) }; } throw new Error('unexpected ' + url); };
    }
  }).window;
  const d = w.document;
  await sleep(2000);
  const box = () => d.getElementById('keySetup');
  const tap = async (act) => { const b = box() && box().querySelector(`[data-act="${act}"]`); if (b) b.click(); await sleep(150); return !!b; };
  check('no key: the key setup opens by itself', !!box(), null);
  check('Fast and Accurate choice is hidden', d.getElementById('modeChoice').classList.contains('hidden'), null);
  await tap('later');
  check('Later closes it', !box(), null);
  d.getElementById('captureOrbBtn').click();
  await sleep(300);
  check('recording with no key opens the setup again', !!box(), null);
  await tap('yes');
  check('step 2 has the AI Studio button', !!box().querySelector('[data-act="open"]'), null);
  await tap('copied');
  clip = 'https://aistudio.google.com/apikey';
  await tap('paste');
  check('a web link is refused', /link|pautan/.test(box().querySelector('[data-f="status"]').textContent), box().querySelector('[data-f="status"]').textContent);
  clip = '  "' + KEY + '"\n';
  await tap('paste');
  check('a key with quotes and spaces around it is cleaned', box().querySelector('[data-f="key"]').value === KEY, box().querySelector('[data-f="key"]').value);
  await tap('paste');
  await tap('check');
  await sleep(300);
  check('a good key is checked and saved', geminiCalls >= 1 && w.localStorage.getItem('echovault_gemini_key') === KEY && !!box().querySelector('[data-act="done"]'), [geminiCalls, w.localStorage.getItem('echovault_gemini_key')]);
  check('no script errors', !errors.length, errors);
  console.log(failed ? `${failed} failed` : 'all key setup tests passed');
  process.exit(failed ? 1 : 0);
})();
