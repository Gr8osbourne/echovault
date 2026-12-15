package my.echovault.recorder;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Records one note at a time in the background. Started by the home-screen widget (or the app),
 * it runs as a microphone foreground service so it keeps recording with nothing on screen.
 * Each note is saved as an .m4a (AAC) file in the app's private inbox; the EchoVault screen in
 * this app picks it up as a note and transcribes it with Whisper.
 */
public class RecorderService extends Service {
    private static final String TAG = "EchoVaultRecorder";

    public static final String ACTION_START = "my.echovault.recorder.action.START";
    public static final String ACTION_STOP = "my.echovault.recorder.action.STOP";

    private static final String CHANNEL_RECORDING = "recording";
    private static final String CHANNEL_SAVED = "saved";
    private static final int NOTIFY_RECORDING = 1;
    private static final int NOTIFY_SAVED = 2;

    /** True while a recording runs in this process. A dead process means not recording. */
    private static volatile boolean sRecording = false;
    /** SystemClock.elapsedRealtime() when the current recording started (for the widget timer). */
    private static volatile long sStartedElapsed = 0L;

    private static Runnable sOnSaved;

    private MediaRecorder recorder;
    private File partialFile;
    private File outputFile;
    private long startedWall;

    /** The open EchoVault screen listens so a new note shows up straight away. */
    public static void setOnSavedListener(Runnable r) {
        sOnSaved = r;
    }

    public static boolean isRecording() {
        return sRecording;
    }

    public static long startedElapsed() {
        return sStartedElapsed;
    }

    public static Intent intent(Context context, String action) {
        return new Intent(context, RecorderService.class).setAction(action);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;

        // Every start comes through startForegroundService (widget, notification, app), so go
        // foreground straight away, even when this start only stops the recording.
        boolean foreground = goForeground();

        if (ACTION_START.equals(action)) {
            if (!sRecording) {
                if (!foreground || !startRecording()) {
                    finish();
                }
            }
        } else {
            // ACTION_STOP, or a restart with no intent: save whatever is running and stop.
            if (sRecording) {
                stopRecordingAndSave();
            }
            finish();
        }
        RecordWidgetProvider.updateAll(this);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (sRecording) {
            stopRecordingAndSave();
        }
        sRecording = false;
        RecordWidgetProvider.updateAll(this);
        super.onDestroy();
    }

