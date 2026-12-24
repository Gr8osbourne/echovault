package my.echovault.recorder;

import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.ModelDownloadListener;
import android.speech.RecognitionListener;
import android.speech.RecognitionSupport;
import android.speech.RecognitionSupportCallback;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The phone's own speech recognition (the one behind Google's keyboard mic) writing out a note
 * that was already recorded, with no key and nothing sent to EchoVault's servers (it has none).
 *
 * Needs Android 13 (API 33) for a recognizer that reads audio from a file instead of the mic
 * (EXTRA_AUDIO_SOURCE), and an on-device recognizer. The recording (AAC .m4a from the Record icon,
 * webm/opus from the app) is decoded here to 16 kHz mono 16-bit PCM and fed through a pipe.
 * "Mix" asks Android 14+ to switch between Malay and English inside one note.
 */
final class PhoneSpeech {
    private static final String TAG = "EchoVaultSpeech";
    static final int RATE = 16000;
    private static final String[] MIX_LANGS = {"ms-MY", "en-US"};

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private boolean busy = false;
    // One language check and one download request at a time, each with its own recognizer that is
    // always destroyed, so tapping around in Settings can't pile up connections to the phone's
    // speech service.
    private SpeechRecognizer checker;
    private SpeechRecognizer downloader;

    PhoneSpeech(Context context) {
        this.context = context;
    }

