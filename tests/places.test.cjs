// Place tags on typed notes. Run: node tests/places.test.cjs index.html (needs jsdom and fake-indexeddb).
const { JSDOM, VirtualConsole } = require('jsdom');
const fs = require('fs');
const fidb = require('fake-indexeddb');
const html = fs.readFileSync(process.argv[2] || 'index.html', 'utf8')
  .replace('<script src="https://cdn.tailwindcss.com"></script>', '<script>window.tailwind={}</script>');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const cases = [
  ["Hello, hello, hello. Where are you? I'm Malaysia. I'm in Malaysia.", ''],
  ['I am from Malaysia', ''],
  ['Saya di Malaysia sekarang', ''],
  ['Jumpa Ali di Mid Valley esok 3 petang', 'Mid Valley'],
  ["Meeting at Bangsar South tomorrow, I'm in Malaysia now", 'Bangsar South'],
  ['Flight to Singapore on Friday', 'Singapore']
];
(async () => {
  const dom = new JSDOM(html, {
    runScripts: 'dangerously', url: 'https://appassets.androidplatform.net/index.html',
    virtualConsole: new VirtualConsole(), pretendToBeVisual: true,
    beforeParse(w) { w.matchMedia = () => ({ matches: false, addEventListener() {} }); w.indexedDB = new fidb.IDBFactory(); w.IDBKeyRange = fidb.IDBKeyRange; w.structuredClone = structuredClone; }
  });
  const d = dom.window.document;
  await sleep(1500);
  let failed = 0;
  for (const [text, want] of cases) {
    d.getElementById('quickTextInput').value = text;
    d.getElementById('quickTextForm').dispatchEvent(new dom.window.Event('submit', { cancelable: true }));
    await sleep(700);
    const got = d.getElementById('toastPlaceInput').value;
    const ok = got === want;
    if (!ok) failed++;
    console.log(`${ok ? 'ok  ' : 'FAIL'} ${JSON.stringify(text)} -> ${JSON.stringify(got)}${ok ? '' : ` (want ${JSON.stringify(want)})`}`);
    d.getElementById('closeToastBtn').click();
    await sleep(200);
  }
  console.log(failed ? `${failed} failed` : 'all place tests passed');
  process.exit(failed ? 1 : 0);
})();
