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
import android.media.AudioManager;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONException;
import org.json.JSONObject;

import java.time.ZoneId;
import java.util.List;

/**
 * Morning brief: once a day, at the time picked in Settings, a notification says what's on today and
 * (if switched on) the phone reads it aloud. Off until turned on. Everything happens on the phone.
 */
public class MorningBrief extends BroadcastReceiver {
    private static final String PREFS = "echovault_brief";
    private static final String ACTION_BRIEF = "my.echovault.recorder.action.BRIEF";
    private static final String CHANNEL = "brief";
    static final int NOTIFY_ID = 41;
    static final String OPEN_TODAY = "today";

    // ---- Settings ----

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean malay(Context context) {
        return !"en".equals(prefs(context).getString("lang", "ms"));
    }

    static boolean speaks(Context context) {
        return prefs(context).getBoolean("speak", true);
    }

    /** The least volume to talk at, in percent; 0 leaves the phone's volume alone. */
    static int volume(Context context) {
        return prefs(context).getInt("volume", 70);
    }

    static JSONObject settings(Context context) {
        SharedPreferences p = prefs(context);
        JSONObject o = new JSONObject();
        try {
            o.put("on", p.getBoolean("on", false));
            o.put("minute", p.getInt("minute", 7 * 60 + 30));
            o.put("speak", p.getBoolean("speak", true));
            o.put("lang", p.getString("lang", "ms"));
            o.put("volume", volume(context));
        } catch (JSONException ignored) {
        }
        return o;
    }

    static void save(Context context, boolean on, int minute, boolean speak, String lang, int volume) {
        prefs(context).edit().putBoolean("on", on).putInt("minute", Math.max(0, Math.min(1439, minute)))
                .putBoolean("speak", speak).putString("lang", "en".equals(lang) ? "en" : "ms")
                .putInt("volume", Math.max(0, Math.min(100, volume))).apply();
        schedule(context);
    }

    // ---- The daily alarm ----

