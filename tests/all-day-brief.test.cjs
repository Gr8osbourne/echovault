// With the morning brief on, an all-day note doesn't ring as well. Run: node tests/all-day-brief.test.cjs index.html
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>')
  .replace('      function briefIsOn() {', '      window.__t = { db: dbApi, menu: (id) => openReminderMenu(id), sync: (m, o) => syncPhoneReminder(m, o) };\n      function briefIsOn() {');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0;
const check = (name, ok, got) => { if (!ok) failed++; console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${ok ? '' : ` -> ${JSON.stringify(got)}`}`); };
(async () => {
  let on = true;
  const alarms = {};
  const native = new Proxy({
    briefSettings: () => JSON.stringify({ on, minute: 450, speak: true, lang: 'ms', volume: 70 }),
    setBrief: (v) => { on = v; }, widgetDone: () => '{}', reviewAnswers: () => '{}', reviewSettings: () => '{"on":false,"day":7,"minute":1260}',
    scheduleReminder: (id, at) => { alarms[id] = at; }, cancelReminder: (id) => { delete alarms[id]; }, isOnline: () => false
  }, { get: (t, k) => (k in t ? t[k] : () => '') });
  const errors = [];
  const vc = new VirtualConsole();
  vc.on('jsdomError', (e) => { if (!/Not implemented/.test(e.message)) errors.push(e.message); });
  const w = new JSDOM(html, {
    runScripts: 'dangerously', url: 'https://appassets.androidplatform.net/index.html', virtualConsole: vc, pretendToBeVisual: true,
    beforeParse(x) { x.matchMedia = () => ({ matches: false, addEventListener() {} }); x.indexedDB = new fidb.IDBFactory(); x.IDBKeyRange = fidb.IDBKeyRange; x.structuredClone = structuredClone; x.EchoVaultNative = native; }
  }).window;
  const d = w.document;
  await sleep(1500);
  const add = async (text) => {
    d.getElementById('quickTextInput').value = text;
    d.getElementById('quickTextForm').dispatchEvent(new w.Event('submit', { cancelable: true }));
    await sleep(700);
    return (await w.__t.db.getAll()).find((m) => m.transcript === text).id;
  };
  const ring = (days) => { const x = new Date(); x.setDate(x.getDate() + days); x.setHours(9, 0, 0, 0); return x.getTime(); };
  const pick = async (id, lead) => { await w.__t.menu(id); d.querySelector(`#reminderMenu [data-lead="${lead}"]`).click(); await sleep(400); };
  const toggle = async (v) => { const b = d.getElementById('briefOn'); b.checked = v; b.dispatchEvent(new w.Event('change')); await sleep(700); };
  const day = await add('Lusa bayar sewa');
  const timed = await add('Lusa pukul 3 petang jumpa Ali');
  check('brief on: the all-day note sets no alarm', !(day in alarms), alarms);
  check('a timed note still does', timed in alarms, alarms);
  await toggle(false);
  check('brief off: it rings at 9:00 that day', alarms[day] === ring(2), alarms);
  await toggle(true);
  check('brief on again: the alarm is taken off', !(day in alarms) && timed in alarms, alarms);
  await pick(day, 1440);
  check('1 day before still rings', alarms[day] === ring(1), alarms);
  await pick(day, 0);
  check('a 9:00 ring can be asked for on one note', alarms[day] === ring(2), alarms);
  await pick(day, 'main');
  check('and given back to the brief', !(day in alarms), alarms);
  const m = await w.__t.db.get(day);
  m.eventAt = ring(2) + 6 * 3600000; m.timeEdited = true;
  w.__t.sync(m);
  check('setting a time makes it ring as usual', day in alarms, alarms);
  check('no script errors', !errors.length, errors);
  console.log(failed ? `${failed} failed` : 'all brief-and-all-day tests passed');
  process.exit(failed ? 1 : 0);
})();
