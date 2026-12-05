# EchoVault (v2.1) — AI Agent Project Handoff (`GEMINI.md`)

---

## 1. Project Overview & Goal

### What We Are Building
**EchoVault** is a zero-cost, local-first, voice-first Personal Memory & Action Router Progressive Web App (PWA). It turns spontaneous spoken thoughts into active, automatically linked memories and one-tap device actions without requiring folders, tags, subscriptions, or paid backend servers.

### Target User
- Daily note-takers, mobile-first professionals, commuters, founders, and consultants who capture thoughts on the go.
- Users burned out by high-maintenance "second brain" tools (Notion, Obsidian, Evernote) who want instant capture without filing overhead or overdue-task guilt.

### Core Problem & Market Gap
Research across note-taking apps reveals high abandonment (~77% drop-off within 3 days on mobile; ~33% annual switching) caused by:
1. **Capture Friction vs. Thought Speed:** Slow app launches and folder decisions kill fleeting thoughts.
2. **Collector's Fallacy & High Re-Entry Cost:** Returning after a busy week feels like facing an overdue inbox.
3. **The "Write-Only" Graveyard:** Users dump notes and never retrieve them because passive keyword search fails when exact phrasing is forgotten.
4. **Passive Storage vs. Action:** Notes mentioning places, deadlines, or people sit dead in an app instead of triggering navigation, alarms, or messages.

**Core Solution Loop:**
`Instant Audio Capture (<400ms)` $\rightarrow$ `Background / Deferred Transcription & Invisible Semantic Graph` $\rightarrow$ `Voice-First Hybrid Recall + 1-Tap Device Action Handoffs (Maps, Waze, .ics Alarms, WhatsApp)`.

---

## 2. Tech Stack & Environment

### Operating Constraint: $0 Infrastructure Cost
All compute, speech-to-text, embeddings, and storage must execute **100% client-side** or via the user's own free cloud quota (**Bring-Your-Own-Drive**).

### Current Prototype Stack (v2.1 Single-File MVP)
- **Language / Runtime:** HTML5, Vanilla JavaScript (ES2022+), CSS3.
- **Styling:** Tailwind CSS (via CDN in prototype; migrate to local build in production PWA) + Google Fonts (`Inter` and `JetBrains Mono`).
- **Audio Capture & Visualization:** Browser `MediaRecorder` API (`audio/webm;codecs=opus` with iOS `audio/mp4` fallback) + Web Audio API `AnalyserNode` for real-time orb pulse visualization.
- **Speech-to-Text (Tier 1 Instant Draft):** Native Browser `SpeechRecognition` / `webkitSpeechRecognition` API.
- **Text-to-Speech (Hands-Free Recall):** Native Browser `window.speechSynthesis` API.
- **Local Persistence:** Browser `IndexedDB` (`EchoVaultDB_v21`, object store: `memories`).
- **Graph Visualization:** HTML5 `<canvas>` custom spring-repulsion force-directed network graph with pan, zoom, and tap-to-recall hit testing.
- **Device App Handoffs (Zero-API):**
  - Navigation: Google Maps Universal URL (`https://www.google.com/maps/search/?api=1&query=...`) & Waze Deep Link (`https://waze.com/ul?q=...&navigate=yes`).
  - Reminders/Alarms: Client-side RFC 5545 `.ics` file generator with `VALARM` (`TRIGGER:-PT0M`).
  - Messaging: WhatsApp pre-filled share URI (`https://wa.me/?text=...`).

### Target Production PWA Stack (Next Milestones)
- **Build & App Shell:** Vite + TypeScript + Tailwind CSS + `vite-plugin-pwa` (Service Worker + `manifest.json` including Android `share_target`).
- **Hosting:** Cloudflare Pages or GitHub Pages ($0/mo static hosting; HTTPS required for `getUserMedia`).
- **Tier 2 Delayed Speech-to-Text (Offline):** Web Worker running `@huggingface/transformers` (`Xenova/whisper-tiny` or `whisper-base` via WASM/WebGPU).
- **Semantic Embeddings & NLP:** Web Worker running `@huggingface/transformers` (`Xenova/all-MiniLM-L6-v2`, 384-dim vectors) + `compromise` for lightweight entity extraction.
- **Cloud Backup & Cross-Device Sync:** Google Identity Services (GIS) client-side OAuth (`drive.file` scope) + Google Drive REST API v3 syncing `/EchoVault/brain_index.json` and `/EchoVault/audio/<id>.webm`.

---

## 3. Architecture & Folder Structure

