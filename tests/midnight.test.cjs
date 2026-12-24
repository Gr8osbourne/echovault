// "Esok" / "tomorrow" said between midnight and 4 AM is the day that has just started, also when
// Gemini puts it a day later. Run: node tests/midnight.test.cjs index.html
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>')
  .replace('      function briefIsOn() {', '      window.__t = { ev: (m) => noteEvent(m), x: (t) => extractEntities(t) };\n      function briefIsOn() {');
const w = new JSDOM(html, {
  runScripts: 'dangerously', url: 'https://appassets.androidplatform.net/index.html', virtualConsole: new VirtualConsole(), pretendToBeVisual: true,
  beforeParse(x) { x.matchMedia = () => ({ matches: false, addEventListener() {} }); x.indexedDB = new fidb.IDBFactory(); x.IDBKeyRange = fidb.IDBKeyRange; }
}).window;
let failed = 0;
setTimeout(() => {
  const show = (e) => (e ? `${e.at.getMonth() + 1}/${e.at.getDate()}${e.allDay ? ' all day' : ` ${e.at.getHours()}:${String(e.at.getMinutes()).padStart(2, '0')}`}` : 'none');
  const is = (made, text, want, g, extra = {}) => {
    const m = { id: 'x', createdAt: made.getTime(), transcript: text, entities: w.__t.x(text), ...extra };
    if (g) { m.eventAt = new Date(2026, 11, ...g.at).getTime(); if ('said' in g) m.timeSaid = g.said; }
    const got = show(w.__t.ev(m));
    if (got !== want) failed++;
    console.log(`${got === want ? 'ok  ' : 'FAIL'} ${made.getHours()}:${String(made.getMinutes()).padStart(2, '0')} ${g ? '[Gemini] ' : '[phone]  '}${text} = ${got}${got === want ? '' : ` (want ${want}; ${JSON.stringify(m.entities.times)})`}`);
  };
  const at0008 = new Date(2026, 11, 25, 0, 8); // Friday 25 Dec, 12:08 AM
  const at0300 = new Date(2026, 11, 25, 3, 0);
  const at0500 = new Date(2026, 11, 25, 5, 0);
  const said = 'Esok pagi kita kena pergi Indah Persona Kelang ambil baju sekolah';
  // Gemini put it on Saturday (the note in his screenshot)
  is(at0008, said, '12/25 8:00', { at: [26, 0, 0], said: false });
  is(at0008, said, '12/25 8:00', { at: [26, 9, 0], said: true });
  is(at0008, said, '12/25 8:00', { at: [25, 9, 0], said: true });
  is(at0300, 'Tomorrow at 7 PM call Ali', '12/25 19:00', { at: [26, 19, 0], said: true });
  is(at0008, 'Besok jam 10 pagi jumpa Farid', '12/25 10:00', { at: [26, 10, 0], said: true });
  // Not moved
  is(at0500, said, '12/26 8:00', { at: [26, 9, 0], said: true });
  is(at0008, 'Esok hari Sabtu pergi Kelang', '12/26 all day', { at: [26, 0, 0], said: false });
  is(at0008, 'Esok 26 hari bulan bayar sewa', '12/26 all day', { at: [26, 0, 0], said: false });
  is(at0008, 'Lusa pergi Kelang', '12/27 all day', { at: [27, 0, 0], said: false });
  is(at0008, 'Malam ni pukul 9 jumpa Ali', '12/25 21:00', { at: [25, 21, 0], said: true });
  is(at0008, said, '12/26 9:00', { at: [26, 9, 0], said: true }, { timeEdited: true });
  // The phone's own parser
  is(at0008, said, '12/25 8:00');
  is(at0300, 'Tomorrow at 7 PM call Ali', '12/25 19:00');
  is(at0008, 'Esok pukul 3 petang meeting', '12/25 15:00');
  is(at0500, 'Esok pukul 3 petang meeting', '12/26 15:00');
  // A part of the day with no hour: pagi / morning 8 AM, petang / afternoon 2 PM, malam / evening 7 PM
  const noon = new Date(2026, 11, 24, 12, 0);
  is(noon, 'Esok petang jumpa Ali kat Mid Valley', '12/25 14:00', { at: [25, 0, 0], said: false });
  is(noon, 'Esok malam dinner dengan family', '12/25 19:00', { at: [25, 20, 0], said: true });
  is(noon, 'Tomorrow morning call the bank', '12/25 8:00', { at: [25, 9, 0], said: true });
  is(noon, 'Esok pagi pukul 10 jumpa boss', '12/25 10:00', { at: [25, 10, 0], said: true });
  is(noon, 'Isnin depan buat FA', '12/28 all day', { at: [28, 0, 0], said: false });
  is(noon, 'Esok petang jumpa Ali kat Mid Valley', '12/25 14:00');
  is(noon, 'Esok malam dinner dengan family', '12/25 19:00');
  is(noon, 'Tomorrow morning call the bank', '12/25 8:00');
  is(noon, 'Isnin depan buat FA', '12/28 all day');
  is(noon, 'Tomorrow night movie with Aina', '12/25 19:00');
  is(noon, 'Last night was fun, call Ali tomorrow', '12/25 all day');
  console.log(failed ? `${failed} failed` : 'all after-midnight tests passed');
  process.exit(failed ? 1 : 0);
}, 1300);
