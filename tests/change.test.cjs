// "Postpone ke besok pagi" moves the plan it's about. Run: node tests/change.test.cjs index.html (needs jsdom and fake-indexeddb).
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>')
  .replace('      function readChange(raw) {', '      window.__t = { find: (m) => findChange(m), read: (x) => readChange(x), ev: (m) => noteEvent(m), x: (t) => extractEntities(t), get st() { return state; }, get db() { return dbApi; }, save: (m, o) => saveWrittenNote(m, o), hint: (m) => noteHint(m), refresh: () => refreshMemoriesFromDb(), gem: (m, g) => applyGeminiResult(m, g) };\n      function readChange(raw) {');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0;
const check = (name, ok, got) => { if (!ok) failed++; console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${ok ? '' : ` -> ${JSON.stringify(got)}`}`); };
(async () => {
  const alarms = {};
  let notes = [];
  let asked = [];
  let pinged = 0;
  let visible = true;
  let answers = {};
  const native = new Proxy({
    setWidgetNotes: (j) => { notes = JSON.parse(j); }, setChangeQuestions: (j) => { asked = JSON.parse(j); }, notifyChangeQuestion: () => { pinged++; },
    appVisible: () => visible, changeAnswers: () => JSON.stringify(answers), ackChangeAnswers: () => { answers = {}; },
    briefSettings: () => '{"on":true,"minute":450,"speak":true,"lang":"ms","volume":70}', reviewSettings: () => '{"on":false,"day":7,"minute":1260}',
    widgetDone: () => '{}', reviewAnswers: () => '{}', scheduleReminder: (id, at) => { alarms[id] = at; }, cancelReminder: (id) => { delete alarms[id]; }, isOnline: () => false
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
  const T = w.__t;
  if (!T) { console.log('page did not start', errors); process.exit(1); }

  // ---- Which plan, and when to ---- (said on a Thursday at 18:00)
  const made = new Date(2026, 11, 17, 18, 0).getTime();
  const D = (day, h = 0, m = 0) => new Date(2026, 11, day, h, m).getTime();
  const plan = (id, text, at, allDay) => ({ id, createdAt: made - 3600000, transcript: text, transcriptionTier: 'text', entities: T.x(text), eventAt: at, timeEdited: true, ...(allDay ? { allDaySet: true } : {}) });
  const seed = plan('seed', 'Malam ni lepas Isyak ada meeting dengan Seed, Riana, Wani and also Aina online.', D(17, 20, 30));
  const idham = plan('idham', 'Meeting dengan boss Idham malam ni pasal budget', D(17, 22));
  const car = plan('car', 'Besok hantar servis kereta', D(18), true);
  const ali = plan('ali', 'Lunch dengan Ali hari Jumaat', D(18, 13));
  const sewa = plan('sewa', 'Bayar sewa hari Isnin', D(21), true);
  const run = (list, text, more = {}) => { T.st.memories = list; return T.find({ id: 'new', createdAt: made, transcript: text, transcriptionTier: 'text', entities: T.x(text), ...more }); };
  const show = (c) => (c ? `${c.kind}${c.sure ? '' : '?'} ${c.options.map((o) => `${o.id}>${o.off ? 'off' : `${new Date(o.at).getDate()}${o.allDay ? '' : ` ${new Date(o.at).getHours()}:${String(new Date(o.at).getMinutes()).padStart(2, '0')}`}`}`).join(', ')}` : 'none');
  const is = (list, text, want, more) => { const got = show(run(list, text, more)); check(`${text} = ${want}`, got === want, [got, T.read(text)]); };
  const all = [seed, car, ali, sewa];
  is(all, 'Nampak gaya meeting malam ni lepas Isyak, kena postpone ke besok pagi.', 'move seed>18 8:00');
  is(all, 'Nampak gaya meeting malam ni lepas Isyak, kena postpone ke besok pagi.', 'move seed>18 8:00', { eventAt: D(17, 20, 30) });
  is(all, 'Meeting malam ni postpone ke esok pukul 10 pagi', 'move seed>18 10:00');
  is(all, 'Postpone meeting malam ni ke hari Isnin', 'move seed>21');
  is(all, 'Nampak gaya meeting malam ni kena postpone ke besok pagi.', 'move seed>18 8:00', { eventAt: D(18, 9) });
  is(all, 'Meeting malam ni postpone ke besok lepas Subuh', 'move seed>18 6:30');
  is(all, 'Meeting malam ni postpone ke hari Isnin 3 petang', 'move seed>21 15:00');
  is(all, 'Meeting malam ni postpone ke 22 hari bulan pukul 10 pagi', 'move seed>22 10:00');
  is(all, 'Meeting malam ni postpone ke 22 hari bulan petang', 'move seed>22 14:00');
  is(all, 'Meeting malam ni tukar ke pukul 9', 'move seed>17 21:00');
  is(all, 'Meeting malam ni postpone dulu', 'move seed>off');
  is(all, 'Tonight\'s meeting got postponed to tomorrow at 3pm', 'move seed>18 15:00');
  is(all, 'Reschedule the meeting with Riana to Friday 4pm', 'move seed>18 16:00');
  is(all, 'Meeting dengan Riana ditangguhkan ke 22 hari bulan', 'move seed>22');
  is(all, 'Lunch dengan Ali anjak ke pukul 2 petang', 'move ali>18 14:00');
  is(all, 'Servis kereta esok tangguh ke hari Isnin', 'move car>21');
  is(all, 'Meeting malam ni cancel', 'cancel seed>off');
  is(all, 'Meeting malam ni tak jadi', 'cancel seed>off');
  is(all, 'Batalkan lunch dengan Ali', 'cancel ali>off');
  is([seed, idham, car], 'Meeting malam ni postpone ke besok pagi', 'move? seed>18 8:00, idham>18 8:00');
  is([seed, idham, car], 'Meeting dengan Idham malam ni postpone ke besok pagi', 'move idham>18 8:00');
  is([seed, idham, car], 'Meeting budget malam ni postpone ke besok pagi', 'move idham>18 8:00');
  is([seed, idham], 'Meeting malam ni pukul 10 postpone ke besok pagi', 'move idham>18 8:00');
  is(all, 'Bagitau Riana nak postpone meeting malam ni ke esok', 'move? seed>18');
  // Not a change, or not one of these
  is(all, 'Meeting dengan Farid malam ni postpone ke esok', 'none');
  is(all, 'Meeting pagi ni postpone ke esok', 'none');
  is(all, 'Jangan postpone meeting malam ni', 'none');
  is(all, 'Kalau boleh postpone meeting malam ni ke esok', 'none');
  is(all, 'Cancel subscription Netflix esok', 'none');
  is(all, 'Tukar minyak hitam kereta esok', 'none');
  is(all, 'Pindah ke rumah baru hari Sabtu', 'none');
  is(all, 'Meeting malam ni dengan Ali pukul 9', 'none');
  is(all, 'Tak jadi masalah, esok boleh', 'none');
  is([], 'Meeting malam ni postpone ke besok pagi', 'none');
  is([{ ...seed, doneAt: 1 }], 'Meeting malam ni postpone ke besok pagi', 'none');

  // ---- In the app ----
  await T.refresh();
  const add = async (text) => {
    d.getElementById('quickTextInput').value = text;
    d.getElementById('quickTextForm').dispatchEvent(new w.Event('submit', { cancelable: true }));
    await sleep(700);
    return (await T.db.getAll()).filter((m) => m.transcript === text).pop();
  };
  const get = (id) => T.db.get(id);
  const sheet = () => d.getElementById('changeSheet');
  const tomorrow = (h) => { const x = new Date(); x.setDate(x.getDate() + (new Date().getHours() < 4 ? 0 : 1)); x.setHours(h, 0, 0, 0); return x.getTime(); };
  const inDays = (n, h) => { const x = new Date(); x.setDate(x.getDate() + n); x.setHours(h, 0, 0, 0); return x.getTime(); };
  const one = await add('Meeting dengan Riana lusa pukul 8 malam');
  check('the meeting is set', alarms[one.id] && T.ev(one).at.getTime() === inDays(2, 20), one);
  const said = await add('Meeting dengan Riana lusa postpone ke 3 hari lagi pukul 10 pagi');
  let m = await get(one.id);
  check('it moves', T.ev(m).at.getTime() === inDays(3, 10), [show(T.find(said)), m]);
  check('what was said is kept with it, and is no reminder itself', m.movedFrom.said === said.transcript && said.mergedInto === one.id && !alarms[said.id] && alarms[one.id] > inDays(3, 1), alarms);
  check('one reminder in the window, saying it moved', notes.length === 1 && /moved from/.test(notes[0].place), notes);
  check('a sheet says so', /Moved to/.test(sheet().textContent) && /Undo/.test(sheet().textContent), sheet() && sheet().textContent);
  sheet().querySelector('[data-undo]').click();
  await sleep(500);
  m = await get(one.id);
  check('Undo puts it back, and the note is its own', T.ev(m).at.getTime() === inDays(2, 20) && !m.movedFrom && !(await get(said.id)).mergedInto && alarms[said.id] && alarms[one.id] < inDays(3, 0), m);
  await T.db.delete(said.id); await T.refresh();

  const two = await add('Meeting dengan Farid lusa pukul 9 malam');
  const which = await add('Meeting lusa malam postpone dulu');
  check('two that fit: it asks', which.changeAsk && which.changeAsk.options.length === 2 && /Which one is postponed/.test(sheet().textContent), which);
  check('nothing has moved yet', !(await get(one.id)).movedFrom && !(await get(two.id)).movedFrom);
  check('the phone has the question too', asked.length === 1 && asked[0].options.length === 2 && pinged === 0, asked);
  sheet().querySelector(`[data-pick="${two.id}"]`).click();
  await sleep(600);
  check('the pick is put off with no time', (await get(two.id)).timeOff && !T.ev(await get(two.id)) && !alarms[two.id] && alarms[one.id], alarms);
  check('and the question is gone', asked.length === 0, asked);
  sheet().remove();
  await T.db.delete(two.id); await T.refresh();

  const three = await add('Meeting dengan Wani lusa pukul 9 malam');
  visible = false;
  const away = await add('Meeting lusa malam tukar ke 4 hari lagi pukul 11 pagi');
  check('away from the app: a notification, no sheet', pinged === 1 && !sheet() && asked.length === 1, [pinged, asked]);
  check('with all the phone needs', asked[0].options.every((o) => o.at === inDays(4, 11) && o.fire > 0 && o.fire <= o.at && /moved from/.test(o.from)), asked[0] && asked[0].options);
  answers = { [away.id]: three.id };
  await w.__evApplyWidgetDone();
  check('an answer given outside is saved', T.ev(await get(three.id)).at.getTime() === inDays(4, 11) && (await get(away.id)).mergedInto === three.id && Object.keys(answers).length === 0, await get(three.id));
  visible = true;

  const c = await add('Meeting dengan Wani cancel');
  m = await get(three.id);
  check('cancelled: off the list, with Undo', m.doneAt && m.movedFrom.kind === 'cancel' && !alarms[three.id] && c.mergedInto === three.id, m);
  sheet().querySelector('[data-undo]').click();
  await sleep(500);
  m = await get(three.id);
  check('Undo of a cancel goes back to the moved time', !m.doneAt && m.movedFrom && m.movedFrom.kind === 'move' && T.ev(m).at.getTime() === inDays(4, 11) && alarms[three.id], m);

  // Gemini writes a recording out
  const g = { id: 'g1', createdAt: Date.now(), transcript: '[Audio queued for transcription]', transcriptionTier: 'queued', entities: { places: [], times: [], contacts: [], keywords: [] } };
  await T.db.put(g);
  const iso = new Date(inDays(2, 20) - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 16);
  await T.gem(g, { model: 'x', transcript: 'Meeting dengan Riana lusa kena postpone ke esok pagi.', places: [], event: { title: 'Meeting', start: iso, time_said: true } });
  await sleep(300);
  check('a recording moves it too', g.mergedInto === one.id && !T.ev(await get(one.id)).allDay && T.ev(await get(one.id)).at.getTime() === tomorrow(8) && !alarms[g.id], [g, await get(one.id)]);
  check('the brief does not say the old day', !/lusa/i.test(T.hint(await get(one.id))), T.hint(await get(one.id)));
  check('no script errors', !errors.length, errors);
  console.log(failed ? `${failed} failed` : 'all change-of-plan tests passed');
  process.exit(failed ? 1 : 0);
})();
