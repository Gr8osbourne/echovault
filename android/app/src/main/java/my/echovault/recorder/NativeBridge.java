package my.echovault.recorder;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CalendarContract;
import android.provider.MediaStore;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** The window.EchoVaultNative object the web app talks to. */
final class NativeBridge {
    private final Context context;
    private final MainActivity window; // null when the page runs with nothing on screen (BackgroundWork)
    private final WebView web;
    private final Handler main = new Handler(Looper.getMainLooper());

    // Speech recognition (live draft, voice Ask)
    private SpeechRecognizer recognizer;
    private int speechId = -1;
    private boolean speechEnded = true;
    // Live text: ask Android 14+ to follow Malay and English in one note, unless the recognizer refused it.
    private boolean speechMix = false;
    private boolean speechMixRefused = false;
    private boolean speechMixedNow = false;
    private String speechLang = "";

    // Recorded notes written out by the phone's own speech recognition (PhoneSpeech)
    private PhoneSpeech phoneSpeech;

    // Read aloud
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private Runnable pendingSpeak;

    NativeBridge(Context context, MainActivity window, WebView web) {
        this.context = context;
        this.window = window;
        this.web = web;
    }

    void shutdown() {
        main.post(() -> {
            if (recognizer != null) {
                recognizer.destroy();
                recognizer = null;
            }
            if (tts != null) {
                tts.shutdown();
                tts = null;
            }
        });
        if (phoneSpeech != null) phoneSpeech.shutdown();
    }

    private void js(String code) {
        main.post(() -> web.evaluateJavascript(code, null));
    }

    // ------------------------------------------------------------------ network

