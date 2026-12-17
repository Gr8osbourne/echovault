package my.echovault.recorder;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

/**
 * Phone reminders for notes with a time. EchoVault asks for one per note; it shows as a
 * notification at the set time. Kept in preferences so they survive a restart of the phone.
 */
public class Reminders extends BroadcastReceiver {
    private static final String PREFS = "echovault_reminders";
    private static final String CHANNEL = "reminders";
    static final String ACTION_FIRE = "my.echovault.recorder.action.REMINDER";
    private static final String EXTRA_ID = "id";
    private static final String LOG_PREFS = "echovault_reminder_log";
    private static final int LOG_MAX = 40;
    static final String TEST_ID = "echovault-test-reminder";

    /** A short record of what happened to reminders, shown in the app's reminder check. */
    static synchronized void log(Context context, String line) {
        SharedPreferences p = context.getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE);
        JSONArray old;
        try {
            old = new JSONArray(p.getString("lines", "[]"));
        } catch (JSONException e) {
            old = new JSONArray();
        }
        JSONArray out = new JSONArray();
        int start = Math.max(0, old.length() - (LOG_MAX - 1));
        for (int i = start; i < old.length(); i++) out.put(old.optString(i));
        out.put(new SimpleDateFormat("EEE d MMM HH:mm:ss", Locale.US).format(new Date()) + "  " + line);
        p.edit().putString("lines", out.toString()).apply();
    }

    static String logText(Context context) {
        try {
            JSONArray a = new JSONArray(context.getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE).getString("lines", "[]"));
            StringBuilder b = new StringBuilder();
            for (int i = a.length() - 1; i >= 0; i--) b.append(a.optString(i)).append('\n');
            return b.toString();
        } catch (JSONException e) {
            return "";
        }
    }

    private static String when(long at) {
        return new SimpleDateFormat("EEE d MMM HH:mm:ss", Locale.US).format(new Date(at));
    }

    private static String shortId(String id) {
        return TEST_ID.equals(id) ? "test" : (id.length() > 8 ? id.substring(id.length() - 8) : id);
    }

    static boolean canExact(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        AlarmManager am = context.getSystemService(AlarmManager.class);
        return am != null && am.canScheduleExactAlarms();
    }

    /** What could stop a reminder from showing, for the app to explain. */
    static JSONObject status(Context context) {
        JSONObject o = new JSONObject();
        try {
            NotificationManager nm = context.getSystemService(NotificationManager.class);
            boolean permission = Build.VERSION.SDK_INT < 33
                    || context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
            boolean appOn = nm != null && nm.areNotificationsEnabled();
            createChannel(context);
            NotificationChannel ch = nm == null ? null : nm.getNotificationChannel(CHANNEL);
            int importance = ch == null ? -1 : ch.getImportance();
            PowerManager pm = context.getSystemService(PowerManager.class);
            boolean unrestricted = pm != null && pm.isIgnoringBatteryOptimizations(context.getPackageName());
            o.put("exact", canExact(context));
            o.put("permission", permission);
            o.put("notifications", appOn);
            o.put("channelImportance", importance);
            o.put("channelOn", importance != NotificationManager.IMPORTANCE_NONE);
            o.put("batteryUnrestricted", unrestricted);
            o.put("pending", prefs(context).getAll().size());
            o.put("sdk", Build.VERSION.SDK_INT);
            o.put("log", logText(context));
        } catch (JSONException ignored) {
        }
        return o;
    }

    /** Opens the phone's settings page for one thing the reminder check found. */
    static void openSettings(Context context, String what) {
        String pkg = context.getPackageName();
        Intent i;
        if ("alarms".equals(what) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + pkg));
        } else if ("channel".equals(what)) {
            i = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, pkg).putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL);
        } else if ("notifications".equals(what)) {
            i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg);
        } else {
            i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(i);
        } catch (Exception e) {
            context.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    static void schedule(Context context, String id, long fireAt, String title, String body) {
        try {
            String json = new JSONObject().put("at", fireAt).put("title", title).put("body", body).toString();
            prefs(context).edit().putString(id, json).apply();
        } catch (JSONException ignored) {
        }
        long now = System.currentTimeMillis();
        if (fireAt <= now + 2000L) {
            // Already due (the time came while the note was being transcribed): ring now.
            log(context, "due already, ringing now: " + shortId(id));
            try {
                JSONObject o = new JSONObject(prefs(context).getString(id, "{}"));
                prefs(context).edit().remove(id).apply();
                show(context, id, o);
            } catch (JSONException ignored) {
            }
            return;
        }
        setAlarm(context, id, fireAt);
    }

    static void cancel(Context context, String id) {
        if (prefs(context).contains(id)) log(context, "cancelled: " + shortId(id));
        prefs(context).edit().remove(id).apply();
        AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(pending(context, id));
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(id, 1);
    }

    /** Takes a showing notification away; a waiting alarm is skipped when it goes off (see isDone). */
    static void dismiss(Context context, String id) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(id, 1);
    }

    /** After a restart of the phone, set every reminder that is still ahead again. */
    static void rescheduleAll(Context context) {
        long now = System.currentTimeMillis();
        SharedPreferences.Editor edit = prefs(context).edit();
        for (Map.Entry<String, ?> e : prefs(context).getAll().entrySet()) {
            try {
                JSONObject o = new JSONObject(String.valueOf(e.getValue()));
                long at = o.getLong("at");
                if (at > now) setAlarm(context, e.getKey(), at);
                else {
                    // Missed while the phone was off or the app was being updated: show it now.
                    if (!RemindersWidgetProvider.isDone(context, e.getKey())) show(context, e.getKey(), o);
                    edit.remove(e.getKey());
                }
            } catch (JSONException ex) {
                edit.remove(e.getKey());
            }
        }
        edit.apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static PendingIntent pending(Context context, String id) {
        Intent i = new Intent(context, Reminders.class).setAction(ACTION_FIRE).putExtra(EXTRA_ID, id)
                .setData(android.net.Uri.parse("echovault-reminder:" + id));
        return PendingIntent.getBroadcast(context, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static void setAlarm(Context context, String id, long at) {
        AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am == null) {
            log(context, "no alarm service: " + shortId(id));
            return;
        }
        PendingIntent pi = pending(context, id);
        if (canExact(context)) {
            try {
                // An alarm clock is the one kind of alarm the phone never delays or batches,
                // even in battery saver; the phone shows a small alarm icon while one is set.
                PendingIntent show = PendingIntent.getActivity(context, 1,
                        new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), pi);
                log(context, "set (exact) for " + when(at) + ": " + shortId(id));
                return;
            } catch (SecurityException e) {
                log(context, "exact alarm refused (" + e.getMessage() + "), using a 5 min window: " + shortId(id));
            }
        } else {
            log(context, "exact alarms not allowed, using a 5 min window: " + shortId(id));
        }
        am.setWindow(AlarmManager.RTC_WAKEUP, at, 5 * 60_000L, pi);
        log(context, "set (window) for " + when(at) + ": " + shortId(id));
    }

    static void createChannel(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Reminders for notes with a time");
        nm.createNotificationChannel(ch);
    }

    private static void show(Context context, String id, JSONObject o) {
        createChannel(context);
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (!nm.areNotificationsEnabled()) log(context, "notifications are off for EchoVault, so this one can't show: " + shortId(id));
        NotificationChannel ch = nm.getNotificationChannel(CHANNEL);
        if (ch != null && ch.getImportance() == NotificationManager.IMPORTANCE_NONE) log(context, "the Reminders notification category is off: " + shortId(id));
        PendingIntent open = PendingIntent.getActivity(context, id.hashCode(),
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String title = o.optString("title", "EchoVault reminder");
        String body = o.optString("body", "");
        Notification n = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notify_mic)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body.isEmpty() ? title : title + "\n" + body))
                .setCategory(Notification.CATEGORY_REMINDER)
                // Its own group, so the phone doesn't fold it under "Note saved" where it's easy to miss.
                .setGroup("echovault-reminder-" + id)
                .setAutoCancel(true)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis())
                .setContentIntent(open)
                .build();
        try {
            nm.notify(id, 1, n);
            log(context, "shown: " + shortId(id));
        } catch (Exception e) {
            log(context, "couldn't show (" + e.getClass().getSimpleName() + ": " + e.getMessage() + "): " + shortId(id));
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action)) {
            log(context, "phone restarted, app updated or alarm permission changed: setting reminders again");
            rescheduleAll(context);
            MorningBrief.schedule(context);
            if (LocalFiles.inboxWaiting(context)) {
                WriteOutJob.reset(context);
                WriteOutJob.schedule(context);
            }
            // An app update also brings a new widget look: redraw widgets already on the home screen.
            try { RecordWidgetProvider.updateAll(context); } catch (Exception ignored) {}
            try { RemindersWidgetProvider.updateAll(context); } catch (Exception ignored) {}
            return;
        }
        if (!ACTION_FIRE.equals(action)) return;
        String id = intent.getStringExtra(EXTRA_ID);
        if (id == null) return;
        String json = prefs(context).getString(id, null);
        if (json == null) {
            log(context, "alarm went off but the reminder was gone: " + shortId(id));
            return;
        }
        log(context, "alarm went off: " + shortId(id));
        prefs(context).edit().remove(id).apply();
        if (RemindersWidgetProvider.isDone(context, id)) {
            log(context, "ticked off in the Reminders list, so not shown: " + shortId(id));
            return;
        }
        try {
            show(context, id, new JSONObject(json));
        } catch (JSONException ignored) {
        }
    }
}
