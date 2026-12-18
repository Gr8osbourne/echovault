// "Sebelum 22 hari bulan" is the 21st; calendar dates without Gemini. Run: node tests/before.test.cjs index.html
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>')
  .replace('      function briefIsOn() {', '      window.__t = { ev: (m) => noteEvent(m), x: (t) => extractEntities(t), hint: (m) => noteHint(m) };\n      function briefIsOn() {');
const w = new JSDOM(html, {
  runScripts: 'dangerously', url: 'https://appassets.androidplatform.net/index.html', virtualConsole: new VirtualConsole(), pretendToBeVisual: true,
  beforeParse(x) { x.matchMedia = () => ({ matches: false, addEventListener() {} }); x.indexedDB = new fidb.IDBFactory(); x.IDBKeyRange = fidb.IDBKeyRange; }
}).window;
let failed = 0;
setTimeout(() => {
  const made = new Date(2026, 11, 17, 21, 0).getTime(); // a Thursday
  const show = (e) => (e ? `${e.at.getMonth() + 1}/${e.at.getDate()}${e.allDay ? '' : ` ${e.at.getHours()}:${String(e.at.getMinutes()).padStart(2, '0')}`}` : 'none');
  const is = (text, want, g) => {
    const m = { id: 'x', createdAt: made, transcript: text, entities: w.__t.x(text) };
    if (g) m.eventAt = new Date(2026, 11, ...g).getTime();
    const got = show(w.__t.ev(m));
    if (got !== want) failed++;
    console.log(`${got === want ? 'ok  ' : 'FAIL'} ${g ? '[Gemini] ' : ''}${text} = ${got}${got === want ? '' : ` (want ${want}; ${JSON.stringify(m.entities.times)})`} · hint: ${w.__t.hint(m)}`);
  };
  // Gemini's date
  is('Okay, minggu depan sebelum 22 hari bulan, boss Idham nak aku buat FA untuk tender', '12/21', [22, 0, 0]);
  is('Okay, minggu depan sebelum 22 hari bulan, boss Idham nak aku buat FA', '12/21', [22, 9, 0]);
  is('Sebelum dua puluh dua hari bulan buat FA', '12/21', [22, 0, 0]);
  is('Sebelum 22 hari bulan buat FA', '12/21', [21, 0, 0]);
  is('Okey minggu depan hari Isnin or Selasa kot bos nak aku buat before before 22nd last', '12/21', [21, 0, 0]);
  is('Before Friday submit claim', '12/17', [18, 0, 0]);
  is('Sebelum 22 hari bulan pukul 5 petang hantar', '12/22 17:00', [22, 17, 0]);
  is('22 hari bulan jumpa boss', '12/22', [22, 0, 0]);
  // The phone's own parser
  is('Sebelum 22 hari bulan buat FA', '12/21');
  is('Minggu depan sebelum 22 hari bulan buat FA', '12/21');
  is('22 hari bulan jumpa boss', '12/22');
  is('22hb ni jumpa boss', '12/22');
  is('dua puluh dua hari bulan jumpa boss', '12/22');
  is('22 Disember pukul 3 petang jumpa Ali', '12/22 15:00');
  is('Jumaat 25 hari bulan pukul 10 pagi gerak', '12/25 10:00');
  is('Submit report before 22nd', '12/21');
  is('Submit report before December 22nd', '12/21');
  is('Dentist on 5 January', '1/5');
  is('Bayar 5 hari bulan', '1/5');
  is('Before Monday submit claim', '12/20');
  is('Sebelum hari Isnin hantar claim', '12/20');
  is('Sebelum esok siapkan slide', '12/17');
  is('Hantar sebelum Isnin pukul 5 petang', '12/21 17:00');
  is('Esok sebelum pukul 5 petang hantar', '12/18 17:00');
  is('By Monday settle claims', '12/21');
  is('Lagi 2 hari bayar sewa', '12/19');
  is('Meeting on the 2nd floor', 'none');
  is('I may be late, 10 may come', 'none');
  is('Beli 5 biji telur sebelum masak', 'none');
  console.log(failed ? `${failed} failed` : 'all before-a-day tests passed');
  process.exit(failed ? 1 : 0);
}, 1300);