### Data Flow Pipeline
```text
[1. CAPTURE STAGE]
  Tap Orb -> getUserMedia() -> MediaRecorder (.webm blob) + Web Speech API (live draft)
  Stop Orb -> Immediately commit { id, audioBlob, transcript, entities, warmth } to IndexedDB
           -> Run regex/NLP entity extraction (PLACE, TIME, CONTACT, KEYWORDS)
           -> Show "Verify & Launch Action" toast if Place/Time/Contact detected

[2. BACKGROUND MEMORY ENGINE]
  Idle / Batch Trigger -> Upgrade queued audio via Web Worker (Whisper STT)
                       -> Compute embeddings & Jaccard/cosine similarity edges
                       -> Update links[] in IndexedDB (1-hop associative graph)
                       -> Apply time-based graceful warmth decay: warmth * (0.97 ^ ageDays)

[3. RECALL & ACTION ROUTER]
  Tap "Ask" -> Voice query -> Hybrid search (keyword + entity boost + warmth + 1-hop graph neighbors)
            -> Boost recalled memory warmth (+0.18) & update lastRecalledAt
            -> Render top ranked cards with Audio Playback, TTS Read-Aloud, and 1-Tap Action Pills
```

### Target Production Folder Structure
When refactoring the current single-file `index.html` prototype into the modular Vite + TypeScript PWA, organize as follows:
```text
echovault/
├── GEMINI.md                     # This project handoff & architectural guide
├── index.html                    # App entry point
├── public/
│   ├── manifest.json             # PWA manifest (icons, standalone mode, share_target)
│   └── sw.js                     # Offline caching Service Worker
├── src/
│   ├── main.ts                   # App bootstrap & UI state orchestration
│   ├── styles.css                # Tailwind directives & custom glow/scrollbar styles
│   ├── db/
│   │   └── indexedDb.ts          # IndexedDB wrapper (CRUD, audio blobs, warmth decay calc)
│   ├── audio/
│   │   ├── recorder.ts           # MediaRecorder + Web Audio AnalyserNode waveform loop
│   │   └── speechDraft.ts        # Tier 1 Web Speech API live stream + TTS playback
│   ├── intelligence/
│   │   ├── entityParser.ts       # PLACE, TIME, CONTACT, KEYWORD extractors
│   │   ├── memoryGraph.ts        # Edge linking, hybrid search, 1-hop neighbor expansion
│   │   └── ai.worker.ts          # Web Worker for Transformers.js Whisper + MiniLM embeddings
│   ├── handoffs/
│   │   ├── maps.ts               # Google Maps & Waze universal URL builders
│   │   ├── calendarIcs.ts        # RFC 5545 .ics + VALARM Blob generator
│   │   └── share.ts              # WhatsApp (wa.me) & Web Share API handoffs
│   ├── sync/
│   │   └── googleDrive.ts        # GIS OAuth (drive.file) + incremental brain_index.json sync
│   └── ui/
│       ├── captureStage.ts       # Main orb, live transcript box, quick text fallback
│       ├── actionToast.ts        # Inline-editable confidence guardrail toast
│       ├── recallDrawer.ts       # Voice search sheet & ranked memory cards
│       └── brainGraphCanvas.ts   # Interactive force-directed hub constellation (<canvas>)
├── package.json
├── tsconfig.json
└── vite.config.ts
```

---

## 4. Core Rules & Constraints

### Architectural & Product Rules
1. **Zero Server / $0 Operating Cost:** Never introduce paid backend APIs, hosted vector databases, or proprietary servers requiring developer API keys.
2. **Non-Blocking Audio-First Capture:** Saving a voice note to `IndexedDB` must never wait on transcription, network requests, or embedding generation.
3. **"No-Wall" Default Home UI:** Do not display a cluttered list of past notes on the main screen. Keep the launch canvas minimal: top status bar, central recording orb, and bottom "Ask" voice search dock.
4. **Confidence + Inline Edit Guardrail on Actions:** Speech recognition mishears proper nouns and times. Always render detected Places and Times inside editable inputs on the post-capture toast before triggering Google Maps, Waze, or `.ics` downloads.
5. **Graceful Decay (Rank, Never Delete):** Never silently delete old memories or show red "overdue" badges. Use `effectiveWarmth` to prioritize active context in search rankings while keeping all raw audio/transcripts retrievable.
6. **Strict Scope Privacy for Cloud Sync:** Use only Google Drive's `https://www.googleapis.com/auth/drive.file` scope so EchoVault only accesses the `/EchoVault/` folder it creates.

### UI/UX & Styling Conventions
- **Theme ("Tactile Minimalist"):** OLED-friendly dark mode default (`#0B0D10` canvas, `#151921` surface cards, `#232936` 1px borders, `#F4F6F8` primary text).
- **Semantic Accents:**
  - `#FF5A36` (Coral-Red): Strictly reserved for active voice recording states.
  - `#38BDF8` (Electric Cyan): Voice recall, search states, and Place hub nodes.
  - `#FBBF24` (Amber): Time/Alarm actions and Contact hub nodes.
  - `#A78BFA` (Purple): Topic hub nodes and 1-hop graph badges.
  - `#34D399` (Emerald): Individual memory spoke nodes and synced status indicators.
