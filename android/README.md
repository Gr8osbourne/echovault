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
- **The Reminders icon** (v0.22, `RemindersWidgetProvider`, 1×1) shows how many reminders are left today. A tap opens a
  floating list over the home screen (`RemindersPopupActivity`): Today, Tomorrow, In 2 days, Within 1 week (days 3 to 7),
  Within 1 month (after that, up to the same date next month), each note in one group by its event's time
  (`ReminderBuckets`). Tap outside, Back or ✕ closes it. Done notes and notes with the reminder off are left out. The page
  sends the list on every note change (`setWidgetNotes`); it's kept in the app's private preferences. Ticking a note
  stops its notification at once and waits on the phone (`widgetDone`) until EchoVault next opens, which marks the note
  done. Tap a note to open it in Agenda. Add the icon from ⚙ Settings › Reminders.
- **The morning brief** (v0.22, `MorningBrief` + `BriefService` + `BriefText`, off until turned on in ⚙ Settings › Morning
  brief): once a day at the picked time (7:30 AM at first) a notification lists today's reminders in full and the phone's own
  voice gives a short rundown in Malay or English: how many, the first with its time, then a few-word hint for up to three
  more. Hints are Gemini's event title when the note has one, else made on the phone (`noteHint`). Stop button. No Malay voice: Indonesian, else English. On silent, vibrate, Do Not
  Disturb (unless the Morning brief category overrides it, v0.23), in a call or while recording, only the notification shows (with Read aloud). With nothing today it doesn't speak.
  Free and offline. While it talks the media volume goes up to at least 70% (v0.23, changeable), then back; not with
  headphones or Bluetooth. A press of a volume button stops it talking (v0.29).
- **The weekly review** (v0.27, `WeeklyReview` + `ReviewPopupActivity` + `ReviewPick`, off until turned on in ⚙ Settings ›
  Weekly review, Sunday 9 PM at first): brings back up to three notes with no time, the longest waiting first, by
  notification and voice (the morning brief's voice settings and notification category). Its floating list asks Done, Set a
  time or Just keep it. Notes from the last 48 hours aren't included; an unanswered one goes to the back of the queue;
  nothing waiting means no notification. A time set there rings even if EchoVault isn't opened first. All notes with
  no time are also one tap away any day: the Reminders icon's window ends with "No time yet" (v0.28).

Version: `android/VERSION` (shown next to the title, e.g. v0.4). Bump it for each test build.

Build: GitHub Actions (`.github/workflows/android-recorder.yml`) builds on every push to `feat/android-record-widget`
into its own pre-release `echovault-app-v<VERSION>` (`EchoVault-v<VERSION>.apk`), and also refreshes `recorder-test`
(`releases/download/recorder-test/EchoVaultRecorder.apk`, always the newest).
Locally: `gradle -p android assembleDebug` with an Android SDK.

## Gemini transcription (v0.4)

Tap **Gemini** in the header, paste a Gemini API key from https://aistudio.google.com/apikey and Save. The key is kept in the app's own storage on the phone only, never in the repo. When online, widget and queued notes are sent to Gemini (`gemini-3.5-flash` by default, `gemini-3.1-flash-lite` if that name isn't available), which returns the transcript, the places named and the main event's date and time (used for the phone reminder). With no signal, no key, the free daily limit used up, or a recording over about 14 MB, the on-device Whisper model (Mesolitica or regular) transcribes instead. On the free tier Google may use what is sent to improve its products.

## The phone's own speech recognition (v0.39, test build)

With no Gemini key, recordings (Record icon, Accurate mode) are written out by Android's own on-device speech recognition, the one behind Google's keyboard mic: no key, no download in EchoVault, free. Needs Android 13 or newer with an on-device recognizer (`PhoneSpeech.java`). ⚙ Settings › Writes out recordings picks Gemini first (default when a key is saved), the phone's speech only (to compare), or the old order (Gemini, then the model on this phone). "Follow Malay and English in one note" asks Android 14+ to switch between Malay and English inside a note; it's used for Fast's live text too. Offline it needs the language saved on the phone: Settings shows whether Malay is there and has a button that asks Android to download it. With EchoVault closed and no signal, notes still wait for the signal or the app (as before).

## Signing key (from v0.4)

Android only installs an update signed with the same key as the installed app. Builds up to v0.3 each got a new random debug key, so none of them install over another. From v0.4 the workflow uses one fixed key: the `EV_KEYSTORE_B64` / `EV_KEYSTORE_PASS` repo secrets if set, otherwise a key kept in the Actions cache (refreshed by every build). `android/signing-cert.sha256` holds the certificate's SHA-256; a build whose key doesn't match fails instead of publishing an APK that won't install. The key is never committed. To move to a secret, export the cached key once and add it as `EV_KEYSTORE_B64`.

Moving notes between installs that can't update in place: **Sync JSON** in the old app saves `Download/EchoVault/brain_index.json`; **Load notes** in the new app reads it back (text, places, times, done marks; not the recordings).

Reminder timing: the header's 🔔 menu sets how early reminders fire for new notes (5, 10, 15, 30, 60 minutes, 1 or 2 days; 15 minutes by default); each note keeps its own, changed from its 🔔 chip. "In 10 minutes", "lagi 10 minit", "dalam masa tiga minit" and "15 minit lagi" remind at that time, counted from when the note was recorded. If that time comes while the note is still being transcribed, the reminder rings as soon as it's done. To change a note's time, tap its ⏰ chip, its 🔔 chip › Change date and time, or ⋯ › Set date and time: pick "In 5 min" and the like, or a date and time.

Checking reminders: header 🔔 menu › Check phone reminders (or a note's 🔔 › Check phone reminders) shows whether notifications, the Reminders category and "Alarms and reminders" are on, with buttons to the right settings page, a "test reminder in 1 minute" button and a log of recent reminders (set, went off, shown, or why not). With "Alarms and reminders" allowed, reminders are set as alarm clocks, which the phone never delays.

## Notes with a day but no time

"Isnin depan buat FA" belongs to the whole of that day until you set a time. It comes first on its day,
shown as **All day**. With the morning brief on, the brief is its alert and it doesn't ring; with it off, it
rings once at 9:00 that morning ("1 day before" and "2 days before" count back
from then; shorter leads don't apply). The morning brief reads it after the notes that have a time. Set a
time from the note's ⏰ chip and it becomes an ordinary reminder. The other way round, tick **All day, no time yet**
there, or tap All day in the time picker under No time yet.

"Sebelum 22 hari bulan" or "before Friday" goes on the day before, the last day to do it. A clock time ("sebelum pukul 5") stays on its day.

## Changed plans

"Meeting malam ni postpone ke besok pagi" moves the meeting you already noted instead of adding another
(also tangguh, anjak, tukar ke, reschedule; cancel and batal take it off the list). One note that fits moves at
once, with Undo on the note. When more than one fits equally, EchoVault asks: in the app right away, otherwise
with a silent notification and "1 to confirm" on top of the Reminders window. With no new time said, the plan
goes to No time yet. Nothing is ever deleted: what you said stays in Timeline.

## The Record icon with EchoVault closed

When a recording ends, the note is written out with Gemini and its reminder is set straight away, with nothing on
screen: the recorder runs the app's own page in the background (`BackgroundWork`), then stops. The "Note saved"
notification then says what came of it ("Reminder set: Fri, 18 Dec, 9:00"). With no internet, Android starts it
again once there is (`WriteOutJob`). Without a Gemini key, notes wait for the app, as the phone's own model is too
heavy to run that way.
