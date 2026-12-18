package my.echovault.recorder;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;

/** Notes recorded with no internet (or when Gemini didn't answer): Android starts this once there is. */
public class WriteOutJob extends JobService {
    private static final int ID = 71;
    private static final String PREFS = "echovault_writeout";
    /** Wait before each further try; after the last one the app writes them out when it's next opened. */
    private static final long[] WAIT_MS = {0, 60_000L, 5 * 60_000L, 30 * 60_000L, 2 * 3600_000L};

    private boolean stopped = false;

    /** A new recording starts the count again. */
    static void reset(Context context) {
        context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("tries", 0).apply();
    }

    /** False when it has been tried often enough. */
    static boolean schedule(Context context) {
        JobScheduler js = context.getSystemService(JobScheduler.class);
        int tries = context.getSharedPreferences(PREFS, MODE_PRIVATE).getInt("tries", 0);
        if (js == null || tries >= WAIT_MS.length) return false;
        JobInfo.Builder b = new JobInfo.Builder(ID, new ComponentName(context, WriteOutJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
        long wait = WAIT_MS[tries];
        // Offline: as soon as there's internet. Online and it failed: a little later.
        if (wait == 0 && online(context)) wait = WAIT_MS[1];
        if (wait > 0) b.setMinimumLatency(wait);
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) b.setExpedited(true);
        if (wait > 0 || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) b.setPersisted(true);
        try {
            return js.schedule(b.build()) == JobScheduler.RESULT_SUCCESS;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static boolean online(Context context) {
        try {
            android.net.ConnectivityManager cm = context.getSystemService(android.net.ConnectivityManager.class);
            android.net.Network n = cm == null ? null : cm.getActiveNetwork();
            android.net.NetworkCapabilities caps = n == null ? null : cm.getNetworkCapabilities(n);
            return caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        int tries = getSharedPreferences(PREFS, MODE_PRIVATE).getInt("tries", 0);
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("tries", tries + 1).apply();
        BackgroundWork.run(this, how -> {
            if (stopped) return;
            jobFinished(params, false);
            RecorderService.afterWork(getApplicationContext(), how);
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        stopped = true;
        return true; // the internet went away, or Android needs the phone: later again
    }
}
