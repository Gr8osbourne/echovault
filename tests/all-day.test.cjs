// A day with no time is an all-day note. Run: node tests/all-day.test.cjs index.html (needs jsdom and fake-indexeddb).
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>')
  .replace('      function reminderTimesFor(mem,', '      window.__t = { noteEvent: (m) => noteEvent(m), reminderTimesFor: (m) => reminderTimesFor(m), times: (x) => extractEntities(x).times };\n      function reminderTimesFor(mem,');
const dom = new JSDOM(html, {
  runScripts: 'dangerously', url: 'https://appassets.androidplatform.net/index.html', virtualConsole: new VirtualConsole(), pretendToBeVisual: true,
  beforeParse(w) { w.matchMedia = () => ({ matches: false, addEventListener() {} }); w.indexedDB = new fidb.IDBFactory(); w.IDBKeyRange = fidb.IDBKeyRange; }
});
let failed = 0;
const check = (name, ok, got) => { if (!ok) failed++; console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${ok ? '' : ` -> ${got}`}`); };
setTimeout(() => {
  const T = dom.window.__t;
  const now = new Date(); now.setHours(12, 0, 0, 0);
  const at = (days, h, m = 0) => { const d = new Date(now); d.setDate(d.getDate() + days); d.setHours(h, m, 0, 0); return d.getTime(); };
  const note = (transcript, more = {}) => ({ id: 'x', createdAt: now.getTime(), transcript, entities: { places: [], times: T.times(transcript) }, ...more });
  const show = (m) => { const e = T.noteEvent(m); return e ? `${e.allDay ? 'all day' : 'timed'} ${e.at.toLocaleString('en-GB')}` : 'none'; };
  const is = (m, allDay, ms) => { const e = T.noteEvent(m); return e && e.allDay === allDay && (ms === undefined || e.at.getTime() === ms); };
  for (const x of ['Esok hantar kereta servis', 'Lusa bayar sewa', 'Tomorrow call Farid', 'Hari Isnin depan buat FA', 'Submit report on Friday', 'Settle claims by Monday', 'Minggu depan jumpa boss']) { const m = note(x); check(`all day: ${x}`, is(m, true), show(m)); }
  for (const [x, ms] of [['Esok pukul 3 petang jumpa Ali', at(1, 15)], ['Esok pukul tiga petang jumpa Ali', at(1, 15)], ['Esok pagi hantar kereta', at(1, 9)], ['Call Farid in 2 days at 10am', at(2, 10)], ['Tomorrow at 10am dentist', at(1, 10)], ['Esok 3 petang jumpa Ali', at(1, 15)], ['Jumpa Ali esok 8 malam', at(1, 20)], ['Esok lunch dengan Ali 1pm', at(1, 13)], ['Hari Isnin 3 petang jumpa Ali'], ['Friday at 4pm call Farid'], ['Call Farid on Friday at 4pm']]) { const m = note(x); check(`timed: ${x}`, is(m, false, ms), show(m)); }
  check('"last Friday" is not a day to come', T.noteEvent(note('Last Friday was fun')) === null);
  check('"2 malam" is two nights', is(note('Esok gerak, 3 hari 2 malam di Melaka'), true, at(1, 0)), show(note('Esok gerak, 3 hari 2 malam di Melaka')));
  check('nothing said stays without a day', T.noteEvent(note('Beli hadiah untuk mak')) === null);
  const g = (t, ms, more) => note(t, { eventAt: ms, ...more });
  check('Gemini midnight for a day is all day', is(g('Minggu depan hari Isnin or Selasa kot bos nak aku buat', at(4, 0)), true, at(4, 0)));
  check('but not when midnight was said', is(g('Isnin pukul 12 malam ada launch', at(4, 0)), false));
  check('Gemini 7:00 for a day is all day', is(g('Jumaat ni aku cuti', at(1, 7)), true));
  check('but not when the time was said', is(g('Jumaat pukul 7 pagi gerak', at(1, 7)), false) && is(g('Jumaat lepas Subuh gerak', at(1, 7)), false));
  check("Gemini's own answer counts", is(g('Friday settle it', at(1, 14), { timeSaid: false }), true) && is(g('Friday settle it', at(1, 9), { timeSaid: true }), false));
  check('a time set by hand ends it', is(g('Isnin depan buat FA', at(4, 0), { timeEdited: true }), false));
  const w = T.reminderTimesFor(g('Isnin depan buat FA', at(4, 0), { reminderLeadMin: 60 }));
  check('it rings at 9:00 that morning, not the night before', w && w.fire === at(4, 9), w && new Date(w.fire));
  const d2 = T.reminderTimesFor(g('Isnin depan buat FA', at(4, 0), { reminderLeadMin: 1440 }));
  check('"1 day before" still works', d2 && d2.fire === at(3, 9), d2 && new Date(d2.fire));
  console.log(failed ? `${failed} failed` : 'all all-day tests passed');
  process.exit(failed ? 1 : 0);
}, 1300);
