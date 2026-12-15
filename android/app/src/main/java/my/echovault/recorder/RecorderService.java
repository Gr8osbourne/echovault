package my.echovault.recorder;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Records one note at a time in the background. Started by the home-screen widget (or the app),
 * it runs as a microphone foreground service so it keeps recording with nothing on screen.
 * Each note is saved as an .m4a (AAC) file in Recordings/EchoVault, which EchoVault's Import
 * button (or the share sheet) brings in as a queued note for Whisper.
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

    private MediaRecorder recorder;
    private ParcelFileDescriptor outputFd;
    private Uri outputUri;
    private String outputName;
    private long startedWall;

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
            toast("EchoVault Recorder couldn't use the microphone. Open the app to allow it.");
            return false;
        }
    }

    private boolean startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("Allow the microphone in EchoVault Recorder first.");
            return false;
        }
        startedWall = System.currentTimeMillis();
        outputName = "EchoVault_" + new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date(startedWall)) + ".m4a";
        ContentResolver resolver = getContentResolver();
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, outputName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, folder());
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            outputUri = resolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values);
            if (outputUri == null) throw new IllegalStateException("No file for the recording");
            outputFd = resolver.openFileDescriptor(outputUri, "rw");
            if (outputFd == null) throw new IllegalStateException("Couldn't open the recording file");

            recorder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? new MediaRecorder(this) : new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioChannels(1);
            recorder.setAudioSamplingRate(44100);
            recorder.setAudioEncodingBitRate(64000);
            recorder.setOutputFile(outputFd.getFileDescriptor());
            recorder.prepare();
            recorder.start();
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
        if (outputUri != null) {
            try {
                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                getContentResolver().update(outputUri, done, null, null);
                long secs = Math.max(1, (System.currentTimeMillis() - startedWall) / 1000);
                postSavedNotification(outputUri, outputName, secs);
                toast("Saved to " + folder() + " (" + secs + " s)");
            } catch (RuntimeException e) {
                Log.e(TAG, "Couldn't finish the file", e);
                toast("Couldn't save the recording: " + e.getMessage());
            }
        }
        outputUri = null;
    }

    private void releaseRecorder() {
        if (recorder != null) {
            try {
                recorder.release();
            } catch (RuntimeException ignored) {
            }
            recorder = null;
        }
        if (outputFd != null) {
            try {
                outputFd.close();
            } catch (Exception ignored) {
            }
            outputFd = null;
        }
    }

    private void deleteOutput() {
        if (outputUri != null) {
            try {
                getContentResolver().delete(outputUri, null, null);
            } catch (RuntimeException ignored) {
            }
            outputUri = null;
        }
    }

    static String folder() {
        String base = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? Environment.DIRECTORY_RECORDINGS
                : Environment.DIRECTORY_MUSIC;
        return base + "/EchoVault";
    }

    static void createChannels(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel rec = new NotificationChannel(CHANNEL_RECORDING, "Recording", NotificationManager.IMPORTANCE_LOW);
        rec.setDescription("Shown while a note is recording");
        rec.setShowBadge(false);
        nm.createNotificationChannel(rec);
        NotificationChannel saved = new NotificationChannel(CHANNEL_SAVED, "Saved notes", NotificationManager.IMPORTANCE_DEFAULT);
        saved.setDescription("A note was saved; tap Send to share it to EchoVault");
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

    private void postSavedNotification(Uri uri, String name, long secs) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("audio/mp4")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent chooser = Intent.createChooser(send, "Send note to EchoVault")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        PendingIntent share = PendingIntent.getActivity(this, (int) (System.currentTimeMillis() & 0xffff),
                chooser, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, CHANNEL_SAVED)
                .setSmallIcon(R.drawable.ic_notify_mic)
                .setContentTitle("Note saved (" + secs + " s)")
                .setContentText(name + " in " + folder())
                .setAutoCancel(true)
                .setContentIntent(share)
                .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Send to EchoVault", share).build())
                .build();
        try {
            nm.notify(NOTIFY_SAVED, n);
        } catch (SecurityException ignored) {
            // Notifications not allowed: the toast still says it was saved.
        }
    }

    private void toast(String msg) {
        try {
            Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show();
        } catch (RuntimeException ignored) {
        }
    }
}