    /** True when the phone has a working internet connection (airplane mode or no signal = false). */
    @JavascriptInterface
    public boolean isOnline() {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            android.net.Network n = cm.getActiveNetwork();
            if (n == null) return false;
            android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            return caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException e) {
            return true; // unknown: let live text try, and fall back to audio if it fails
        }
    }

    /** The text on the clipboard, read only when the person taps Paste in the key setup. */
    @JavascriptInterface
    public String readClipboard() {
        try {
            android.content.ClipboardManager cm = context.getSystemService(android.content.ClipboardManager.class);
            if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) return "";
            CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(context);
            return t == null ? "" : t.toString();
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** {"low":bool,"availMB":n}: whether Android says memory is low, before running the phone's model. */
    @JavascriptInterface
    public String memoryInfo() {
        try {
            android.app.ActivityManager am = context.getSystemService(android.app.ActivityManager.class);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return new JSONObject().put("low", mi.lowMemory).put("availMB", mi.availMem / 1048576L).toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    /** A note saved in the app with no internet: written out by WriteOutJob once there is, app open or not. */
    @JavascriptInterface
    public boolean scheduleWriteOut() {
        Context app = context.getApplicationContext();
        WriteOutJob.reset(app);
        return WriteOutJob.schedule(app);
    }

    /** A widget note was written out while EchoVault wasn't on the screen: its notification says what came of it. */
    @JavascriptInterface
    public void noteWritten(String text, String outcome) {
        RecorderService.showWritten(context.getApplicationContext(), text, outcome);
    }

    /** True if this exact file (library, model file) is saved on the phone for offline use. */
    @JavascriptInterface
    public boolean netCacheHas(String url) {
        return url != null && NetCache.has(context, url);
    }

    /** Megabytes of library and model files saved on the phone. */
    @JavascriptInterface
    public int netCacheMB() {
        return (int) Math.round(NetCache.totalBytes(context) / 1048576.0);
    }

    // ------------------------------------------------------------------ phone's speech recognition for recordings

    private PhoneSpeech phoneSpeech() {
        if (phoneSpeech == null) phoneSpeech = new PhoneSpeech(context);
        return phoneSpeech;
    }

    private void phoneSpeechReply(int id, String json) {
        js("window.__evPhoneSpeechReply && window.__evPhoneSpeechReply(" + id + "," + JSONObject.quote(json) + ")");
    }

    /** JSON: available (Android 13+ with an on-device recognizer), sdk, mix (Android 14+). */
    @JavascriptInterface
    public String phoneSpeechInfo() {
        return phoneSpeech().info();
    }

    /** Which languages the phone's on-device speech has; answered through __evPhoneSpeechReply. */
    @JavascriptInterface
    public void phoneSpeechCheck(int id, String lang) {
        phoneSpeech().checkSupport(lang == null || lang.isEmpty() ? "ms-MY" : lang, (json) -> phoneSpeechReply(id, json));
    }

    /** Asks Android to download a language for the phone's on-device speech. */
    @JavascriptInterface
    public void phoneSpeechDownload(int id, String lang) {
        phoneSpeech().download(lang == null || lang.isEmpty() ? "ms-MY" : lang, (json) -> phoneSpeechReply(id, json));
    }

    /** Writes out one recording (base64 audio); answered through __evPhoneSpeechReply. */
    @JavascriptInterface
    public void phoneSpeechFile(int id, String base64, String lang, boolean mix) {
        phoneSpeech().transcribe(base64 == null ? "" : base64, lang == null || lang.isEmpty() ? "ms-MY" : lang, mix,
                (json) -> phoneSpeechReply(id, json));
    }

    /** Live text: follow Malay and English in one note (Android 14+). On by default. */
    @JavascriptInterface
    public void setSpeechMix(boolean on) {
        main.post(() -> speechMix = on);
    }

    // ------------------------------------------------------------------ speech

    @JavascriptInterface
    public void speechStart(int id, String lang, boolean interim) {
        main.post(() -> startListening(id, lang));
    }

    @JavascriptInterface
    public void speechStop(int id) {
        main.post(() -> {
            if (id == speechId && !speechEnded && recognizer != null) recognizer.stopListening();
        });
    }

    @JavascriptInterface
    public void speechAbort(int id) {
        main.post(() -> {
            if (id == speechId && !speechEnded) {
                if (recognizer != null) recognizer.cancel();
                endSpeech(id);
            }
        });
    }

    private void speechEvent(int id, String type, JSONObject payload) {
        js("window.__evSpeechEvent && window.__evSpeechEvent(" + id + "," + JSONObject.quote(type) + ","
                + (payload == null ? "{}" : payload.toString()) + ")");
    }

    private void endSpeech(int id) {
        if (id == speechId) speechEnded = true;
        speechEvent(id, "end", null);
    }

    private void speechError(int id, String error) {
        try {
            speechEvent(id, "error", new JSONObject().put("error", error));
        } catch (JSONException ignored) {
        }
        endSpeech(id);
    }

    private void startListening(int id, String lang) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            speechError(id, "service-not-allowed");
            return;
        }
        if (speechId != -1 && !speechEnded) {
            int old = speechId;
            if (recognizer != null) recognizer.cancel();
            endSpeech(old);
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context);
            recognizer.setRecognitionListener(new Listener());
        }
        speechId = id;
        speechEnded = false;
        speechLang = lang == null ? "" : lang;
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.getPackageName())
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L);
        if (lang != null && !lang.isEmpty()) {
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang);
        }
        speechMixedNow = speechMix && !speechMixRefused && android.os.Build.VERSION.SDK_INT >= 34;
        if (speechMixedNow) PhoneSpeech.addMix(intent);
        try {
            recognizer.startListening(intent);
        } catch (RuntimeException e) {
            speechError(id, "audio-capture");
        }
    }

    private final class Listener implements RecognitionListener {
        private void result(Bundle b, boolean isFinal) {
            if (speechEnded || b == null) return;
            ArrayList<String> texts = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            String text = texts != null && !texts.isEmpty() ? texts.get(0) : "";
            float[] scores = b.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES);
            try {
                JSONObject r = new JSONObject().put("t", text).put("f", isFinal)
                        .put("c", scores != null && scores.length > 0 ? scores[0] : 0);
                speechEvent(speechId, "result", new JSONObject().put("results", new JSONArray().put(r)));
            } catch (JSONException ignored) {
            }
        }

        @Override public void onReadyForSpeech(Bundle params) { if (!speechEnded) speechEvent(speechId, "start", null); }
        @Override public void onBeginningOfSpeech() { if (!speechEnded) speechEvent(speechId, "speechstart", null); }
        @Override public void onRmsChanged(float rmsdB) {}
        @Override public void onBufferReceived(byte[] buffer) {}
        @Override public void onEndOfSpeech() {}
        @Override public void onEvent(int eventType, Bundle params) {}
        @Override public void onPartialResults(Bundle partialResults) { result(partialResults, false); }

        @Override
        public void onResults(Bundle results) {
            if (speechEnded) return;
            result(results, true);
            endSpeech(speechId);
        }

        @Override
        public void onError(int error) {
            if (speechEnded) return;
            if ((error == 12 || error == 13) && speechMixedNow) {
                // This recognizer won't switch between Malay and English: listen again with one language.
                speechMixRefused = true;
                int id = speechId;
                String lang = speechLang;
                main.post(() -> {
                    if (id != speechId || speechEnded) return;
                    speechEnded = true; // the same take goes on: don't end it for the page
                    startListening(id, lang);
                });
                return;
            }
            String code;
            switch (error) {
                case SpeechRecognizer.ERROR_NO_MATCH:
                case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                    code = "no-speech"; break;
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                    code = "not-allowed"; break;
                case SpeechRecognizer.ERROR_NETWORK:
                case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                case SpeechRecognizer.ERROR_SERVER:
                    code = "network"; break;
                case SpeechRecognizer.ERROR_AUDIO:
                    code = "audio-capture"; break;
                case 12: // ERROR_LANGUAGE_NOT_SUPPORTED (API 31)
                case 13: // ERROR_LANGUAGE_UNAVAILABLE (API 31)
                    code = "language-not-supported"; break;
                default:
                    code = "aborted";
            }
            speechError(speechId, code);
        }
    }

    // ------------------------------------------------------------------ read aloud

    @JavascriptInterface
    public void ttsSpeak(String text, String lang, double rate) {
        main.post(() -> {
            Runnable speak = () -> {
                if (lang != null && !lang.isEmpty()) tts.setLanguage(Locale.forLanguageTag(lang));
                tts.setSpeechRate((float) Math.max(0.5, Math.min(2.0, rate)));
                String t = text == null ? "" : text;
                int max = TextToSpeech.getMaxSpeechInputLength();
                if (t.length() > max) t = t.substring(0, max);
                tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "ev" + System.nanoTime());
            };
            if (tts == null) {
                pendingSpeak = speak;
                tts = new TextToSpeech(context, status -> main.post(() -> {
                    ttsReady = status == TextToSpeech.SUCCESS;
                    if (!ttsReady) {
                        js("window.__evTtsEvent && window.__evTtsEvent('error')");
                        Toast.makeText(context, "Read aloud isn't available on this phone.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override public void onStart(String id) { js("window.__evTtsEvent && window.__evTtsEvent('start')"); }
                        @Override public void onDone(String id) { js("window.__evTtsEvent && window.__evTtsEvent('end')"); }
                        @Override public void onError(String id) { js("window.__evTtsEvent && window.__evTtsEvent('error')"); }
                    });
                    if (pendingSpeak != null) {
                        Runnable r = pendingSpeak;
                        pendingSpeak = null;
                        r.run();
                    }
                }));
            } else if (ttsReady) {
                speak.run();
            } else {
                pendingSpeak = speak;
            }
        });
    }

    @JavascriptInterface
    public void ttsStop() {
        main.post(() -> {
            pendingSpeak = null;
            if (tts != null && ttsReady) tts.stop();
        });
    }

    // ------------------------------------------------------------------ other apps

    @JavascriptInterface
    public void openExternal(String url) {
        if (window != null) main.post(() -> window.openExternal(url));
    }

    @JavascriptInterface
    public void pinWidget() {
        if (window != null) main.post(window::pinWidget);
    }

    /** Asks the launcher to add the Reminders widget. */
    @JavascriptInterface
    public void pinRemindersWidget() {
        if (window != null) main.post(window::pinRemindersWidget);
    }

    /** Notes with a time, for the Reminders widget: [{id, at, title, place}]. */
    @JavascriptInterface
    public void setWidgetNotes(String json) {
        RemindersWidgetProvider.save(context.getApplicationContext(), json);
    }

    /** The morning brief's settings: {on, minute (of the day), speak, lang: "ms" or "en", volume (least percent, 0 = as it is)}. */
    @JavascriptInterface
    public String briefSettings() {
        return MorningBrief.settings(context).toString();
    }

    @JavascriptInterface
    public void setBrief(boolean on, int minute, boolean speak, String lang, int volume) {
        MorningBrief.save(context.getApplicationContext(), on, minute, speak, lang, volume);
    }

    /** The weekly review's settings: {on, day (1 = Monday to 7 = Sunday), minute}. */
    @JavascriptInterface
    public String reviewSettings() {
        return WeeklyReview.settings(context).toString();
    }

    @JavascriptInterface
    public void setReview(boolean on, int day, int minute) {
        WeeklyReview.save(context.getApplicationContext(), on, day, minute);
    }

    /** Shows and reads the weekly review now; false when no note is without a time. */
    @JavascriptInterface
    public boolean tryReview() {
        if (!WeeklyReview.tryNow(context.getApplicationContext())) return false;
        // Open the floating list too: a notification alone is easy to miss while in the app.
        main.post(() -> context.startActivity(new Intent(context, ReviewPopupActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
        return true;
    }

    /** Notes with no time, for the weekly review: {lead, notes: [{id, created, title, say}]}. */
    @JavascriptInterface
    public void setReviewNotes(String json) {
        WeeklyReview.saveNotes(context.getApplicationContext(), json);
    }

    /** Answers given in the review's floating list: {id: {keep: true} or {at: when}}. */
    @JavascriptInterface
    public String reviewAnswers() {
        return WeeklyReview.answers(context).toString();
    }

    @JavascriptInterface
    public void ackReviewAnswers(String json) {
        WeeklyReview.ack(context.getApplicationContext(), json);
    }

    /** Changed plans where more than one note fits (see ChangeQuestions). */
    @JavascriptInterface
    public void setChangeQuestions(String json) {
        ChangeQuestions.save(context.getApplicationContext(), json);
    }

    /** A question came up while EchoVault isn't on the screen: a silent notification. */
    @JavascriptInterface
    public void notifyChangeQuestion() {
        ChangeQuestions.ask(context.getApplicationContext());
    }

    /** Answers given outside the app: {note id: the plan's id, or "none"}. */
    @JavascriptInterface
    public String changeAnswers() {
        return ChangeQuestions.answers(context).toString();
    }

    @JavascriptInterface
    public void ackChangeAnswers(String json) {
        ChangeQuestions.ack(context.getApplicationContext(), json);
    }

    @JavascriptInterface
    public boolean appVisible() {
        return MainActivity.visible;
    }

    /** Reads today's brief now, to hear how it sounds. */
    @JavascriptInterface
    public void tryBrief() {
        main.post(() -> {
            try {
                context.startForegroundService(BriefService.intent(context, BriefService.ACTION_READ));
            } catch (RuntimeException e) {
                Toast.makeText(context, "Couldn't read it aloud just now.", Toast.LENGTH_LONG).show();
            }
        });
    }

    /** Notes ticked in the floating Reminders list and not marked done yet: {id: when}. */
    @JavascriptInterface
    public String widgetDone() {
        return RemindersWidgetProvider.doneTicks(context).toString();
    }

    /** The page has saved these ticks ({id: when}). */
    @JavascriptInterface
    public void ackWidgetDone(String json) {
        RemindersWidgetProvider.ackDone(context.getApplicationContext(), json);
    }

    /** What a tap on the Reminders widget asked to open ("agenda" or a note id), once; "" if nothing. */
    @JavascriptInterface
    public String takeWidgetOpen() {
        return window == null ? "" : window.takeWidgetOpen();
    }

    /** A file the web app "downloads": an .ics opens Calendar's add-event screen; anything else goes to Downloads. */
    @JavascriptInterface
    public void saveFile(String name, String mime, String text) {
        main.post(() -> {
            String n = name == null ? "download" : name;
            if (n.toLowerCase(Locale.ROOT).endsWith(".ics") || (mime != null && mime.contains("calendar"))) {
                openCalendar(text == null ? "" : text);
            } else {
                saveToDownloads(n, mime, text == null ? "" : text);
            }
        });
    }

    private void openCalendar(String ics) {
        String summary = "", description = "", rrule = null;
        Long start = null, end = null;
        boolean inEvent = false;
        for (String raw : ics.split("\r?\n")) {
            String line = raw.trim();
            if (line.equals("BEGIN:VEVENT")) { inEvent = true; continue; }
            if (line.equals("END:VEVENT")) break;
            if (!inEvent || line.startsWith("BEGIN:VALARM")) { if (line.startsWith("BEGIN:VALARM")) inEvent = false; continue; }
            int colon = line.indexOf(':');
            if (colon < 0) continue;
            String key = line.substring(0, colon).split(";")[0];
            String val = line.substring(colon + 1);
            switch (key) {
                case "SUMMARY": summary = unescape(val); break;
                case "DESCRIPTION": description = unescape(val); break;
                case "DTSTART": start = parseIcsTime(val); break;
                case "DTEND": end = parseIcsTime(val); break;
                case "RRULE": rrule = val; break;
                default: break;
            }
        }
        Intent i = new Intent(Intent.ACTION_INSERT)
                .setData(CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, summary.isEmpty() ? "EchoVault Reminder" : summary)
                .putExtra(CalendarContract.Events.DESCRIPTION, description);
        if (start != null) i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.longValue());
        if (end != null) i.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end.longValue());
        if (rrule != null) i.putExtra(CalendarContract.Events.RRULE, rrule);
        try {
            context.startActivity(i);
        } catch (RuntimeException e) {
            Toast.makeText(context, "No calendar app found.", Toast.LENGTH_LONG).show();
        }
    }

    private static String unescape(String s) {
        return s.replace("\\n", "\n").replace("\\N", "\n").replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\");
    }

    private static Long parseIcsTime(String v) {
        try {
            if (v.endsWith("Z")) {
                SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US);
                f.setTimeZone(TimeZone.getTimeZone("UTC"));
                return f.parse(v).getTime();
            }
            if (v.length() == 8) {
                return new SimpleDateFormat("yyyyMMdd", Locale.US).parse(v).getTime();
            }
            return new SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).parse(v).getTime();
        } catch (ParseException | NullPointerException e) {
            return null;
        }
    }

    private void saveToDownloads(String name, String mime, String text) {
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime == null || mime.isEmpty() ? "application/octet-stream" : mime.split(";")[0]);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/EchoVault");
            Uri uri = context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IllegalStateException("no file");
            try (OutputStream out = context.getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IllegalStateException("can't write");
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
            Toast.makeText(context, "Saved to Download/EchoVault/" + name, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(context, "Couldn't save " + name + ": " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** The app's version name, such as "0.2", shown next to the EchoVault title. */
    @JavascriptInterface
    public String appVersion() {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    // ------------------------------------------------------------------ reminders

    @JavascriptInterface
    public void scheduleReminder(String id, double fireAt, String title, String body) {
        if (id == null || id.isEmpty()) return;
        Reminders.schedule(context, id, (long) fireAt, title == null ? "" : title, body == null ? "" : body);
    }

    @JavascriptInterface
    public void cancelReminder(String id) {
        if (id == null || id.isEmpty()) return;
        Reminders.cancel(context, id);
    }

    /** The phone's Material You colours and whether dark theme is on (JSON). */
    @JavascriptInterface
    public String themeColors() {
        return ThemeColors.get(context).toString();
    }

    /** Colours the strips behind the status and navigation bars to match the page. */
    @JavascriptInterface
    public void setSystemBars(String color, boolean lightBars) {
        if (window != null) main.post(() -> window.setSystemBars(color, lightBars));
    }

    /** Whether reminders can ring: exact alarms, notifications, the Reminders category, battery. */
    @JavascriptInterface
    public String reminderStatus() {
        return Reminders.status(context).toString();
    }

    /** "alarms", "notifications", "channel" or "app": opens that settings page. */
    @JavascriptInterface
    public void openReminderSettings(String what) {
        if (window != null) main.post(() -> Reminders.openSettings(window, what == null ? "app" : what));
    }

    /** A test notification after the given number of seconds, to check reminders ring. */
    @JavascriptInterface
    public void testReminder(int seconds) {
        long at = System.currentTimeMillis() + Math.max(5, seconds) * 1000L;
        Reminders.schedule(context, Reminders.TEST_ID, at, "EchoVault test reminder",
                "If you can see this, reminders work on this phone.");
    }

    // ------------------------------------------------------------------ widget inbox

    @JavascriptInterface
    public String inboxList() {
        JSONArray arr = new JSONArray();
        File[] files = LocalFiles.inboxDir(context).listFiles();
        if (files == null) return "[]";
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : files) {
            if (!f.isFile() || !f.getName().endsWith(".m4a") || f.length() == 0) continue;
            try {
                arr.put(new JSONObject().put("name", f.getName()).put("size", f.length()).put("lastModified", f.lastModified()));
            } catch (JSONException ignored) {
            }
        }
        return arr.toString();
    }

    @JavascriptInterface
    public void inboxDone(String name) {
        if (!LocalFiles.safeName(name)) return;
        File f = new File(LocalFiles.inboxDir(context), name);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    @SuppressWarnings("unused")
    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }
}
