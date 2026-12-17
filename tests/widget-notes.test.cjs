// What the page hands the Reminders widget. Run: node tests/widget-notes.test.cjs index.html (needs jsdom and fake-indexeddb).
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0;
const check = (name, ok, got) => { if (!ok) failed++; console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${ok ? '' : ` -> ${JSON.stringify(got)}`}`); };

(async () => {
  let sent = null;
  let open = '';
  let pinned = 0;
  let ticks = {};
  let brief = null;
  let tried = 0;
  let review = null;
  let reviewSet = null;
  let answers = {};
  const scheduled = [];
  // Any other call on the bridge answers with nothing.
  const native = new Proxy({
    setWidgetNotes: (json) => { sent = JSON.parse(json); },
    takeWidgetOpen: () => { const o = open; open = ''; return o; },
    briefSettings: () => '{"on":false,"minute":450,"speak":true,"lang":"ms","volume":70}',
    setBrief: (...a) => { brief = a; },
    tryBrief: () => { tried++; },
    widgetDone: () => JSON.stringify(ticks),
    ackWidgetDone: (json) => { for (const id of Object.keys(JSON.parse(json))) delete ticks[id]; },
    pinRemindersWidget: () => { pinned++; },
    setReviewNotes: (json) => { review = JSON.parse(json); },
    reviewSettings: () => '{"on":false,"day":7,"minute":1260}',
    setReview: (...a) => { reviewSet = a; },
    tryReview: () => true,
    reviewAnswers: () => JSON.stringify(answers),
    ackReviewAnswers: (json) => { for (const id of Object.keys(JSON.parse(json))) delete answers[id]; },
    scheduleReminder: (id, at) => { scheduled.push([id, at]); }, cancelReminder() {}, isOnline: () => false, appVersion: () => '0.22'
  }, { get: (t, k) => (k in t ? t[k] : () => '') });
  const errors = [];
  const vc = new VirtualConsole();
  vc.on('jsdomError', (e) => { if (!/Not implemented/.test(e.message)) errors.push(e.message); });
  const dom = new JSDOM(html, {
    runScripts: 'dangerously', url: 'https://appassets.androidplatform.net/index.html', virtualConsole: vc, pretendToBeVisual: true,
    beforeParse(w) {
      w.matchMedia = () => ({ matches: false, addEventListener() {} });
      w.indexedDB = new fidb.IDBFactory(); w.IDBKeyRange = fidb.IDBKeyRange; w.structuredClone = structuredClone;
      w.EchoVaultNative = native;
      w.Element.prototype.scrollIntoView = function () { w.__scrolledTo = this.dataset.doneId; };
    }
  });
  const w = dom.window;
  const d = w.document;
  await sleep(1500);
  check('an empty vault sends an empty list', Array.isArray(sent) && sent.length === 0, sent);

  const add = async (text) => {
    d.getElementById('quickTextInput').value = text;
    d.getElementById('quickTextForm').dispatchEvent(new w.Event('submit', { cancelable: true }));
    await sleep(900);
    d.getElementById('closeToastBtn').click();
    await sleep(400);
  };
  await add('Jumpa Ali di Mid Valley esok pukul 3 petang');
  await add('Call Farid in 2 days at 10am');
  await add('Buy milk');
  const day = (n) => { const x = new Date(); x.setHours(0, 0, 0, 0); x.setDate(x.getDate() + n); return x.getTime(); };
  const ali = (sent || []).find((n) => /Ali/.test(n.title));
  check('a Malay note is sent for tomorrow 3 PM', ali && ali.at === day(1) + 15 * 3600000, sent);
  check('its place comes along', ali && ali.place === 'Mid Valley', ali);
  check('its spoken hint has no day or time', ali && ali.say === 'Jumpa Ali di Mid Valley', ali);
  await add("Okay so I need to call Puan Siti tomorrow at 11am about the tender documents because the deadline moved and the team is still waiting for her");
  const siti = sent.find((n) => /Siti/.test(n.title));
  check('a long note becomes a few words', siti && siti.say === 'call Puan Siti about the tender documents', siti);
  await add('Jangan lupa esok pukul 9 pagi bayar sewa rumah, lepas tu singgah kedai');
  const sewa = sent.find((n) => /sewa/.test(n.title));
  check('a long Malay note too', sewa && sewa.say === 'bayar sewa rumah', sewa);
  check('the full note still goes to the list', siti && /deadline/.test(siti.title), siti);
  const farid = sent.find((n) => /Farid/.test(n.title));
  check('in English too', farid && farid.say === 'Call Farid', farid);
  check('a note with no time is left out', sent.length === 4 && !sent.some((n) => /milk/.test(n.title)), sent);
  check('soonest first', sent[0].at <= sent[sent.length - 1].at, sent);

  open = ali.id;
  w.__evOpenFromWidget();
  check('a tap opens the Agenda', !d.getElementById('notesDrawer').classList.contains('hidden') && d.getElementById('notesTabAgenda').getAttribute('aria-selected') === 'true');
  check('at that note', w.__scrolledTo === ali.id, w.__scrolledTo);

  const box = () => [...d.querySelectorAll('#notesList [data-done-id]')].find((b) => b.dataset.doneId === ali.id);
  box().click(); await sleep(700);
  check('a done note leaves the widget', !sent.some((n) => n.id === ali.id), sent);
  box().click(); await sleep(700);
  check('and comes back when unticked', sent.some((n) => n.id === ali.id), sent);

  const tickedAt = Date.now() - 3600000;
  ticks = { [ali.id]: tickedAt, gone: tickedAt };
  await w.__evApplyWidgetDone(); await sleep(500);
  check('a tick in the floating list marks the note done', box().getAttribute('aria-checked') === 'true' && !sent.some((n) => n.id === ali.id), sent);
  check('and is then forgotten, also for a deleted note', Object.keys(ticks).length === 0, ticks);

  d.getElementById('addRemindersWidgetBtn').click();
  check('Settings can add the widget', pinned === 1 && !d.getElementById('addRemindersWidgetBtn').classList.contains('hidden'), pinned);
  const set = (id, prop, v) => { d.getElementById(id)[prop] = v; d.getElementById(id).dispatchEvent(new w.Event('change')); };
  check('the morning brief starts off, at 7:30', !d.getElementById('briefOn').checked && d.getElementById('briefTime').value === '07:30' && d.getElementById('briefOptions').classList.contains('hidden'));
  set('briefOn', 'checked', true);
  set('briefTime', 'value', '08:05');
  set('briefLang', 'value', 'en');
  set('briefVolume', 'value', '100');
  check('its settings reach the phone', JSON.stringify(brief) === '[true,485,true,"en",100]', brief);
  set('briefTime', 'value', '');
  check('a cleared time keeps the last one', brief[1] === 485, brief);
  d.getElementById('briefTryBtn').click();
  check('it can be tried', tried === 1, tried);
  d.getElementById('notesDrawer').classList.add('hidden');
  open = 'today';
  w.__evOpenFromWidget();
  check('its notification opens Today', d.getElementById('notesTabToday').getAttribute('aria-selected') === 'true');
  const ids = () => review.notes.map((n) => n.title);
  check('only notes with no time go to the weekly review', JSON.stringify(ids()) === '["Buy milk"]', review);
  await add('Idea kedai kopi dekat Bangsar');
  await add('Beli hadiah untuk mak');
  check('a place alone is still no time', ids().includes('Idea kedai kopi dekat Bangsar') && ids().length === 3, ids());
  const [milk, kopi, mak] = ['milk', 'kopi', 'hadiah'].map((t) => review.notes.find((n) => n.title.includes(t)).id);
  const when = day(3) + 9 * 3600000;
  answers = { [kopi]: { keep: true }, [mak]: { at: when }, gone: { keep: true } };
  await w.__evApplyWidgetDone(); await sleep(500);
  check('"Just keep it" never comes back', JSON.stringify(ids()) === '["Buy milk"]', ids());
  check('a time set there becomes a reminder', sent.some((n) => n.id === mak && n.at === when) && scheduled.some((x) => x[0] === mak), sent);
  check('answers are then forgotten', Object.keys(answers).length === 0, answers);
  ticks = { [milk]: Date.now() };
  await w.__evApplyWidgetDone(); await sleep(500);
  check('a done one leaves it', ids().length === 0, ids());
  open = `note:${kopi}`; w.__scrolledTo = null;
  w.__evOpenFromWidget();
  check('a tap on one opens it in the Timeline', d.getElementById('notesTabTimeline').getAttribute('aria-selected') === 'true' && !!d.querySelector(`[data-note-id="${kopi}"]`));
  set('reviewOn', 'checked', true);
  set('reviewDay', 'value', '6');
  check('its settings reach the phone', JSON.stringify(reviewSet) === '[true,6,1260]', reviewSet);
  set('briefOn', 'checked', false);
  check('voice settings stay while either is on', !d.getElementById('voiceOptions').classList.contains('hidden'));
  check('no script errors', errors.length === 0, errors);
  console.log(failed ? `${failed} failed` : 'all widget tests passed');
  process.exit(failed ? 1 : 0);
})();
