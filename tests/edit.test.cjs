// Fixing what the app picked out of a note (v0.48): a chip's name and type, removing and adding chips,
// the note's text, remembered fixes used on later notes (also in Gemini's instructions), Gemini's
// people and topics over cut words, and the Map. Malay and English notes.
// Run: node tests/edit.test.cjs index.html (needs jsdom and fake-indexeddb).
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>')
  .replace('      function readChange(raw) {', '      window.__t = { get db() { return dbApi; }, chip: (...a) => openChipEditor(...a), text: (id) => openTextEditor(id), map: () => { graphEngine.buildFromMemories(state.memories); return graphEngine.nodes; }, fixes: () => loadCorrections() };\n      function readChange(raw) {');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0;
const check = (name, ok, got) => { if (!ok) failed++; console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${ok ? '' : ` -> ${JSON.stringify(got)}`}`); };
const KEY = 'AIza' + 'z'.repeat(35);
let inbox = [];
let gemini = null;
const prompts = [];
(async () => {
  const errors = [];
  const vc = new VirtualConsole();
  vc.on('jsdomError', (e) => { if (!/Not implemented/.test(e.message)) errors.push(e.message); });
  const native = new Proxy({
    isOnline: () => true, openExternal() {}, appVisible: () => true, scheduleReminder() {}, cancelReminder() {}, setWidgetNotes() {}, netCacheHas: () => false, noteWritten() {},
    inboxList: () => JSON.stringify(inbox.map((name) => ({ name, size: 5, lastModified: Date.now() }))), inboxDone: (n) => { inbox = inbox.filter((x) => x !== n); },
    briefSettings: () => '{"on":false,"minute":450,"speak":true,"lang":"ms","volume":70}', reviewSettings: () => '{"on":false,"day":7,"minute":1260}', widgetDone: () => '{}', reviewAnswers: () => '{}', changeAnswers: () => '{}'
  }, { get: (t, k) => (k in t ? t[k] : () => '') });
  const w = new JSDOM(html, {
    runScripts: 'dangerously', url: 'https://appassets.androidplatform.net/index.html', virtualConsole: vc, pretendToBeVisual: true,
    beforeParse(x) {
      x.matchMedia = () => ({ matches: false, addEventListener() {} }); x.indexedDB = new fidb.IDBFactory(); x.IDBKeyRange = fidb.IDBKeyRange; x.structuredClone = structuredClone; x.EchoVaultNative = native;
      x.FileReader = class { readAsDataURL() { this.result = 'data:audio/mp4;base64,YXVkaW8='; setTimeout(() => { if (this.onload) this.onload({ target: this }); if (this.onloadend) this.onloadend({ target: this }); }, 5); } };
      x.localStorage.setItem('echovault_gemini_key', KEY);
      x.localStorage.setItem('echovault.speechLang', 'ms-MY');
      x.fetch = async (url, opts) => {
        if (/^inbox\//.test(url)) return { ok: true, blob: async () => new x.Blob(['audio'], { type: 'audio/mp4' }) };
        if (/generateContent/.test(url)) {
          try { prompts.push(JSON.parse(opts.body).contents[0].parts[0].text); } catch (_) {}
          const body = { candidates: [{ content: { parts: [{ text: JSON.stringify(gemini) }] }, finishReason: 'STOP' }] };
          return { ok: true, status: 200, json: async () => body, text: async () => JSON.stringify(body) };
        }
        throw new Error(`unexpected ${url}`);
      };
    }
  }).window;
  const d = w.document;
  await sleep(2000);
  const note = async (file, g) => {
    gemini = g;
    inbox = [file];
    await w.__evPullInbox();
    await sleep(2000);
    return (await w.__t.db.getAll()).find((m) => m.importedFrom === file);
  };
  const ev = { title: 'Tukar baju', start: '2026-12-26', time_said: false, place: '' };
  const text = 'Esok pagi kita kena pergi Indah Persona Kelang untuk tukar balik baju-baju sekolah Adira yang kita beli semalam.';
  // 1. Like his note: Gemini gives the place, no people, and its own topics.
  let n = await note('EchoVault_2026-12-25_00-05-00.m4a', { transcript: text, language: 'ms', places: ['Indah Persona Kelang'], people: [], topics: ['baju sekolah', 'tukar baju'], event: ev });
  let e = n.entities;
  check('MS: no cut words or place pieces as tags', !e.keywords.some((k) => ['seko', 'indah', 'persona', 'kelang'].includes(k)) && e.keywords.includes('baju sekolah'), e.keywords);
  check('MS: the place is there', e.places.includes('Indah Persona Kelang'), e.places);
  const wrong = e.places.find((p) => /Adira/i.test(p));
  // 2. Fix the wrong place chip: it is a person, spelled Adeera.
  await w.__t.chip(n.id, 'place', wrong || 'sekolah Adira');
  const box = () => d.getElementById('chipEditor');
  check('MS: tapping a chip opens the fix sheet', !!box(), null);
  box().querySelector('[data-f="name"]').value = 'Adeera';
  box().querySelector('[data-kind="person"]').click();
  box().querySelector('[data-act="save"]').click();
  await sleep(800);
  n = await w.__t.db.get(n.id); e = n.entities;
  check('MS: it is now a person called Adeera, not a place', e.contacts.includes('Adeera') && !e.places.some((p) => /Adira|Adeera/i.test(p)), e);
  check('MS: the text says Adeera and keeps "sekolah"', /sekolah Adeera/.test(n.transcript) && !/Adira/.test(n.transcript), n.transcript);
  check('MS: the fix is remembered as Adira -> Adeera, a person', w.__t.fixes().some((c) => c.from === 'Adira' && c.to === 'Adeera' && c.kind === 'person'), w.__t.fixes());
  // 3. Tag -> place, remove a tag, add a chip by hand.
  await w.__t.chip(n.id, 'tag', 'tukar baju');
  box().querySelector('[data-f="name"]').value = 'Kedai Baju Ali';
  box().querySelector('[data-kind="place"]').click();
  box().querySelector('[data-f="remember"]').checked = false;
  box().querySelector('[data-act="save"]').click();
  await sleep(800);
  n = await w.__t.db.get(n.id); e = n.entities;
  check('MS: a tag changed to a place', e.places.includes('Kedai Baju Ali') && !e.keywords.includes('tukar baju'), e);
  const hubs = w.__t.map().filter((x) => x.kind === 'hub');
  check('MS: the Map shows the new place and the person', hubs.some((h) => h.hubType === 'place' && /Kedai Baju Ali/i.test(h.label)) && hubs.some((h) => h.hubType === 'contact' && /Adeera/i.test(h.label)), hubs.map((h) => `${h.hubType}:${h.label}`));
  await w.__t.chip(n.id, 'tag', 'baju sekolah');
  box().querySelector('[data-act="delete"]').click();
  await sleep(800);
  n = await w.__t.db.get(n.id);
  check('MS: a tag is removed', !n.entities.keywords.includes('baju sekolah'), n.entities.keywords);
  await w.__t.chip(n.id, null, '');
  box().querySelector('[data-f="name"]').value = 'uniform';
  box().querySelector('[data-kind="tag"]').click();
  box().querySelector('[data-act="save"]').click();
  await sleep(800);
  n = await w.__t.db.get(n.id);
  check('MS: a tag is added by hand', n.entities.keywords.includes('uniform'), n.entities.keywords);
  // 4. Edit the text: a spelling fix also fixes the chips and is remembered.
  await w.__t.text(n.id);
  const ta = d.querySelector('#textEditor [data-f="text"]');
  ta.value = n.transcript.replace('Indah Persona Kelang', 'Indah Persona Klang');
  d.querySelector('#textEditor [data-act="save"]').click();
  await sleep(800);
  n = await w.__t.db.get(n.id);
  check('MS: the text is saved and the place chip follows', /Persona Klang/.test(n.transcript) && n.entities.places.includes('Indah Persona Klang'), [n.transcript, n.entities.places]);
  check('MS: the spelling fix is remembered', w.__t.fixes().some((c) => c.from === 'Kelang' && c.to === 'Klang'), w.__t.fixes());
  // 5. A new note uses what was fixed: in Gemini's instructions, the text and the chips.
  prompts.length = 0;
  let n2 = await note('EchoVault_2026-12-25_09-00-00.m4a', { transcript: 'Hantar Adira ke sekolah esok.', language: 'ms', places: [], people: [], topics: ['sekolah'], event: ev });
  check('MS: Gemini is told Adeera is a person who may sound like Adira', prompts.some((t) => /"Adeera" \(a person\), which may sound like "Adira"/.test(t)), prompts.map((t) => t.slice(-300)));
  check('MS: a new note says Adeera, as a person', /Hantar Adeera/.test(n2.transcript) && n2.entities.contacts.includes('Adeera'), [n2.transcript, n2.entities]);
  // English
  n2 = await note('EchoVault_2026-12-25_10-00-00.m4a', { transcript: "Pick up Adira's uniform at Mid Valley tomorrow.", language: 'en', places: ['Mid Valley'], people: ['Adira'], topics: ['uniform', 'mid'], event: ev });
  check('EN: the fix is used on an English note too', /Pick up Adeera's uniform/.test(n2.transcript) && n2.entities.contacts.includes('Adeera') && !n2.entities.contacts.includes('Adira'), [n2.transcript, n2.entities]);
  check('EN: a tag that is part of a place goes', !n2.entities.keywords.includes('mid') && n2.entities.keywords.includes('uniform'), n2.entities.keywords);
  // Settings list
  d.getElementById('openSettingsBtn').click();
  await sleep(200);
  check('Settings lists what was fixed', /Adira → Adeera/.test(d.getElementById('correctionsList').textContent), d.getElementById('correctionsList').textContent);
  d.querySelector('#correctionsList [data-del]').click();
  await sleep(100);
  check('Settings can forget a fix', !w.__t.fixes().some((c) => c.to === 'Adeera'), w.__t.fixes());
  check('no script errors', !errors.length, errors);
  console.log(failed ? `${failed} failed` : 'all edit tests passed');
  process.exit(failed ? 1 : 0);
})();
