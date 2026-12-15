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
import android.os.Build;

import org.json.JSONException;
import org.json.JSONObject;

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

    static void schedule(Context context, String id, long fireAt, String title, String body) {
        try {
            String json = new JSONObject().put("at", fireAt).put("title", title).put("body", body).toString();
            prefs(context).edit().putString(id, json).apply();
        } catch (JSONException ignored) {
        }
        setAlarm(context, id, fireAt);
    }

    static void cancel(Context context, String id) {
        prefs(context).edit().remove(id).apply();
        AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(pending(context, id));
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
                else if (now - at > 60_000L) {
                    // Missed while the phone was off: show it now.
                    show(context, e.getKey(), o);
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
        if (am == null) return;
        PendingIntent pi = pending(context, id);
        boolean exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms();
        try {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            else am.setWindow(AlarmManager.RTC_WAKEUP, at, 5 * 60_000L, pi);
        } catch (SecurityException e) {
            am.setWindow(AlarmManager.RTC_WAKEUP, at, 5 * 60_000L, pi);
        }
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
                .setAutoCancel(true)
                .setContentIntent(open)
                .build();
        try {
            nm.notify(id, 1, n);
        } catch (SecurityException ignored) {
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action)) {
            rescheduleAll(context);
            return;
        }
        if (!ACTION_FIRE.equals(action)) return;
        String id = intent.getStringExtra(EXTRA_ID);
        if (id == null) return;
        String json = prefs(context).getString(id, null);
        if (json == null) return;
        prefs(context).edit().remove(id).apply();
        try {
            show(context, id, new JSONObject(json));
        } catch (JSONException ignored) {
        }
    }
}
