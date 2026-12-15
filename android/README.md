# EchoVault Recorder (Android widget)

A tiny native Android app whose home-screen widget records a note **without opening EchoVault**:
tap to start, tap again to stop. It runs as a microphone foreground service (a "Recording" notification
shows while it records, with a Stop button) and saves each note as AAC `.m4a` in
`Recordings/EchoVault/` (`Music/EchoVault/` on Android 10–11), named `EchoVault_YYYY-MM-DD_HH-MM-SS.m4a`.

Why native: a web page can only use the microphone while it is open on screen, so the PWA
shortcut has to open EchoVault first.

## Getting notes into EchoVault
- **Share:** the "Note saved" notification has **Send to EchoVault**; pick the installed EchoVault app
  (manifest `share_target` → `sw.js` → `index.html?shared=1`).
- **Import:** EchoVault's top-bar **Import** button takes any audio files; recorder files are dated from
  their file name, and files already imported (same name + size) are skipped.
Both make queued notes; **Upgrade Queued** transcribes them with Whisper.

## Build
No Android SDK is needed locally: `.github/workflows/android-recorder.yml` builds a debug APK on every push
to `feat/android-record-widget` and publishes it as the `recorder-test` pre-release
(`releases/download/recorder-test/EchoVaultRecorder.apk`). Locally: `gradle -p android assembleDebug`
(Gradle 8.11+, JDK 17, Android SDK 35).

Plain Java + framework APIs only (no AndroidX), minSdk 29, targetSdk 35.
- `RecorderService` – foreground service (`microphone` type), `MediaRecorder` straight into a pending MediaStore item.
- `RecordWidgetProvider` – 1×1 resizable widget; tap PendingIntents are `getForegroundService` for both start and stop
  (a widget tap may start a microphone foreground service from the background).
- `MainActivity` – asks for the mic (and notifications), pins the widget, plain Record button.