- **Browser Security Context:** Microphone (`navigator.mediaDevices.getUserMedia`) and Service Workers require `localhost` or `https://`. Avoid `file://` testing assumptions.
- **Cross-Browser Audio Compatibility:** Check `MediaRecorder.isTypeSupported` to gracefully fall back from `audio/webm;codecs=opus` (Chrome/Android) to `audio/mp4` (iOS Safari).

---

## 5. Current Status

### Completed Work
- **Product Discovery & PRD (v1.0 $\rightarrow$ v2.1):** Validated retention gaps, consolidated micro-SaaS mechanics (Graceful Decay, Invisible Note Janitor, Action Router), and finalized the EchoVault v2.1 specification.
- **Runnable Single-File Prototype (`index.html` — v2.1):**
  - Full `IndexedDB` storage layer (`EchoVaultDB_v21`) persisting audio blobs, transcripts, entities, graph links, sync states, and warmth scores.
  - Live microphone recording with Web Audio API reactive pulse ring + real-time Web Speech API draft stream + desktop text input fallback.
  - Two-tier capture toggle (instant draft hint + queued deferred transcription state).
  - Regex/heuristic entity parser extracting `places`, `times`, `contacts`, and `keywords`.
  - Post-capture **"Verify & Launch Action"** toast with inline editing for Maps/Waze links, RFC 5545 `.ics` alarm downloads, and WhatsApp sharing.
  - Hybrid search engine with keyword/entity boosting, warmth weighting, 1-hop graph neighbor expansion, and `speechSynthesis` read-aloud.
  - Interactive HTML5 `<canvas>` **Hub-Clustered Memory Web** featuring spring-repulsion physics, color-coded entity hubs (Places, Contacts, Topics) with radial memory spokes, pan/zoom controls, and tap-to-recall filtering.
  - Seed demo dataset (`+ Demo`) and local JSON snapshot export (`Sync JSON`).

### Work in Progress / Not Yet Implemented
- **Real Offline Whisper & Embeddings Worker:** Currently, "Upgrade Queued" uses a simulated `prompt()` dialog, and graph edges rely on token/entity Jaccard similarity rather than true neural embeddings.
- **Live Google Drive OAuth Sync:** Currently, `Sync JSON` downloads a local `brain_index.json` file; real Google Identity Services OAuth + Drive REST API v3 upload/merge is not yet wired up.
- **PWA Packaging:** `manifest.json` (with Android `share_target`) and offline `ServiceWorker` are not yet separated into a deployable Vite bundle.

---

## 6. Immediate Next Steps

1. **Scaffold Modular Vite + TypeScript PWA Project:**
   - Split the current single-file `index.html` v2.1 prototype into the modular `src/` architecture defined in Section 3 while preserving 100% of existing UI styling and functionality.
   - Add `public/manifest.json` (including `share_target` for receiving shared links/locations on Android) and a Service Worker for offline cold-starts under 400ms.
2. **Implement Real Delayed Offline AI Worker (`src/intelligence/ai.worker.ts`):**
   - Integrate `@huggingface/transformers` inside a dedicated Web Worker.
   - Resample queued `IndexedDB` audio blobs to 16kHz mono `Float32Array` via `AudioContext` and run `Xenova/whisper-tiny` (or `whisper-base`) during browser idle time to replace draft transcripts.
   - Generate 384-dim embeddings using `Xenova/all-MiniLM-L6-v2` and upgrade `memoryGraph.ts` to compute true cosine similarity (`> 0.65` threshold) alongside entity links.
3. **Implement Google Drive BYOD Sync (`src/sync/googleDrive.ts`):**
   - Integrate Google Identity Services (GIS) client-side OAuth requesting `https://www.googleapis.com/auth/drive.file`.
   - Auto-create `/EchoVault/` and `/EchoVault/audio/` folders in the user's Drive.
   - Implement conflict-free append/merge sync between local `IndexedDB` and remote `brain_index.json` + `.webm`/`.mp4` audio files, updating per-note `syncState` badges (`local`, `syncing`, `synced`).
4. **Harden Cross-Platform Audio & Entity Parsing:**
   - Add `MediaRecorder.isTypeSupported` detection for iOS Safari (`audio/mp4`) vs. Chromium (`audio/webm;codecs=opus`).
   - Enhance `entityParser.ts` with `compromise` NLP (or refined natural-language date parsing) to handle relative times (e.g., *"next Tuesday at 3pm"*, *"in 2 hours"*) more accurately in `.ics` exports.