    static boolean available(Context c) {
        return Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c);
    }

    String info() {
        try {
            return new JSONObject()
                    .put("available", available(context))
                    .put("sdk", Build.VERSION.SDK_INT)
                    .put("mix", Build.VERSION.SDK_INT >= 34)
                    .put("anyRecognizer", SpeechRecognizer.isRecognitionAvailable(context))
                    .toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    void shutdown() {
        main.post(() -> {
            if (recognizer != null) {
                recognizer.destroy();
                recognizer = null;
            }
            for (SpeechRecognizer r : new SpeechRecognizer[]{checker, downloader}) {
                if (r != null) try { r.destroy(); } catch (RuntimeException ignored) {}
            }
            checker = null;
            downloader = null;
            busy = false;
        });
    }

    private Intent baseIntent(String lang) {
        return new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.getPackageName());
    }

    /** Asks Android 14+ to follow Malay and English inside one recording. */
    static void addMix(Intent intent) {
        if (Build.VERSION.SDK_INT < 34) return;
        ArrayList<String> langs = new ArrayList<>(List.of(MIX_LANGS));
        intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true);
        intent.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, langs);
        intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED);
        intent.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, langs);
    }

    // ------------------------------------------------------------------ language packs

    /** Which languages the on-device recognizer has on the phone now, as JSON, to done. */
    void checkSupport(String lang, Consumer<String> done) {
        main.post(() -> {
            if (!available(context)) {
                done.accept("{\"available\":false}");
                return;
            }
            if (checker != null) {
                done.accept("{\"available\":true,\"error\":-3}"); // one check is already running
                return;
            }
            SpeechRecognizer r = SpeechRecognizer.createOnDeviceSpeechRecognizer(context);
            checker = r;
            boolean[] answered = {false};
            Consumer<String> answer = (json) -> main.post(() -> {
                if (answered[0]) return;
                answered[0] = true;
                if (checker == r) checker = null;
                try { r.destroy(); } catch (RuntimeException ignored) {}
                done.accept(json);
            });
            // A speech service that never answers: give up after 10 s.
            main.postDelayed(() -> answer.accept("{\"available\":true,\"error\":-2}"), 10000);
            try {
                r.checkRecognitionSupport(baseIntent(lang), context.getMainExecutor(), new RecognitionSupportCallback() {
                    @Override
                    public void onSupportResult(RecognitionSupport s) {
                        try {
                            answer.accept(new JSONObject()
                                    .put("available", true)
                                    .put("installed", new JSONArray(s.getInstalledOnDeviceLanguages()))
                                    .put("pending", new JSONArray(s.getPendingOnDeviceLanguages()))
                                    .put("supported", new JSONArray(s.getSupportedOnDeviceLanguages()))
                                    .put("online", new JSONArray(s.getOnlineLanguages()))
                                    .toString());
                        } catch (JSONException e) {
                            answer.accept("{\"available\":true}");
                        }
                    }

                    @Override
                    public void onError(int error) {
                        answer.accept("{\"available\":true,\"error\":" + error + "}");
                    }
                });
            } catch (RuntimeException e) {
                answer.accept("{\"available\":true,\"error\":-1}");
            }
        });
    }

    /**
     * Asks Android once to download the language for offline speech (it shows its own notice).
     * done gets {"state":"done|scheduled|started|busy|error|unavailable","code":n}.
     */
    void download(String lang, Consumer<String> done) {
        main.post(() -> {
            if (!available(context)) {
                done.accept("{\"state\":\"unavailable\"}");
                return;
            }
            if (downloader != null) {
                done.accept("{\"state\":\"busy\"}");
                return;
            }
            SpeechRecognizer r = SpeechRecognizer.createOnDeviceSpeechRecognizer(context);
            downloader = r;
            boolean[] answered = {false};
            Consumer<String> answer = (json) -> main.post(() -> {
                if (answered[0]) return;
                answered[0] = true;
                if (downloader == r) downloader = null;
                try { r.destroy(); } catch (RuntimeException ignored) {}
                done.accept(json);
            });
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    r.triggerModelDownload(baseIntent(lang), context.getMainExecutor(), new ModelDownloadListener() {
                        @Override public void onProgress(int completedPercent) {}
                        @Override public void onSuccess() { answer.accept("{\"state\":\"done\"}"); }
                        @Override public void onScheduled() { answer.accept("{\"state\":\"scheduled\"}"); }
                        @Override public void onError(int error) { answer.accept("{\"state\":\"error\",\"code\":" + error + "}"); }
                    });
                    // The download goes on in the phone's speech service; stop listening after 2 minutes.
                    main.postDelayed(() -> answer.accept("{\"state\":\"started\"}"), 120000);
                } else {
                    r.triggerModelDownload(baseIntent(lang));
                    main.postDelayed(() -> answer.accept("{\"state\":\"started\"}"), 5000);
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "download", e);
                answer.accept("{\"state\":\"error\",\"code\":-1}");
            }
        });
    }

    // ------------------------------------------------------------------ write out a recording

    /**
     * Writes out one recording. done gets JSON: {"ok":true,"text":...,"mixed":bool} or
     * {"ok":false,"error":"no-speech|language-not-supported|busy|decode|unavailable|..."}.
     */
    void transcribe(String base64, String lang, boolean mix, Consumer<String> done) {
        if (!available(context)) {
            done.accept(fail("unavailable"));
            return;
        }
        new Thread(() -> {
            byte[] pcm;
            File tmp = new File(context.getCacheDir(), "phone-speech-" + System.nanoTime());
            try {
                try (OutputStream out = new FileOutputStream(tmp)) {
                    out.write(Base64.decode(base64, Base64.DEFAULT));
                }
                pcm = decodeToPcm16k(tmp.getAbsolutePath());
            } catch (Exception e) {
                Log.w(TAG, "decode", e);
                done.accept(fail("decode"));
                return;
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
            if (pcm.length < RATE / 5) { // under 0.1 s
                done.accept(fail("no-speech"));
                return;
            }
            main.post(() -> run(pcm, lang, mix && Build.VERSION.SDK_INT >= 34, done));
        }, "EchoVaultSpeechDecode").start();
    }

    private static String fail(String error) {
        try {
            return new JSONObject().put("ok", false).put("error", error).toString();
        } catch (JSONException e) {
            return "{\"ok\":false}";
        }
    }

    private void run(byte[] pcm, String lang, boolean mix, Consumer<String> done) {
        if (busy) {
            done.accept(fail("busy"));
            return;
        }
        busy = true;
        if (recognizer != null) recognizer.destroy();
        recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context);

        ParcelFileDescriptor[] pipe;
        try {
            pipe = ParcelFileDescriptor.createPipe();
        } catch (Exception e) {
            busy = false;
            done.accept(fail("audio"));
            return;
        }
        ParcelFileDescriptor readEnd = pipe[0];
        ParcelFileDescriptor writeEnd = pipe[1];

        StringBuilder text = new StringBuilder();
        boolean[] finished = {false};
        long audioMs = pcm.length * 1000L / (RATE * 2L);
        Runnable[] watchdog = new Runnable[1];

        Consumer<String> finish = (json) -> {
            if (finished[0]) return;
            finished[0] = true;
            main.removeCallbacks(watchdog[0]);
            busy = false;
            try { readEnd.close(); } catch (Exception ignored) {}
            if (recognizer != null) {
                recognizer.destroy();
                recognizer = null;
            }
            done.accept(json);
        };
        Runnable succeed = () -> {
            String t = text.toString().trim();
            if (t.isEmpty()) {
                finish.accept(fail("no-speech"));
                return;
            }
            try {
                finish.accept(new JSONObject().put("ok", true).put("text", t).put("mixed", mix)
                        .put("lang", lang).toString());
            } catch (JSONException e) {
                finish.accept(fail("aborted"));
            }
        };
        // A recognizer that never answers: give it the note's length twice over plus a minute.
        watchdog[0] = () -> {
            if (recognizer != null) recognizer.cancel();
            if (text.length() > 0) succeed.run();
            else finish.accept(fail("timeout"));
        };
        main.postDelayed(watchdog[0], 60000 + audioMs * 2);

        recognizer.setRecognitionListener(new RecognitionListener() {
            private void add(Bundle b) {
                if (b == null) return;
                ArrayList<String> texts = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (texts != null && !texts.isEmpty() && texts.get(0) != null && !texts.get(0).trim().isEmpty()) {
                    if (text.length() > 0) text.append(' ');
                    text.append(texts.get(0).trim());
                }
            }

            @Override public void onReadyForSpeech(Bundle params) {}
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onEvent(int eventType, Bundle params) {}
            @Override public void onPartialResults(Bundle partialResults) {}
            @Override public void onSegmentResults(Bundle segmentResults) { add(segmentResults); }
            @Override public void onEndOfSegmentedSession() { succeed.run(); }

            @Override
            public void onResults(Bundle results) {
                add(results);
                succeed.run();
            }

            @Override
            public void onError(int error) {
                if (finished[0]) return;
                Log.i(TAG, "error " + error + (mix ? " (mixed)" : ""));
                boolean language = error == 12 || error == 13; // LANGUAGE_NOT_SUPPORTED / UNAVAILABLE
                if (language && mix && text.length() == 0) {
                    // Some recognizers refuse the Malay + English switch: try once with one language.
                    finished[0] = true;
                    main.removeCallbacks(watchdog[0]);
                    busy = false;
                    try { readEnd.close(); } catch (Exception ignored) {}
                    run(pcm, lang, false, done);
                    return;
                }
                if (text.length() > 0 && (error == SpeechRecognizer.ERROR_NO_MATCH
                        || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                    succeed.run();
                    return;
                }
                String code;
                switch (error) {
                    case SpeechRecognizer.ERROR_NO_MATCH:
                    case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                        code = "no-speech"; break;
                    case 11: // ERROR_CANNOT_CHECK_SUPPORT: the recognizer can't do this here
                    case 12:
                    case 13:
                        code = "language-not-supported"; break;
                    case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                        code = "busy"; break;
                    case SpeechRecognizer.ERROR_AUDIO:
                        code = "audio"; break;
                    case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                        code = "not-allowed"; break;
                    default:
                        code = "error-" + error;
                }
                if (text.length() > 0) succeed.run();
                else finish.accept(fail(code));
            }
        });

        Intent intent = baseIntent(lang)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readEnd)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE)
                .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE);
        if (mix) addMix(intent);

        new Thread(() -> {
            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(writeEnd)) {
                int chunk = RATE * 2 / 10; // 100 ms
                for (int i = 0; i < pcm.length; i += chunk) {
                    out.write(pcm, i, Math.min(chunk, pcm.length - i));
                }
            } catch (Exception e) {
                // The recognizer stopped reading (cancelled, or done early): nothing more to send.
                Log.i(TAG, "pipe closed: " + e.getMessage());
            }
        }, "EchoVaultSpeechFeed").start();

        try {
            recognizer.startListening(intent);
        } catch (RuntimeException e) {
            Log.w(TAG, "start", e);
            finish.accept(fail("start"));
        }
    }

    // ------------------------------------------------------------------ decoding

    /** Any audio Android can decode (m4a/AAC, webm/opus, ogg, mp3, wav) to 16 kHz mono 16-bit PCM. */
    static byte[] decodeToPcm16k(String path) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            ex.setDataSource(path);
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    fmt = f;
                    break;
                }
            }
            if (track < 0) throw new IllegalStateException("no audio track");
            ex.selectTrack(track);
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();

            int rate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
            ShortList mono = new ShortList();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            int idle = 0;
            while (!outputDone) {
                if (!inputDone) {
                    int in = codec.dequeueInputBuffer(10000);
                    if (in >= 0) {
                        ByteBuffer buf = codec.getInputBuffer(in);
                        int n = buf == null ? -1 : ex.readSampleData(buf, 0);
                        if (n < 0) {
                            codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(in, 0, n, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int out = codec.dequeueOutputBuffer(info, 10000);
                if (out >= 0) {
                    idle = 0;
                    ByteBuffer buf = codec.getOutputBuffer(out);
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset);
                        buf.limit(info.offset + info.size);
                        java.nio.ShortBuffer sb = buf.order(ByteOrder.nativeOrder()).asShortBuffer();
                        int frames = sb.remaining() / Math.max(1, channels);
                        for (int f = 0; f < frames; f++) {
                            int sum = 0;
                            for (int c = 0; c < channels; c++) sum += sb.get(f * channels + c);
                            mono.add((short) (sum / Math.max(1, channels)));
                        }
                    }
                    codec.releaseOutputBuffer(out, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                } else if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                } else if (inputDone && ++idle > 300) {
                    break; // a decoder that never flags the end: about 3 s with nothing more
                }
            }
            return resampleTo16k(mono, rate);
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Exception ignored) {}
                codec.release();
            }
            ex.release();
        }
    }

    private static byte[] resampleTo16k(ShortList in, int rate) {
        int n = in.size;
        int outN = rate == RATE ? n : (int) ((long) n * RATE / Math.max(1, rate));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(outN * 2);
        double step = (double) rate / RATE;
        for (int i = 0; i < outN; i++) {
            double pos = i * step;
            int a = (int) pos;
            double frac = pos - a;
            int s0 = in.get(Math.min(a, n - 1));
            int s1 = in.get(Math.min(a + 1, n - 1));
            int s = (int) Math.round(s0 + (s1 - s0) * frac);
            bytes.write(s & 0xff);
            bytes.write((s >> 8) & 0xff);
        }
        return bytes.toByteArray();
    }

    private static final class ShortList {
        short[] data = new short[16000 * 30];
        int size = 0;

        void add(short v) {
            if (size == data.length) data = java.util.Arrays.copyOf(data, data.length * 2);
            data[size++] = v;
        }

        int get(int i) {
            return i < 0 || size == 0 ? 0 : data[i];
        }
    }
}