    private void finish() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (RuntimeException ignored) {
        }
        stopSelf();
    }

    private boolean goForeground() {
        createChannels(this);
        Notification n = buildRecordingNotification();
        try {
            startForeground(NOTIFY_RECORDING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            return true;
        } catch (RuntimeException e) {
            // Mic permission missing, or Android refused a background microphone start.
            Log.w(TAG, "startForeground refused", e);
            toast("EchoVault couldn't use the microphone. Open the app to allow it.");
            return false;
        }
    }

    private boolean startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("Open EchoVault and allow the microphone first.");
            return false;
        }
        startedWall = System.currentTimeMillis();
        String name = "EchoVault_" + new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date(startedWall)) + ".m4a";
        File dir = LocalFiles.inboxDir(this);
        outputFile = new File(dir, name);
        partialFile = new File(dir, "." + name + ".partial");
        try {
            // Voice-call input first: it adds the automatic gain and noise suppression that Chrome
            // uses for EchoVault's own recordings, so quiet or distant words stay loud enough for
            // Whisper. Plain microphone input if the phone refuses it.
            try {
                startRecorder(MediaRecorder.AudioSource.VOICE_COMMUNICATION);
            } catch (Exception first) {
                Log.w(TAG, "Voice-call input refused, using the plain microphone", first);
                releaseRecorder();
                //noinspection ResultOfMethodCallIgnored
                partialFile.delete();
                startRecorder(MediaRecorder.AudioSource.MIC);
            }
        } catch (Exception e) {
            Log.e(TAG, "Couldn't start recording", e);
            releaseRecorder();
            deleteOutput();
            toast("Couldn't start recording: " + e.getMessage());
            return false;
        }
        sStartedElapsed = SystemClock.elapsedRealtime();
        sRecording = true;
        // Refresh the notification so its timer starts now.
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(NOTIFY_RECORDING, buildRecordingNotification());
        return true;
    }

    private void startRecorder(int source) throws Exception {
        recorder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? new MediaRecorder(this) : new MediaRecorder();
        recorder.setAudioSource(source);
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
        recorder.setAudioChannels(1);
        recorder.setAudioSamplingRate(44100);
        recorder.setAudioEncodingBitRate(96000);
        recorder.setOutputFile(partialFile.getAbsolutePath());
        recorder.prepare();
        recorder.start();
    }

    private void stopRecordingAndSave() {
        sRecording = false;
        boolean ok = true;
        if (recorder != null) {
            try {
                recorder.stop();
            } catch (RuntimeException e) {
                // Thrown when nothing usable was recorded (a tap straight after starting).
                ok = false;
            }
        }
        releaseRecorder();
        if (!ok) {
            deleteOutput();
            toast("Too short, not saved.");
            return;
        }
        if (partialFile != null && outputFile != null) {
            if (partialFile.length() > 0 && partialFile.renameTo(outputFile)) {
                long secs = Math.max(1, (System.currentTimeMillis() - startedWall) / 1000);
                postSavedNotification(secs);
                Runnable r = sOnSaved;
                if (r != null) new Handler(Looper.getMainLooper()).post(r);
            } else {
                deleteOutput();
                toast("Couldn't save the recording.");
            }
        }
        partialFile = null;
        outputFile = null;
    }

    private void releaseRecorder() {
        if (recorder != null) {
            try {
                recorder.release();
            } catch (RuntimeException ignored) {
            }
            recorder = null;
        }
    }

    private void deleteOutput() {
        if (partialFile != null) {
            //noinspection ResultOfMethodCallIgnored
            partialFile.delete();
            partialFile = null;
        }
    }

    static void createChannels(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel rec = new NotificationChannel(CHANNEL_RECORDING, "Recording", NotificationManager.IMPORTANCE_LOW);
        rec.setDescription("Shown while a note is recording");
        rec.setShowBadge(false);
        nm.createNotificationChannel(rec);
        NotificationChannel saved = new NotificationChannel(CHANNEL_SAVED, "Saved notes", NotificationManager.IMPORTANCE_DEFAULT);
        saved.setDescription("A note was saved to EchoVault");
        saved.setSound(null, null);
        nm.createNotificationChannel(saved);
    }

    private Notification buildRecordingNotification() {
        PendingIntent stop = PendingIntent.getForegroundService(this, 11,
                intent(this, ACTION_STOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent open = PendingIntent.getActivity(this, 12,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        long when = sRecording ? System.currentTimeMillis() - (SystemClock.elapsedRealtime() - sStartedElapsed) : System.currentTimeMillis();
        Notification.Builder b = new Notification.Builder(this, CHANNEL_RECORDING)
                .setSmallIcon(R.drawable.ic_notify_mic)
                .setContentTitle("Recording a note")
                .setContentText("Tap Stop, or tap the widget again")
                .setOngoing(true)
                .setShowWhen(true)
                .setWhen(when)
                .setUsesChronometer(true)
                .setContentIntent(open)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Stop", stop).build());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return b.build();
    }

    private void postSavedNotification(long secs) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        PendingIntent open = PendingIntent.getActivity(this, 13,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, CHANNEL_SAVED)
                .setSmallIcon(R.drawable.ic_notify_mic)
                .setContentTitle("Note saved to EchoVault (" + secs + " s)")
                .setContentText("Open EchoVault to see it transcribed")
                .setAutoCancel(true)
                .setTimeoutAfter(30 * 60 * 1000L)
                .setContentIntent(open)
                .build();
        try {
            nm.notify(NOTIFY_SAVED, n);
        } catch (SecurityException ignored) {
            toast("Note saved to EchoVault (" + secs + " s)");
        }
    }

    private void toast(String msg) {
        try {
            Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show();
        } catch (RuntimeException ignored) {
        }
    }
}
