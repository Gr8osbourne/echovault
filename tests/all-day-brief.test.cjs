// With the morning brief on, an all-day note doesn't ring as well. Run: node tests/all-day-brief.test.cjs index.html
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>')
  .replace('      function briefIsOn() {', '      window.__t = { db: dbApi, menu: (id) => openReminderMenu(id), time: (id) => openTimeEditor(id), ev: (m) => noteEvent(m), sync: (m, o) => syncPhoneReminder(m, o), allDaySync: () => syncAllDayReminders() };\n      function briefIsOn() {');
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
  const ring = (days) => { const x = new Date(); x.setDate(x.getDate() + days); x.setHours(8, 0, 0, 0); return x.getTime(); };
  const pick = async (id, lead) => { await w.__t.menu(id); d.querySelector(`#reminderMenu [data-lead="${lead}"]`).click(); await sleep(400); };
  const toggle = async (v) => { const b = d.getElementById('briefOn'); b.checked = v; b.dispatchEvent(new w.Event('change')); await sleep(700); };
  const day = await add('Lusa bayar sewa');
  const timed = await add('Lusa pukul 3 petang jumpa Ali');
  check('brief on: the all-day note sets no alarm', !(day in alarms), alarms);
  check('a timed note still does', timed in alarms, alarms);
  await toggle(false);
  check('brief off: it rings at 8:00 that day', alarms[day] === ring(2), alarms);
  await toggle(true);
  check('brief on again: the alarm is taken off', !(day in alarms) && timed in alarms, alarms);
  await pick(day, 1440);
  check('1 day before still rings', alarms[day] === ring(1), alarms);
  await pick(day, 0);
  check('an 8:00 ring can be asked for on one note', alarms[day] === ring(2), alarms);
  await pick(day, 'main');
  check('and given back to the brief', !(day in alarms), alarms);
  const m = await w.__t.db.get(day);
  m.eventAt = ring(2) + 6 * 3600000; m.timeEdited = true;
  w.__t.sync(m);
  check('setting a time makes it ring as usual', day in alarms, alarms);
  // The time editor: a day with no time
  const edit = async (fill) => { await w.__t.time(timed); fill(d.getElementById('timeEditor')); d.querySelector('#timeEditor [data-save]').click(); await sleep(400); return w.__t.ev(await w.__t.db.get(timed)); };
  const iso = (t) => { const x = new Date(t); return `${x.getFullYear()}-${String(x.getMonth() + 1).padStart(2, '0')}-${String(x.getDate()).padStart(2, '0')}`; };
  let e = await edit((q) => { q.querySelector('#teDate').value = iso(ring(3)); q.querySelector('#teTime').value = ''; });
  check('an emptied time means all day', e.allDay && iso(e.at) === iso(ring(3)) && !(timed in alarms) && !d.getElementById('timeEditor'), [e, alarms]);
  await w.__t.time(timed);
  check('the editor opens on All day, time hidden', d.getElementById('teAllDay').checked && d.getElementById('teTime').classList.contains('hidden'));
  d.querySelector('#timeEditor [data-close]').click();
  e = await edit((q) => { q.querySelector('#teAllDay').click(); q.querySelector('#teTime').value = '15:30'; });
  check('giving it a time later makes it a usual reminder', !e.allDay && e.at.getHours() === 15 && iso(e.at) === iso(ring(3)) && timed in alarms, [e, alarms]);
  e = await edit((q) => { q.querySelector('#teAllDay').click(); });
  check('the All day box does the same', e.allDay && iso(e.at) === iso(ring(3)) && !(timed in alarms), [e, alarms]);
  e = await edit((q) => { q.querySelector('#teDate').value = iso(Date.now()); });
  check('today can be all day too', e.allDay && iso(e.at) === iso(Date.now()), e);
  // v0.50: after updating, every note's reminder is set again once (v0.49/v0.50 moved some times).
  await toggle(false);
  const pagi = await add('Esok pagi hantar kereta');
  const lusa = await add('Lusa bayar bil air');
  alarms[pagi] = 111; alarms[lusa] = 222; // as an older version left them
  for (const id of [pagi, lusa]) { const x = await w.__t.db.get(id); x.reminderFireAt = id === pagi ? 111 : 222; await w.__t.db.put(x); }
  w.localStorage.setItem('echovault_all_day_alert', 'ring');
  await w.__t.allDaySync();
  const pm = await w.__t.db.get(pagi);
  check('after the update, a timed note is set again at its new time', alarms[pagi] === pm.reminderFireAt && alarms[pagi] !== 111 && new Date(pm.reminderAt).getHours() === 8, [alarms[pagi], pm.reminderAt && new Date(pm.reminderAt)]);
  check('and an all-day note rings at 8:00', alarms[lusa] === ring(2), alarms[lusa]);
  alarms[pagi] = 333;
  await w.__t.allDaySync();
  check('only once', alarms[pagi] === 333, alarms[pagi]);
  check('no script errors', !errors.length, errors);
  console.log(failed ? `${failed} failed` : 'all brief-and-all-day tests passed');
  process.exit(failed ? 1 : 0);
})();
