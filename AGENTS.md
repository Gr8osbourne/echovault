# EchoVault (v2.1) — Project Handoff for AI Agents (`AGENTS.md`)

> This is the single source of truth for any coding agent working on this repo.
> `GEMINI.md` and `CLAUDE.md` only point here — edit this file, not those.
>
> Last updated against commit `1f89cfd` (PR #5, "Let voice-note playback be stopped").

---

## 1. Project Overview & Goal

### What We Are Building
**EchoVault** is a zero-cost, local-first, voice-first Personal Memory & Action Router Progressive Web App (PWA). It turns spontaneous spoken thoughts into active, automatically linked memories and one-tap device actions without requiring folders, tags, subscriptions, or paid backend servers.

### Target User
- Daily note-takers, mobile-first professionals, commuters, founders, and consultants who capture thoughts on the go.
- Users burned out by high-maintenance "second brain" tools (Notion, Obsidian, Evernote) who want instant capture without filing overhead or overdue-task guilt.
- Primary user speaks **mixed Bahasa Melayu / English**; capture, parsing and transcription must handle both.

### Core Problem & Market Gap
Research across note-taking apps reveals high abandonment (~77% drop-off within 3 days on mobile; ~33% annual switching) caused by:
1. **Capture Friction vs. Thought Speed:** Slow app launches and folder decisions kill fleeting thoughts.
2. **Collector's Fallacy & High Re-Entry Cost:** Returning after a busy week feels like facing an overdue inbox.
3. **The "Write-Only" Graveyard:** Users dump notes and never retrieve them because passive keyword search fails when exact phrasing is forgotten.
4. **Passive Storage vs. Action:** Notes mentioning places, deadlines, or people sit dead in an app instead of triggering navigation, alarms, or messages.

**Core Solution Loop:**
`Instant Audio Capture (<400ms)` → `Deferred On-Device Transcription & Invisible Semantic Graph` → `Voice-First Hybrid Recall + 1-Tap Device Action Handoffs (Maps, Waze, .ics Alarms, WhatsApp)`.

---

## 2. Tech Stack & Environment

### Operating Constraint: $0 Infrastructure Cost
All compute, speech-to-text, embeddings, and storage must execute **100% client-side** or via the user's own free cloud quota (**Bring-Your-Own-Drive**).

### Current Prototype Stack (v2.1 Single-File MVP — `index.html`)
- **Language / Runtime:** HTML5, Vanilla JavaScript (ES2022+), CSS3. No build step.
- **Styling:** Tailwind CSS via CDN + Google Fonts (`Inter`, `JetBrains Mono`).
- **Audio Capture & Visualization:** `MediaRecorder` with `MediaRecorder.isTypeSupported` fallback order `audio/webm;codecs=opus` → `audio/webm` → `audio/mp4` → `audio/ogg;codecs=opus`; Web Audio `AnalyserNode` drives the orb pulse.
- **Tier 1 Speech-to-Text (live draft):** `SpeechRecognition` / `webkitSpeechRecognition`, one language per session, auto-restarted when Chrome ends a session so earlier text is kept.
- **Tier 2 Speech-to-Text (on-device):** Whisper via `@huggingface/transformers@4.3.2` (jsDelivr CDN) in a module Web Worker built from a Blob. Models `onnx-community/whisper-tiny|base|small` (default **base**), plus **Malaysian base (Mesolitica)**, `euqifar/malaysian-whisper-base-onnx` (Mesolitica's Malaysian Whisper base), and **Malaysian small (Mesolitica)**, `euqifar/malaysian-whisper-small-onnx` (`mesolitica/malaysian-whisper-small-v3`), both converted to ONNX on the owner's own Hugging Face repos; small gets a 3x watchdog. On Android small runs `q8` only: the fp32 option is disabled there ("too big for phone") because ~1.1 GB fp32 failed to load on a Pixel 10 Pro, and no fp32 fallback is tried. Load failures show the error reason in the notice. Small first tries Mesolitica's `transcribeprecise` task (token 51865, word-level timestamps, `return_timestamps: true`, token cap 36/s) because its plain `transcribe` with `<|ms|>` translates English phrases into Malay (its training data has post-translated Malay targets); `<|...|>` text is stripped, and an empty or failed run falls back to plain `transcribe`. The badge adds `exact` when it worked. Each Malaysian model always runs on the CPU (no q4 decoder for the GPU path). Two extra pickers show only for it: size (`echovault.malayPrecision`: `q8` default, falls back to `fp32` if missing; or `fp32`) and language (`echovault.malayLang`: `picker` follows the BM/EN picker, `auto` sends `'detect'`: transformers.js 4.3.2 has no Whisper language detection and silently uses English when no language is given, so the worker runs one decoder step on the first 30 s and picks Malay or English from the `<|ms|>` / `<|en|>` scores, falling back to Malay; the badge shows `auto:ms` or `auto:en`). Task is always `transcribe`, never `translate`. The status shows `Whisper ready (CPU q8|fp32)` and the note badge adds the size and `auto`. Its license wasn't stated on Mesolitica's model page. WebGPU (`fp32` encoder / `q4` decoder) when available, else WASM `q8`. **Android always uses WASM (CPU)** (`WHISPER_CPU_ONLY`): base on WebGPU locked up a whole Pixel 10 Pro (force restart) three times while tiny was fine; don't re-enable the GPU on Android without a phone test. Audio is decoded and resampled to 16 kHz mono `Float32Array` with `OfflineAudioContext`. Model downloads once from Hugging Face, then runs offline from browser cache. Speed guards (PR for the Upgrade Queued speed fix): output capped per 30 s window at ~12 tokens/s of audio (+32, max 440; generous for Malay), `no_repeat_ngram_size: 6`, a phrase of 2+ words repeated 3+ times (one word 4+) collapsed after decoding, leading/trailing silence trimmed (`trimSilence`), all-silent notes skipped in a batch (never on a single-card Transcribe) and marked `noSpeech` so they leave the queued count (tier stays `queued`, audio kept, card badge "no speech", placeholder text "[No speech found in this recording]"), one note decoded at a time (decoding the next note during transcription froze an Android phone, so don't reintroduce it), one memory reload per batch, a 0.5 s pause between notes, no screen wake lock (one froze a Pixel twice with base; don't reintroduce without a phone test), a per-note watchdog (60 s + 5 s per audio second, counted after model load) that restarts the worker and leaves the note queued, the button counts seconds while a note runs (`Whisper 2/4 · 35s`) so slow isn't mistaken for hung, and the status shows `Whisper ready (GPU|CPU)`. Multi-threaded WASM is left out: it needs cross-origin isolation headers GitHub Pages can't send.
- **Text-to-Speech:** `window.speechSynthesis`, using the selected speech language.
- **Local Persistence:** `IndexedDB` (`EchoVaultDB_v21`, store `memories`, indexes `createdAt`, `transcriptionTier`). Settings in `localStorage`: `echovault.speechLang`, `echovault.whisperModel`.
- **Graph Visualization:** HTML5 `<canvas>` spring-repulsion force-directed graph with hubs, pan, wheel zoom, drag and tap-to-recall.
- **Device App Handoffs (Zero-API):**
  - Navigation: `https://www.google.com/maps/search/?api=1&query=...` and `https://waze.com/ul?q=...&navigate=yes`.
  - Reminders: client-side RFC 5545 `.ics` with `VALARM` (`TRIGGER:-PT0M`), 30-minute event.
  - Messaging: `https://wa.me/?text=...`.

### Target Production PWA Stack (Next Milestones)
- **Build & App Shell:** Vite + TypeScript + Tailwind + `vite-plugin-pwa` (Service Worker + `manifest.json` with Android `share_target`).
- **Hosting:** Cloudflare Pages or GitHub Pages ($0/mo; HTTPS required for `getUserMedia`).
- **Semantic Embeddings & NLP:** `Xenova/all-MiniLM-L6-v2` (384-dim) in the AI worker + `compromise` for entity extraction.
- **Cloud Backup & Sync:** Google Identity Services client-side OAuth (`drive.file` scope) + Drive REST API v3 syncing `/EchoVault/brain_index.json` and `/EchoVault/audio/<id>.<ext>`.

---

## 3. Architecture

### Data Flow Pipeline (as implemented)
```text
[1. CAPTURE]
  Orb (Instant Draft)   -> MediaRecorder blob + Web Speech live draft      -> tier 'draft'
                           (Android: speech recognition only, no audio kept)
  Orb (Queue Offline)   -> MediaRecorder blob only                         -> tier 'queued'
  Draft with no speech  -> saved as                                         -> tier 'queued'
  Quick text box        -> typed text                                       -> tier 'text'
  On stop: commit { id, audioBlob, transcript, entities, warmth:1, syncState:'local' } to IndexedDB
           IMMEDIATELY, then show the "Verify & Launch Action" toast, then relink the graph (async).

[2. BACKGROUND MEMORY ENGINE]
  Upgrade Queued / per-card Transcribe -> Whisper worker -> tier 'upgraded', transcribedBy = model
                                        (draft text kept in draftTranscript)
                                        -> re-extract entities -> rebuild links
  Whisper fails on first run (offline) -> offer manual typed transcripts
  Links: Jaccard over transcript tokens + place:/contact:/topic: tokens, threshold >= 0.12, top 6
  Decay: effectiveWarmth = warmth * 0.97 ^ days since lastRecalledAt (or createdAt)

[3. RECALL & ACTION ROUTER]
  Ask (voice or text) -> hybrid score = phrase +2.5, token +1.0, entity +2.2/+1.1, + 1.4 x warmth
                      -> 1-hop neighbours added with a "1-Hop: <shared terms>" badge
  Notes drawer        -> Today (focus checklist) / Timeline (by capture day) / Agenda (by event time)
  Today               -> Today (timed today) + Carried over (last 7 days, no "overdue") + On your mind
                         (untimed, last 48h, top 3) + Done today; checkbox sets doneAt; rolls over at midnight
  Memory Web          -> Place / Contact / Topic hubs + memory nodes; tap a node to recall
  Any card action (play, read aloud, maps, .ics, WhatsApp, verify) -> warmth +0.18 (max 2.0)
```

### Entity Parser (English + Malay)
- **Times:** English (`tomorrow at 10am`, `next Tuesday`, `in 2 hours`, `Friday at 4pm`) and Malay (`esok`, `lusa`, `hari Rabu depan`, `pukul 3.30 petang`, `dalam 30 minit`, `minggu depan`). `normalizeMalayTime()` maps Malay to English before `parseNaturalTimeToDate()`.
- **Contacts:** a capitalised name after a trigger word (`call`, `meet`, `with`, `jumpa`, `dengan`, `telefon`, …), honorifics (`Encik`, `Puan`, `Dato`, …) stripped; plus `@mentions`.
- **Places:** after a preposition (`at`, `near`, `di`, `kat`, `dekat`, …), English venue suffixes (`Cafe`, `Station`, `Airport`, …) and Malay venue prefixes (`Jalan`, `Kedai Kopi`, `Masjid`, `Menara`, …).
- **Keywords:** up to 6 non-stopword tokens (English + Malay/Manglish stopword list).

### Target Production Folder Structure
When refactoring the single-file prototype into the Vite + TypeScript PWA:
```text
echovault/
├── AGENTS.md                     # This file (single source of truth)
├── GEMINI.md / CLAUDE.md         # Pointers to AGENTS.md
├── index.html
├── public/
│   ├── manifest.json             # PWA manifest (icons, standalone, share_target)
│   └── sw.js                     # Offline caching Service Worker
├── src/
│   ├── main.ts                   # Bootstrap & UI state orchestration
│   ├── styles.css
│   ├── db/indexedDb.ts           # IndexedDB wrapper (CRUD, audio blobs, warmth decay)
│   ├── audio/
│   │   ├── recorder.ts           # MediaRecorder + AnalyserNode pulse
│   │   └── speechDraft.ts        # Web Speech live draft (auto-restart) + TTS
│   ├── intelligence/
│   │   ├── entityParser.ts       # PLACE, TIME, CONTACT, KEYWORD (EN + MS)
│   │   ├── timeParser.ts         # normalizeMalayTime + parseNaturalTimeToDate
│   │   ├── memoryGraph.ts        # Linking, hybrid search, 1-hop expansion
│   │   └── ai.worker.ts          # Whisper (now) + MiniLM embeddings (next)
│   ├── handoffs/
│   │   ├── maps.ts               # Google Maps & Waze
│   │   ├── calendarIcs.ts        # RFC 5545 .ics + VALARM
│   │   └── share.ts              # WhatsApp & Web Share API
│   ├── sync/googleDrive.ts       # GIS OAuth (drive.file) + brain_index.json sync
│   └── ui/
│       ├── captureStage.ts       # Orb, live draft box, quick text
│       ├── actionToast.ts        # Inline-editable confidence toast
│       ├── recallDrawer.ts       # Search sheet & memory cards
│       ├── notesDrawer.ts        # Today + Timeline + Agenda
│       └── brainGraphCanvas.ts   # Force-directed hub graph
├── package.json
├── tsconfig.json
└── vite.config.ts
```

---

## 4. Core Rules & Constraints

### Architectural & Product Rules
1. **Zero Server / $0 Operating Cost:** Never introduce paid backend APIs, hosted vector databases, or servers requiring developer API keys. Model downloads from public CDNs / Hugging Face are allowed; audio and transcripts never leave the device.
2. **Non-Blocking Audio-First Capture:** Saving to IndexedDB must never wait on transcription, network requests, or embedding generation.
3. **"No-Wall" Home UI:** No list of past notes on the main screen. Keep it to the top bar, central orb and bottom "Ask" dock. Lists live in the Recall and Notes drawers.
4. **Confidence + Inline Edit Guardrail on Actions:** Always show detected Places and Times in editable inputs before launching Maps, Waze or `.ics`. Edits are saved back to the memory's entities.
5. **Graceful Decay (Rank, Never Delete):** Never silently delete memories or show "overdue" badges. Use `effectiveWarmth` for ranking only. Unfinished Today items "carry over" quietly; never shame the user.
6. **Bilingual by default:** Every parser, stopword list and transcription change must keep working for Malay, English and mixed sentences. Default speech language is `ms-MY` on Malaysian time zones.
7. **Strict Scope Privacy for Cloud Sync:** Use only `https://www.googleapis.com/auth/drive.file`.

### UI/UX & Styling Conventions
- **Theme ("Tactile Minimalist"):** OLED dark (`#0B0D10` canvas, `#151921` surface, `#232936` borders, `#F4F6F8` text).
- **Semantic Accents:**
  - `#FF5A36` Coral-Red: active recording only.
  - `#38BDF8` Cyan: recall/search states and Place hubs.
  - `#FBBF24` Amber: time/alarm actions, Contact hubs, queued/Whisper states.
  - `#A78BFA` Purple: Topic hubs and 1-hop badges.
  - `#34D399` Emerald: memory nodes and synced/ready indicators.
- **Don't centre animated elements with Tailwind `translate`:** `.drawer-enter` animates `transform`, which overrides `-translate-x-1/2`. Use `inset-x-* mx-auto` instead.
- **Secure context:** mic and Service Workers need `localhost` or `https://`. Do not test from `file://` or a plain-http LAN IP.
- **Android:** one microphone cannot feed both `MediaRecorder` and `SpeechRecognition`. Instant Draft on Android is speech-only (no audio blob); Queue mode records audio.

---

## 5. Current Status

### Done (in `index.html`)
- IndexedDB storage of audio blobs, transcripts, entities, links, warmth and sync state.
- Orb capture with reactive pulse, recording timer and live Web Speech draft that survives Chrome's session restarts and waits up to 1.5 s for the final words.
- Speech-language picker (`ms-MY`, `en-SG`, `en-IN`, `en-GB`, `en-US`), remembered.
- Instant Draft vs Queue Offline STT toggle; Android speech-only capture path.
- Quick text capture.
- English + Malay entity and time parsing.
- "Verify & Launch Action" toast: Maps, Waze, `.ics` alarm, WhatsApp, with edits persisted.
- Hybrid recall (keyword + entity + warmth + 1-hop), voice Ask, Read Aloud, Play/Stop audio (one clip at a time, stops when a drawer closes).
- Warmth decay and boost.
- Notes drawer: Timeline and Agenda.
- **Today** tab (PR #21): daily focus checklist with `doneAt` checkboxes (Today + Agenda), Notes badge count, midnight rollover, and a repeating 7:00 AM `.ics` reminder.
- Memory Web canvas graph with hubs, pan, wheel/button zoom and tap-to-recall.
- **Real on-device Whisper** (tiny/base/small picker) for Upgrade Queued and per-card Transcribe / Re-transcribe, with manual-typing fallback when the model cannot load.
- **Faster Upgrade Queued**: token cap + repeat block so silent/noisy notes can't loop, silence trimming and skipping, no per-note reload, a pause between notes, a stall watchdog, Whisper on CPU on Android, a seconds counter on the button, GPU/CPU shown in the status line.
- **Delete with Undo** (KI-10): ⋯ menu on every memory card → Delete; a 6 s Undo toast restores it exactly (audio included); links are rebuilt both ways.
- **Installable + one-tap record** (branch `feat/record-shortcut`): `manifest.webmanifest` (icons in `icons/`, standalone, theme `#0B0D10`) and a small `sw.js` (network-first for this folder's own files only; never touches Hugging Face/jsDelivr model files). Manifest `shortcuts` **Record note** (`index.html?record=draft`) and **Record for Whisper** (`index.html?record=queued`) show on a long-press of the installed icon and can be dragged onto the home screen. `?record` / `?record=1` / `#record` uses the current mode. On open the flag is removed from the URL (`history.replaceState`) so a reload doesn't record again; recording starts by itself only when `navigator.permissions` says the mic is `granted`, otherwise the orb gets a coral ring and a notice asks for one tap. A real resizable Android home-screen widget would need a native wrapper (TWA + `AppWidgetProvider`); not done.
- **Import + share-in of audio** (branch `feat/android-record-widget`): top-bar **Import** (file picker, `multiple`) and manifest `share_target` (`POST ./share-target`, field `audio`; `sw.js` parks files in the `echovault-shared` cache and redirects to `index.html?shared=1`, which imports them). Each file becomes a `queued` note with `importedFrom` / `importKey` (`name|size`, used to skip repeats), dated from an `EchoVault_YYYY-MM-DD_HH-MM-SS` file name or the file date. `.m4a` is stored as `audio/mp4`.
- **EchoVault for Android** (`android/`, same branch): all-in-one native app. The web app runs in a WebView from `https://appassets.androidplatform.net/` (bundled `assets/web/`), with `window.EchoVaultNative` bridging live draft (SpeechRecognizer), Read Aloud (TextToSpeech), `.ics` → Calendar, external links → apps, and the widget inbox. The 1×1 Record widget records with nothing opening (microphone foreground service) into the app's private `files/inbox/`; `pullNativeInbox()` adds new recordings as notes and runs Whisper. The ANDROID APP ADAPTER script in `index.html` only runs inside the app. See `android/README.md`. Notes with a time set a phone reminder by themselves (`syncPhoneReminder`, Android app only). Versions in `android/VERSION`, one pre-release per version (`echovault-app-v0.21`). v0.43 (same test branch, Rafff's yes 24 Dec): a note saved as audio with no signal in the app (Fast offline, or Accurate offline) asks Android to write it out once there's internet even with EchoVault closed (`askWriteOutLater` in `commitCapturedMemory` -> native `scheduleWriteOut` -> `WriteOutJob`, the Record icon's job), so its reminder is set without opening the app. Only with a Gemini key (or usable phone speech); with no key the note waits for the app as before. v0.42 (same test branch): on Rafff's Pixel 10 Pro the on-device recognizer doesn't offer Malay (Get Malay answered error 12), so the phone's speech can't write out Malay recordings there; Fast's live text (online recognizer) still works with no key. Settings now says that in plain words and hides the Get button when the phone's list has no Malay; it uses the phone's own tag for the language when its list has one (`phoneSpeechTags`). No online fallback for recordings: the default recognizer may ignore `EXTRA_AUDIO_SOURCE` and listen to the mic. A tap on Write it out or Download for offline use asks first (`window.confirm`) before downloading the phone's Whisper model; Accurate's hint says `waits for Gemini` when nothing else can write it out. v0.41 (same test branch): v0.40 hung a Pixel 10 Pro while changing Settings (switched to Accurate, tapped Get Malay for offline speech). Now: the language check and the download request each use one on-device recognizer at a time that is always destroyed (10 s timeout on the check; download through `ModelDownloadListener` on Android 14+), Get Malay is asked once per app start, phone speech is skipped while Settings says the language isn't saved (`phoneSpeechLangReady`), automatic write-outs in the app never start downloading or running a phone model that isn't saved (`auto` in `runWhisperOn`; the note waits, its own Write it out still runs it), and Fast's live text is back to one language (native `speechMix` off; the checkbox is for recordings only). Also in v0.41, on Rafff's decision (24 Dec): the Malaysian (Mesolitica) Whisper models are taken out of the app (options, size and language pickers, `isMalayWhisper` paths); a phone that had one picked goes back to Whisper base. The order is Gemini when a key is saved, else the phone's speech recognition, with Whisper tiny/base/small only when asked for (a note's Write it out) or already downloaded. His Hugging Face copies are untouched; the Tier 2 notes above about Mesolitica are history. v0.40 (same test branch): cleaner #topics for lowercase speech text. `TAG_FILLER` (filler and small words, kept apart from `STOPWORDS` so places and plans read as before), `stripParticle` (meetinglah -> meeting), a word said again a little differently next to itself is dropped ("aina ina nina", `nearWord`), and people named in other notes are found in lowercase text (`KNOWN_PEOPLE`, `rememberPeople` in `refreshMemoriesFromDb`); ENTITY_VERSION 7 re-reads old notes' tags. Test: `tests/tags.test.cjs`. v0.39 (test branch `test/phone-speech`, not on main yet): the phone's own speech recognition writes out recordings with no Gemini key (`PhoneSpeech.java`: Android 13+ on-device `SpeechRecognizer` with `EXTRA_AUDIO_SOURCE`; the recording is decoded with MediaCodec to 16 kHz mono PCM and fed through a pipe, segmented session; JS `phoneSpeechTranscribe`, `applyPhoneSpeechTranscript`, badge `phone speech ms+en`). Settings > Writes out recordings (`echovault_writer`): `auto` = Gemini when usable, else phone speech, else the phone's model; `phone-speech` = phone speech first, Gemini skipped (for comparing); `phone-model` = as before. Works with EchoVault closed too (`__evWork` says `left`, not `app`, when phone speech is wanted). "Follow Malay and English in one note" (`echovault_speech_mix`, `setSpeechMix`, `PhoneSpeech.addMix`): Android 14+ language detection + `EXTRA_ENABLE_LANGUAGE_SWITCH` between ms-MY and en-US, for recordings and Fast's live text; a recognizer that refuses it (error 12/13) is asked again with one language. `phoneSpeechCheck` / `phoneSpeechDownload` show whether Malay is on the phone and ask Android to download it. A phone that answers that it can't do the language (errors 11/12/13, `phoneSpeechRefused`) isn't asked again until the app restarts, and with EchoVault closed the page says `app`; the CI emulator (google_apis, API 35) answers that way. Test: `tests/phone-speech.test.cjs`. Not tried on a phone yet. v0.36: memory map rebuilt (`graphEngine`, `mapTouch`). Fixed colours and a shape + icon per kind (`MAP_KINDS`, `mapShape`: place = blue rounded square, person = amber circle, topic = purple hexagon, note = green page), never the wallpaper's; the legend uses the same shapes and hides a kind on tap. Touch as in a maps app: one finger pans from anywhere with a glide, pinch or two fingers up/down zooms around the fingers, double-tap and double-tap-slide; the canvas needs `touch-action: none`. It draws only while something moves, lays itself out before showing, remembers positions, always opens fitted to the screen and stays so until touched (`fitted`, v0.37), opens as it was left when a note opened from it is closed (`state.fromMap`, `backToMap`, v0.38), draws only note-to-mention lines (note-to-note links are for search only), and names are placed so they don't overlap. Test with real touches in Chrome: `tests/map.test.cjs`. v0.35: a day with no time can be picked by hand: "All day, no time yet" in `openTimeEditor` (an emptied time means the same) and an All day button in the No time yet list's time picker (`WeeklyReview.setTime`, `ReviewPick.ringAllDay`); both set `allDaySet`. A postponed plan gets a time only when one was said: "ke besok pagi" is all day (`exact` in `movedEvent`). v0.34: Record icon notes are written out with EchoVault closed. `RecorderService.writeOut` stays in the foreground (dataSync type) while `BackgroundWork` runs the same page with no window (`index.html?bg=1`, `IN_BACKGROUND`; or the app's own page when its window exists, never both: `handOver`) and polls `__evWork` (`busy` / `done` / `left` / `app`). Only Gemini is used there, never the phone's model. `left` (offline, or Gemini failed) goes to `WriteOutJob` (network job, 5 tries). `tellWritten` -> `noteWritten` puts the outcome in the saved note's notification. `NativeBridge` has a `context` always and a `window` only in the app. Test: `tests/background.test.cjs`. v0.33: changed plans. "Meeting malam ni postpone ke besok pagi" moves the note it is about (`findChange` from `readChange`; `saveWrittenNote` is where every note that just got its text is saved): one fit moves at once (`makeChange`, `mem.movedFrom` with what to put back, Undo in `openChangeResult`), several ask (`mem.changeAsk`, `openChangeQuestion`; away from the app a silent notification and "1 to confirm" in the Reminders window, `ChangeQuestions` / `ChangePopupActivity`), none is an ordinary note. The note that said it gets `mergedInto` and has no event of its own. `timeOff` = put off with no new time, `allDaySet` = moved to a whole day. Cancel / batal sets `doneAt`. `SlidePopupActivity` holds the slide over Reminders. Test: `tests/change.test.cjs`. v0.32: "sebelum"/"before" a day puts an all-day note on the day before (`saidBefore` in `noteEvent`, only when the note's day is the one named, so it's never moved twice; the chip says "(before …)"); clock times are unchanged. The phone's own parser reads calendar dates (`calendarDate`: "22 hari bulan", "22hb", "22 Dis", "Dec 22nd"), which only Gemini did. Test: `tests/before.test.cjs`. v0.31: with the morning brief on, all-day notes don't ring at 9:00 (`leftToBrief`; `syncAllDayReminders` moves them when the brief is switched); 1 or 2 days before still rings, and `mem.allDayRing` asks for the 9:00 ring on one note. v0.30: a day with no time is an all-day note (`noteEvent`, the one place that says when a note's event is; `geminiDayOnly`, `saysClock`, Gemini's `time_said`): first on its day, shown as All day, rings once at 9:00 that morning, until a time is set. "No time yet" slides up over the Reminders window (same task, both `singleTop`) and ✕, Back or a tap outside slides it down to Reminders, refilled (`ReviewPopupActivity.finish`). v0.29: a volume button stops the voice (`BriefService.volumeButtons`: media volume no longer what it was set to while talking), then the volume goes back to what it was before. v0.28: back-to-back notes. A recording owns its audio, words and recogniser (`state.take`, `closeTake`); `startRecording` ends the last one's wait for final words (`hurryStop`) and waits only until the mic is free (`state.stopping`), where a second Fast note within 1.5 s used to lose both. Notes that arrive while others are written out go next at once (end of `runWhisperOn`, `nativeInboxAgain`), not at the next app open. Test: `tests/back-to-back.test.cjs`. Weekly review's Try it now opens the floating list itself. The Reminders window ends with "No time yet · N", which opens all open notes with no time in the same list (`WeeklyReview.all`, `ReviewPopupActivity.EXTRA_ALL`). v0.27: weekly review (`WeeklyReview` alarm, Sunday 9 PM at first, off until turned on; `ReviewPick` choice and words; `ReviewPopupActivity` floating list): up to 3 open notes with no time, over 48 h old, least recently asked first, with Done (the `widgetDone` ticks), Set a time (scheduled natively at once, then `eventAt`) and Just keep it (`mem.keepOnly`: never asked again, also out of On your mind; ⋯ menu undoes it). Fed by `setReviewNotes` (`setReviewNote`), answers saved by `applyReviewAnswers`. Voice through `BriefService`, sharing Morning brief's notification category, language and volume. Test: `tests/ReviewPickTest.java`. v0.26: the Reminders icon's count hangs 3dp over the square's corner; the tile has no padding, which used to cut it off (a 1x1 cell on a Pixel 10 Pro is about 62dp wide). v0.25: with Do Not Disturb on, `AudioManager.getRingerMode()` says silent whatever the person set, so `MorningBrief.quietReason` reads `Settings.Global.MODE_RINGER` then; the log line carries the raw values. v0.24: the Reminders icon and its list's tick boxes are sky blue (`w_reminders` #0277BD, `w_tick`), fixed in light and dark like Record's green. v0.23: the morning brief's voice follows the category's Override Do Not Disturb switch (`quietReason`), and the log in Check phone reminders says why it stayed quiet; `BriefService.raiseVolume` turns the media volume up to a chosen least percent while talking and restores it (not with headphones or Bluetooth). v0.22: Reminders home-screen icon (`RemindersWidgetProvider`, badge = left today) that opens a floating list (`RemindersPopupActivity`, `ReminderBuckets`: Today / Tomorrow / In 2 days / Within 1 week / Within 1 month) with a tick box per note. Fed by `setWidgetNotes` from the `dbApi` writes and `refreshMemoriesFromDb`. Ticks wait in preferences (`widgetDone`), `applyWidgetDone()` saves them as `doneAt` at start and on resume, then `ackWidgetDone`; an alarm for a ticked note is skipped. A tap on a note opens Agenda there (`takeWidgetOpen`, `__evOpenFromWidget`). Tests: `tests/widget-notes.test.cjs`, `tests/ReminderBucketsTest.java`. Also in v0.22: morning brief (`MorningBrief` daily exact alarm, `BriefService` mediaPlayback foreground service with TextToSpeech, `BriefText` wording), settings through `briefSettings` / `setBrief` / `tryBrief`; spoken as one short rundown of hints (`noteHint`, field `say`: `eventTitle` from Gemini if its `eventTitleOf` still matches the transcript, else `shortenToHint`); hints are only spoken, never shown in place of the transcript. Test: `tests/BriefTextTest.java`. v0.21: Gemini default is gemini-3.5-flash-lite, fallback gemini-3.1-flash-lite (free tier 15 RPM / 500 RPD each; plain 3.5 Flash has no free quota); `geminiPace()` keeps Gemini calls to 14 in any 60 s. v0.20: in-app Fast recording works offline: before Fast's live text starts, `isOfflineNow()` (native `EchoVaultNative.isOnline()`, ACCESS_NETWORK_STATE) sends the note straight to audio capture (`state.audioOnlyCapture`, queued like the widget); if live text fails mid-note with `network` or `language-not-supported` (airplane mode gives the latter for ms-MY), `switchSpeechToAudio()` keeps recording as audio and saves any words already heard as their own note. Phone's model offline: `NetCache.java` (via `shouldInterceptRequest`) saves the transformers.js library, onnxruntime files (cdn.jsdelivr.net) and Hugging Face model files to files/netcache as they stream in (complete 200 GETs only, CORS `*`), and answers from there afterwards. Settings > `offlineModelBox` shows whether the chosen model is on the phone (`phoneModelReadyOffline()`: library saved + `echovault.offlineModels` list) and downloads it with progress (worker `load` message). Offline with no saved model, waiting notes stay queued with a notice (no manual-typing pop-up, no auto tries used) and Gemini takes them on the native `online` event (MainActivity network callback). Gemini Save and test on a 429 checks gemini-3.1-flash-lite. v0.19: widget layout is a FrameLayout; the mic shape stays centred in every state, and while recording the timer digits (`widget_timer`, same 54dp, centred) replace the mic inside the red square (`w_blank` image; `widget_icon_bg_recording` is the same 16dp rounded square in fixed `w_rec` red, white digits), so nothing moves; the tile background (`widget_bg_idle`) is transparent in every state, so only the square shows on the wallpaper; the set-up label sits at the tile's bottom. v0.18: the widget tile is back to the wallpaper colours (`w_container`, red `w_error_container` while recording); only the mic's rounded square is fixed EchoVault green `w_brand` with a white mic, matching the app's record button. v0.17: the in-app record button (`.orb-idle`) is the same fixed EchoVault green #148038 with a white mic and label, light and dark; red while recording unchanged. v0.16: the Record widget is just a bigger white mic (54dp rounded square, no "Record" label; the label shows only for the set-up state) on a fixed EchoVault green tile (`w_brand` #148038, same as `--ev-green` light; red `w_rec` while recording), the same in light and dark mode and never from the wallpaper. v0.15: a country on its own is never a place (`countryOnlyPlace`, checked inside `originOnlyPlace`, also for Gemini's places; ENTITY_VERSION 4 re-reads old notes), tested by `tests/places.test.cjs` in CI. The Saved card (`#actionToast`) is a Material bottom sheet that covers the tab bar fully over `#toastScrim` (✕, Back, backdrop tap or swipe down closes it); the Memories sheet and the undo snackbar sit above the tab bar (`--ev-tabbar-h`, `measureTabBar`); JS pop-ups carry `ev-modal` so their card scrolls inside instead of running off the screen. v0.14: a fixed 'on / OK' green (`--ev-green`, Tailwind `ev-green`, never from the wallpaper; the wallpaper's tertiary is `emerald`) for the Gemini button, the status dot, Saved ✓ and reminder pills; the Gemini button turns green when a key is saved, it's switched on and the phone is online (amber when offline), and refreshes on online/offline. The record button's hint says who writes the next note (`captureIdleText`: Fast · phone's live text, or Accurate · Gemini / phone's model), and Settings says Fast doesn't use Gemini (`#geminiModeNote`). While a note is written out, `showProgress()` puts who is writing it and for how long in the notice and under the record button (Gemini with the model and try from `geminiStage`, then the phone's model). Home-screen widgets are redrawn on app update/boot (`Reminders.onReceive`), at app start and on theme change (`RecordWidgetProvider.updateAll`). v0.13: fixes v0.12, where a stray apostrophe in the Agenda subtitle string was a syntax error that stopped the whole main script (no buttons, no styles from it); CI now runs `node --check` on every inline script before building. v0.12: the rest of the 6 Dec plan. (2) ⚙ Settings › Transcription starts with one Fast | Accurate choice (`#modeChoice`, saved as `echovault_capture_mode`; Fast = `captureMode` 'draft', live text; Accurate = 'queued', recording kept); waiting notes are written out by themselves (`scheduleAutoTranscribe`/`autoTranscribeWaiting`: after an Accurate recording, at start, on coming back and on going online; Gemini up to 10 at a time, the phone's model the 3 newest; `mem.autoTries` caps automatic tries at 4 online / 2 offline), and a just-recorded note's Saved card opens once it has text. (3) Memories is one screen: search results render in `#notesList` (`renderSearchResults`, live as you type, 🎙 voice and ✕ in the search box, a tab tap or Back clears it); `openRecallDrawer()` now just searches there and `#recallDrawer` is a hidden stub that only keeps old ids. (5) Lighter Saved card (`#actionToast`): note, 📍 place, ⏰ time, reminder line, one main button (`#toastMainBtn`: Add reminder when there's a time, else Navigate, else Done) and Navigate beside it when there are both; WhatsApp, calendar and 'Navigate with…' in its ⋯ menu; edits save on close. Memory cards: ▶ Play, Add reminder (time and no reminder yet), 🧭 Navigate; Read aloud, WhatsApp, calendar, Navigate with…, Edit place and time, Write it out again in ⋯; time chip and bell pills unchanged. `navigateTo()` asks Google Maps or Waze once and remembers (`echovault_nav_app`). Record widget: Material 3 (`res/values*/widget_colors.xml`, wallpaper colours on Android 12+ via `@android:color/system_*`, light/dark, root id `@android:id/background` for launcher corner rounding, mic on a primary-container rounded square that becomes an error-coloured circle while recording); behaviour unchanged. v0.11: Material 3 look. Colours are M3 roles in CSS variables (`--ev-*`, "R G B"; Tailwind `ev-*` names kept: bg=surface, surface=surface container, cyan=primary, purple=secondary, emerald=tertiary, coral=error), light and dark; in the Android app `applyTheme()` (head script, also `window.__evApplyTheme`, called by `MainActivity.onConfigurationChanged`) takes the wallpaper colours from `EchoVaultNative.themeColors()` (`ThemeColors.java`, Android 12+) and colours the system bars (`setSystemBars`). Record button is a rounded square that morphs to a circle while recording; M3 navigation bar with pill indicator; Roboto Flex; pill buttons; 12/16/28 px shapes; emphasized motion. Memory map canvas reads colours with `evHex()`. v0.10: one version badge by the title (`#appVersionTag`): the app's own version in the Android app, "v2.1" in a browser. Simpler layout (6 Dec plan, items 1, 4, 6): header is name, version, note count and ⚙; every setting (Gemini, phone model, languages, recording mode, reminder default + Check phone reminders, Export/Load notes, Import recordings, demo notes) lives in `#settingsSheet` with the same element ids; bottom tabs Capture | Memories (`#tabBar`, Memories = notes sheet with Today/Timeline/Agenda/Map and the one search box `#askSearchInput`); the Ask dock is gone; plain words replace Instant Draft, Upgrade Queued, Sync JSON, Hub-Clustered Memory Web and the monospace tags. Still to do from that plan: one Fast/Accurate transcription choice with automatic improving (2), Memories as one screen in place of the separate search sheet (3), lighter Saved card with one Navigate button and WhatsApp in a ⋯ menu (5). v0.9: reminders use `setAlarmClock` when exact alarms are allowed, log what happened (`Reminders.log`, shown in 🔔 › Check phone reminders with a 1-minute test), and get their own notification group; a note whose time came while it was being transcribed rings at once (`syncPhoneReminder({fresh})`, `mem.reminderRangLate`); a reminder whose time has just come isn't cancelled by a later sync; spoken numbers in time phrases become digits (`numberWordsToDigits`, `normalizeRelativeTime`: "lagi tiga minit", "dalam masa 3 minit", "15 minit lagi", "half an hour") and "in N minutes" counts from the recording time; Gemini prompt spells out Malay numbers; `openTimeEditor` (time chip, bell menu, ⋯ menu) replaces the hidden picker that the WebView closed before saving (`mem.timeEdited`). v0.8: the main 🔔 setting is only the default for new notes; each note keeps the lead it got when its reminder was first set (`mem.reminderLeadMin`, pinned in `syncPhoneReminder`); changing the setting pins existing notes to the old lead and re-times nothing. v0.7: reminder chip says how early ("1 hour before", or "at the time (2 days before had passed)"); tapping it opens `openReminderMenu` (main setting, a lead for this note only `mem.reminderLeadMin`, or off/on); changing the main setting re-saves and re-renders every note. v0.6: Gemini asks for minimal thinking (dropped if a model refuses it), 75 s per request then the next model, last attempt logged in localStorage `echovault_gemini_last` and shown with Copy in the Gemini panel. v0.5: Gemini failures show on the note (`mem.geminiError`), retries busy/format errors and moves to the next model on 404/429/5xx; "tomorrow" said 00:00-04:00 means that day; "from Malaysia" isn't a place (`originOnlyPlace`); tap the first time chip to pick the date (`pickEventTime`, `mem.eventAt`); loaded and existing notes re-read once (ENTITY_VERSION 3). v0.4: Gemini API transcription when online with the user's own key (header "Gemini" button, key in localStorage only; `geminiTranscribe`, `applyGeminiResult`: transcript + places + event time for the reminder), falling back to on-device Whisper/Mesolitica offline or on any Gemini error. Built by `.github/workflows/android-recorder.yml`.
- Places: `in` + capitalised name, and a list of well-known Malaysian places (`KNOWN_PLACES`, any case). `p.m.` reads as `pm`. Existing notes are read again once (`refreshEntitiesOnce`, `ENTITY_VERSION`).
- `+ Demo` seed data and `Sync JSON` export of `brain_index.json` (metadata only, no audio).

### Not Yet Implemented
- MiniLM embeddings: links still use token/entity Jaccard, not cosine similarity.
- Google Drive OAuth sync: `Sync JSON` only downloads a file and marks records `synced`.
- PWA packaging: manifest + service worker exist (see above), but no Vite bundle, no `share_target`, and Tailwind/fonts still load from CDNs (offline the page is unstyled).

---

## 6. Testing

The full feature guide and test plan (13 modules, steps, expected outcomes, known issues) is the Claude Doc **"EchoVault v2.1 — Feature Guide & Test Plan"**:
https://claude.ai/artifact/PPxT5GhFfYFgmCaubA5y3S

Quick start: `python3 -m http.server 8080` (or `npx serve .`) and open `http://localhost:8080`. Reset with DevTools → Application → Clear site data.

### Known issues (from the test plan)
Each is a GitHub issue labelled `P1`/`P2`/`P3`; close it with "Fixes #N" in the PR. A daily 7:40 AM MYT scheduled task reads open PRs and issues and sends Rafff a focus checklist, so keep labels accurate.

| ID | Issue | Where |
| --- | --- | --- |
| KI-1 (#7) | Venue regex is case-insensitive and also captures the word before the venue ("at Blue Bottle Coffee") → duplicate places and graph hubs | `extractEntities` → `venueRe` |
| KI-2 (#8) | Action toast (z-30) opens behind the Recall/Notes drawers (z-40) from card Maps / .ics / Verify buttons | `actionToast`, `buildMemoryCard` |
| KI-3 (#9) | Demo data never reaches the 0.12 link threshold → no 1-hop badges or dashed edges in the demo | `rebuildAllGraphLinks` |
| KI-4 (#10) | Times without am/pm or a Malay time word ("at 3") are not extracted | `timePatterns` |
| KI-5 (#11) | Graph hint says "Pinch to zoom" but pinch is not implemented. Fixed in v0.36 | canvas pointer handlers |
| KI-6 (#12) | Esc does not close the Notes drawer | global `keydown` handler |
| KI-7 (#13) | `.ics` file name uses the UTC date | `downloadIcsReminder` |
| KI-8 (#14) | Contacts need a trigger word ("kepada Farid" is missed) | `contactVerbsRe` |
| KI-9 (#15) | Search matches inside words ("ali" matches "quality") | `hybridSearchMemories` |
| KI-10 (#16) | No delete in the UI. Fixed: ⋯ → Delete with Undo | `deleteMemoryWithUndo`, `buildMemoryCard` |
| KI-11 (#22) | Toast centring (`-translate-x-1/2`) is cancelled by the `slideUp` animation's `transform`, so on phones the toast runs off the right edge. Fixed in PR #23 (with KI-2) | `#actionToast` classes, `.drawer-enter` |

---

## 7. Immediate Next Steps

1. **Fix KI-1 (#7) and KI-2 (#8)** (small, user-visible): make the venue prefix words case-sensitive or strip leading prepositions/verbs; raise the toast above the drawers or close the drawer before opening it.
2. **Scaffold the modular Vite + TypeScript PWA (#17)** following Section 3, preserving all current UI and behaviour; add `manifest.json` (with `share_target`) and a Service Worker so the app and cached Whisper model work fully offline.
3. **Add MiniLM embeddings (#18)** to the AI worker and blend cosine similarity (> 0.65) with entity links in `memoryGraph.ts`.
4. **Implement Google Drive BYOD sync (#19)** (`drive.file`): create `/EchoVault/` and `/EchoVault/audio/`, append/merge `brain_index.json` and audio files, and show per-note `syncState` badges (`local`, `syncing`, `synced`).
5. **Harden parsing (#20)** with `compromise` or a better date parser for relative times, while keeping the Malay rules.