    static void schedule(Context context) {
        WeeklyReview.schedule(context); // the same moments: start, restart, update, clock change
        AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am == null) return;
        PendingIntent pi = PendingIntent.getBroadcast(context, 41,
                new Intent(context, MorningBrief.class).setAction(ACTION_BRIEF),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (!prefs(context).getBoolean("on", false)) {
            am.cancel(pi);
            return;
        }
        long at = BriefText.nextAt(System.currentTimeMillis(), prefs(context).getInt("minute", 7 * 60 + 30), ZoneId.systemDefault());
        try {
            // Exact, so it comes on time and Android lets it start reading with the app closed.
            if (Reminders.canExact(context)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                return;
            }
        } catch (SecurityException ignored) {
        }
        am.setWindow(AlarmManager.RTC_WAKEUP, at, 10 * 60_000L, pi);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!ACTION_BRIEF.equals(intent.getAction())) return;
        schedule(context); // tomorrow's
        if (!prefs(context).getBoolean("on", false) || !RemindersWidgetProvider.hasList(context)) return;
        announce(context, "morning brief", NOTIFY_ID, BriefService.ACTION_READ,
                today(context).isEmpty() ? "nothing on today" : quietReason(context), MorningBrief::notification);
    }

    interface Maker {
        Notification make(Context context, boolean reading);
    }

    /** Reads aloud when quiet is "", else only shows the notification, and logs which and why. */
    static void announce(Context context, String what, int notifyId, String readAction, String quiet, Maker maker) {
        if (quiet.isEmpty()) {
            try {
                context.startForegroundService(BriefService.intent(context, readAction));
                Reminders.log(context, what + ": reading aloud");
                return;
            } catch (RuntimeException e) {
                // Android said no to starting from the background: the notification still has "Read aloud".
                Reminders.log(context, what + ": couldn't read aloud (" + e.getClass().getSimpleName() + ")");
            }
        } else {
            Reminders.log(context, what + ": notification only, " + quiet);
        }
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(notifyId, maker.make(context, false));
    }

    /** Why it shouldn't talk right now, or "" if it may. */
    static String quietReason(Context context) {
        if (!speaks(context)) return "reading aloud is switched off";
        channel(context);
        AudioManager audio = context.getSystemService(AudioManager.class);
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (audio == null || nm == null) return "no sound service";
        int filter = nm.getCurrentInterruptionFilter();
        boolean dnd = filter != NotificationManager.INTERRUPTION_FILTER_ALL && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN;
        // "Override Do Not Disturb" on the Morning brief category. Android honours it in the usual
        // mode only, not in total silence or alarms only, so neither does the voice.
        NotificationChannel ch = nm.getNotificationChannel(CHANNEL);
        boolean override = ch != null && ch.canBypassDnd() && filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY;
        // While Do Not Disturb is on, Android tells apps the ringer is silent whatever the person set
        // (v0.24 stayed quiet because of that). The phone's own setting still has the real one.
        int told = audio.getRingerMode();
        int real = Settings.Global.getInt(context.getContentResolver(), Settings.Global.MODE_RINGER, told);
        int ringer = dnd ? real : told;
        String why = BriefText.quietReason(ringer == AudioManager.RINGER_MODE_NORMAL, dnd, override,
                audio.getMode() != AudioManager.MODE_NORMAL, RecorderService.isRecording());
        return why.isEmpty() ? "" : why + " (dnd " + filter + ", override " + (ch != null && ch.canBypassDnd())
                + ", ringer " + told + "/" + real + ")";
    }

    // ---- What it says ----

    static List<ReminderBuckets.Note> today(Context context) {
        return ReminderBuckets.group(RemindersWidgetProvider.load(context), System.currentTimeMillis(), ZoneId.systemDefault())
                .get(ReminderBuckets.TODAY);
    }

    static Notification notification(Context context, boolean reading) {
        List<ReminderBuckets.Note> today = today(context);
        StringBuilder lines = new StringBuilder();
        java.text.DateFormat clock = android.text.format.DateFormat.getTimeFormat(context);
        for (ReminderBuckets.Note n : today) {
            if (lines.length() > 0) lines.append('\n');
            lines.append(n.allDay ? context.getString(R.string.reminders_all_day) : clock.format(new java.util.Date(n.at))).append("  ")
                    .append(n.title.isEmpty() ? context.getString(R.string.reminders_untitled) : n.title);
        }
        PendingIntent open = PendingIntent.getActivity(context, 42,
                new Intent(context, MainActivity.class).setAction("my.echovault.recorder.action.OPEN_TODAY")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(RemindersWidgetProvider.EXTRA_OPEN_NOTE, OPEN_TODAY),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return build(context, reading, BriefText.title(today.size(), malay(context)), lines.toString(), open,
                "echovault-brief", BriefService.ACTION_READ, 44);
    }

    /** One category for both, so its sound and Override Do Not Disturb settings cover both. */
    private static void channel(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Morning brief and weekly review", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("What's on today, and once a week the notes with no time");
        nm.createNotificationChannel(ch);
    }

    /** lines is empty when there's nothing to read. */
    static Notification build(Context context, boolean reading, String title, String lines, PendingIntent open,
                              String group, String readAction, int readCode) {
        channel(context);
        boolean malay = malay(context);
        Notification.Builder b = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.w_ic_reminders)
                .setContentTitle(title)
                .setContentText(lines.split("\n")[0])
                .setStyle(new Notification.BigTextStyle().bigText(lines))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setGroup(group)
                .setOnlyAlertOnce(true)
                .setAutoCancel(!reading)
                .setContentIntent(open);
        if (reading) {
            b.addAction(new Notification.Action.Builder(null, malay ? "Berhenti" : "Stop",
                    PendingIntent.getService(context, 43, BriefService.intent(context, BriefService.ACTION_STOP),
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        } else if (!lines.isEmpty()) {
            b.addAction(new Notification.Action.Builder(null, malay ? "Baca kuat" : "Read aloud",
                    PendingIntent.getForegroundService(context, readCode, BriefService.intent(context, readAction),
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
        }
        return b.build();
    }
}
