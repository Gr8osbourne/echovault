// #topic tags and people on notes written by the phone's speech (lowercase, with filler).
// Run: node tests/tags.test.cjs index.html (needs jsdom and fake-indexeddb).
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>')
  .replace('      function extractEntities(text) {', '      window.__ee = (t) => extractEntities(t); window.__rp = (m) => rememberPeople(m);\n      function extractEntities(text) {');
let failed = 0;
const check = (name, ok, got) => { if (!ok) failed++; console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${ok ? '' : ` -> ${JSON.stringify(got)}`}`); };
(async () => {
  const w = new JSDOM(html, {
    runScripts: 'dangerously', url: 'https://appassets.androidplatform.net/index.html',
    virtualConsole: new VirtualConsole(), pretendToBeVisual: true,
    beforeParse(x) { x.matchMedia = () => ({ matches: false, addEventListener() {} }); x.indexedDB = new fidb.IDBFactory(); x.IDBKeyRange = fidb.IDBKeyRange; x.structuredClone = structuredClone; }
  }).window;
  await new Promise((r) => setTimeout(r, 1200));
  const phone = 'alright so malam ni kita boleh hal per meetinglah dengan the whole team i mean aina ina nina nani untuk discus about the family day';
  let e = w.__ee(phone);
  const junk = ['alright', 'hal', 'per', 'meetinglah', 'whole', 'mean'];
  check('no filler words as tags', !e.keywords.some((k) => junk.includes(k)), e.keywords);
  check('"meetinglah" is #meeting', e.keywords[0] === 'meeting', e.keywords);
  check('team and family day are kept', ['team', 'family', 'day'].every((k) => e.keywords.includes(k)), e.keywords);
  w.__rp([{ entities: { contacts: ['Aina'] } }]);
  e = w.__ee(phone);
  check('Aina from another note is found in lowercase text', e.contacts.includes('Aina'), e.contacts);
  check('and her name said over again is no tag', !e.keywords.some((k) => ['aina', 'ina', 'nina'].includes(k)), e.keywords);
  e = w.__ee('Okay, malam ni jom kita have a meeting dengan Aina to discuss about the family day.');
  check('a clean note keeps its tags and Aina once', e.contacts.filter((c) => c.toLowerCase() === 'aina').length === 1 && ['meeting', 'discuss', 'family', 'day'].every((k) => e.keywords.includes(k)), [e.contacts, e.keywords]);
  e = w.__ee('beli susu dan roti kat Tesco esok');
  check('Malay shopping note keeps its nouns', ['beli', 'susu', 'roti'].every((k) => e.keywords.includes(k)), e.keywords);
  console.log(failed ? `${failed} failed` : 'all tag tests passed');
  process.exit(failed ? 1 : 0);
})();
