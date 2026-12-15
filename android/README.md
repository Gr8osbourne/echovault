# EchoVault for Android (all-in-one app + Record widget)

One app that is EchoVault itself, plus a home-screen widget that records a note without opening anything.

- **The app** shows the EchoVault web app (`index.html`, `manifest.webmanifest` and `icons/` from the repo root,
  copied into `assets/web/` at build time) in a WebView served from `https://appassets.androidplatform.net/`.
  Its notes live in the app's own storage, separate from Chrome.
- **Native pieces** the WebView lacks are given to the page as `window.EchoVaultNative` (`NativeBridge`), and the
  ANDROID APP ADAPTER script at the top of `index.html` plugs them in:
  - live draft and voice Ask: `SpeechRecognition` → Android `SpeechRecognizer`
  - Read Aloud: `speechSynthesis` → Android `TextToSpeech`
  - reminders: the `.ics` download opens Calendar's add-event screen (one-off and daily focus)
  - Maps, Waze, WhatsApp and other links open in their own apps; other downloads go to `Download/EchoVault`
  - phone reminders: a note with a time gets a notification by itself (`Reminders`, AlarmManager, 15 min before a
    clock time, at the time for "in 10 minutes"); kept across restarts; the 🔔 chip turns it off. No calendar writes.
- **The widget** (`RecordWidgetProvider` + `RecorderService`, a microphone foreground service) records AAC `.m4a`
  into the app's private `files/inbox/`. When EchoVault is open or next opens, `pullNativeInbox()` adds each new
  recording as a note and runs Whisper on it. No import step.

Version: `android/VERSION` (shown next to the title, e.g. v0.4). Bump it for each test build.

Build: GitHub Actions (`.github/workflows/android-recorder.yml`) builds on every push to `feat/android-record-widget`
into its own pre-release `echovault-app-v<VERSION>` (`EchoVault-v<VERSION>.apk`), and also refreshes `recorder-test`
(`releases/download/recorder-test/EchoVaultRecorder.apk`, always the newest).
Locally: `gradle -p android assembleDebug` with an Android SDK.

## Gemini transcription (v0.4)

Tap **Gemini** in the header, paste a Gemini API key from https://aistudio.google.com/apikey and Save. The key is kept in the app's own storage on the phone only, never in the repo. When online, widget and queued notes are sent to Gemini (`gemini-3.5-flash` by default, `gemini-3.1-flash-lite` if that name isn't available), which returns the transcript, the places named and the main event's date and time (used for the phone reminder). With no signal, no key, the free daily limit used up, or a recording over about 14 MB, the on-device Whisper model (Mesolitica or regular) transcribes instead. On the free tier Google may use what is sent to improve its products.

## Signing key (from v0.4)

Android only installs an update signed with the same key as the installed app. Builds up to v0.3 each got a new random debug key, so none of them install over another. From v0.4 the workflow uses one fixed key: the `EV_KEYSTORE_B64` / `EV_KEYSTORE_PASS` repo secrets if set, otherwise a key kept in the Actions cache (refreshed by every build). `android/signing-cert.sha256` holds the certificate's SHA-256; a build whose key doesn't match fails instead of publishing an APK that won't install. The key is never committed. To move to a secret, export the cached key once and add it as `EV_KEYSTORE_B64`.

Moving notes between installs that can't update in place: **Sync JSON** in the old app saves `Download/EchoVault/brain_index.json`; **Load notes** in the new app reads it back (text, places, times, done marks; not the recordings).

Reminder timing: the header's 🔔 menu sets how early reminders fire (5, 10, 15, 30, 60 minutes, 1 or 2 days; 15 minutes by default). Changing it moves every upcoming reminder. "In 10 minutes" notes remind at that time; an early alert that's already past reminds at the event time.
