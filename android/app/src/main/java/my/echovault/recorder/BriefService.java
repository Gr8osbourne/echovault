package my.echovault.recorder;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.time.ZoneId;
import java.util.Locale;

/** Reads the morning brief or the weekly review aloud with the phone's own voice, then leaves the notification behind. */
public class BriefService extends Service {
    static final String ACTION_READ = "my.echovault.recorder.action.BRIEF_READ";
    static final String ACTION_READ_REVIEW = "my.echovault.recorder.action.REVIEW_READ";
    static final String ACTION_STOP = "my.echovault.recorder.action.BRIEF_STOP";
    private static final long MAX_MS = 2 * 60_000L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AudioAttributes sound = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    private TextToSpeech tts;
    private AudioFocusRequest focus;
    private boolean reading = false;
    private boolean review = false; // the weekly review, else the morning brief
    private int volumeBefore = -1; // -1: not raised
    private int volumeRaised = -1;
    private int volumeTalking = -1; // what it should be while talking; anything else is a volume button
    private boolean hushed = false;

    /** A press of either volume button while it talks means "be quiet". */
    private final BroadcastReceiver volumeButtons = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            AudioManager audio = getSystemService(AudioManager.class);
            if (!reading || volumeTalking < 0 || audio == null) return;
            if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == volumeTalking) return; // our own change, or another sound's
            hushed = true;
            Reminders.log(BriefService.this, (review ? "weekly review" : "morning brief") + ": stopped with a volume button");
            finish();
        }
    };
    private boolean listeningForButtons = false;

    static Intent intent(Context context, String action) {
        return new Intent(context, BriefService.class).setAction(action);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (!ACTION_READ.equals(action) && !ACTION_READ_REVIEW.equals(action)) {
            finish();
            return START_NOT_STICKY;
        }
        if (!reading) review = ACTION_READ_REVIEW.equals(action); // the one being read finishes first
        try {
            startForeground(notifyId(), notification(true), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } catch (RuntimeException e) {
            Reminders.log(this, "morning brief: couldn't start reading (" + e.getClass().getSimpleName() + ")");
            finish();
            return START_NOT_STICKY;
        }
        if (reading) return START_NOT_STICKY;
        reading = true;
        main.postDelayed(this::finish, MAX_MS); // never stuck if the voice doesn't answer
        tts = new TextToSpeech(this, status -> main.post(() -> {
            if (!reading) return;
            if (status == TextToSpeech.SUCCESS) read();
            else {
                Reminders.log(this, "morning brief: no text-to-speech voice on this phone");
                finish();
            }
        }));
        return START_NOT_STICKY;
    }

    private int notifyId() {
        return review ? WeeklyReview.NOTIFY_ID : MorningBrief.NOTIFY_ID;
    }

    private Notification notification(boolean talking) {
        return review ? WeeklyReview.notification(this, talking) : MorningBrief.notification(this, talking);
    }

    private void read() {
        boolean malay = MorningBrief.malay(this);
        // No Malay voice: Indonesian reads Malay well. Neither: say it in English.
        if (malay && !use("ms-MY") && !use("id-ID")) malay = false;
        if (!malay && !use("en-GB")) use("en-US");
        tts.setAudioAttributes(sound);
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {}
            @Override public void onDone(String id) { if ("brief".equals(id)) main.post(BriefService.this::finish); }
            @Override public void onError(String id) { main.post(BriefService.this::finish); }
        });
        AudioManager audio = getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(sound)
                .setOnAudioFocusChangeListener(change -> { if (change < 0) finish(); }, main) // a call, for example
                .build();
        if (audio == null || audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            finish();
            return;
        }
        int before = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        raiseVolume(audio);
        listenForButtons(audio, before);
        String text = review ? WeeklyReview.spoken(this, malay)
                : BriefText.spoken(MorningBrief.today(this), System.currentTimeMillis(), malay, ZoneId.systemDefault());
        tts.playSilentUtterance(1200, TextToSpeech.QUEUE_FLUSH, "pause"); // let the notification sound finish
        if (tts.speak(text, TextToSpeech.QUEUE_ADD, null, "brief") != TextToSpeech.SUCCESS) finish();
    }

    private void listenForButtons(AudioManager audio, int before) {
        if (audio.isVolumeFixed()) return;
        if (volumeBefore < 0) volumeBefore = before; // not raised: a button press still goes back to this
        volumeTalking = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        IntentFilter changed = new IntentFilter("android.media.VOLUME_CHANGED_ACTION"); // only the phone sends it
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(volumeButtons, changed, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(volumeButtons, changed);
        listeningForButtons = true;
    }

    /** Loud enough to hear across a room, but never into someone's ears. */
    private void raiseVolume(AudioManager audio) {
        int percent = MorningBrief.volume(this);
        if (percent == 0 || audio.isVolumeFixed() || headphonesOn(audio)) return;
        int now = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        int want = BriefText.volumeFor(now, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), percent);
        if (want <= now) return;
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, want, 0);
            volumeBefore = now;
            volumeRaised = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        } catch (SecurityException e) {
            Reminders.log(this, "morning brief: the phone didn't let it raise the volume");
        }
    }

    /** Back to how it was before it talked, also after a volume button stopped it. */
    private void restoreVolume(AudioManager audio) {
        if (volumeBefore < 0) return;
        try {
            if (audio != null && (hushed || audio.getStreamVolume(AudioManager.STREAM_MUSIC) == volumeRaised)) {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, volumeBefore, 0);
            }
        } catch (SecurityException ignored) {
        }
        volumeBefore = -1;
        volumeTalking = -1;
        hushed = false;
    }

    private static boolean headphonesOn(AudioManager audio) {
        for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            switch (d.getType()) {
                case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
                case AudioDeviceInfo.TYPE_USB_HEADSET:
                case AudioDeviceInfo.TYPE_HEARING_AID:
                case 26: // TYPE_BLE_HEADSET, Android 12+
                    return true;
                default:
            }
        }
        return false;
    }

    private boolean use(String tag) {
        int r = tts.setLanguage(Locale.forLanguageTag(tag));
        return r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
    }

    /** Stops reading; the notification stays, now without Stop. */
    private void finish() {
        main.removeCallbacksAndMessages(null);
        if (listeningForButtons) {
            listeningForButtons = false;
            unregisterReceiver(volumeButtons);
        }
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
        AudioManager audio = getSystemService(AudioManager.class);
        restoreVolume(audio); // before music that was paused carries on
        if (focus != null && audio != null) audio.abandonAudioFocusRequest(focus);
        focus = null;
        if (reading) {
            reading = false;
            stopForeground(STOP_FOREGROUND_DETACH);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.notify(notifyId(), notification(false));
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (reading || tts != null) finish();
        super.onDestroy();
    }
}
