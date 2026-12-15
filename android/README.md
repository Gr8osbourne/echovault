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

Version: `android/VERSION` (shown next to the title as v0.3). Bump it for each test build.

Build: GitHub Actions (`.github/workflows/android-recorder.yml`) builds on every push to `feat/android-record-widget`
into its own pre-release `echovault-app-v<VERSION>` (`EchoVault-v<VERSION>.apk`), and also refreshes `recorder-test`
(`releases/download/recorder-test/EchoVaultRecorder.apk`, always the newest).
Locally: `gradle -p android assembleDebug` with an Android SDK.
