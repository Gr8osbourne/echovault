package my.echovault.recorder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * "Meeting malam ni postpone ke esok" when two meetings fit: which one? The page finds the questions
 * (setChangeQuestions) and they wait here, so they can be answered with the app closed. Silent: a
 * notification with no sound, and a line on top of the Reminders window. An answer changes the
 * reminders at once and waits until the page next runs and saves it (applyChangeAnswers).
 */
final class ChangeQuestions {
    static final String NONE = "none";
    private static final String PREFS = "echovault_changes";
    private static final String CHANNEL = "changes";
    private static final int NOTIFY_ID = 61;

    private ChangeQuestions() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void save(Context context, String json) {
        try {
            new JSONArray(json);
        } catch (JSONException | NullPointerException e) {
            return;
        }
        prefs(context).edit().putString("questions", json).apply();
        tidy(context);
    }

    /** Questions with no answer yet: {id, kind, question, said, options: [{id, title, when, at, allDay, fire, to, from, say}]}. */
    static List<JSONObject> open(Context context) {
        List<JSONObject> out = new ArrayList<>();
        JSONObject answers = answers(context);
        JSONObject done = RemindersWidgetProvider.doneTicks(context);
        try {
            JSONArray a = new JSONArray(prefs(context).getString("questions", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject q = a.optJSONObject(i);
                if (q == null || answers.has(q.optString("id")) || done.has(q.optString("id"))) continue;
                if (q.optJSONArray("options") != null) out.add(q);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    static synchronized JSONObject answers(Context context) {
        try {
            return new JSONObject(prefs(context).getString("answers", "{}"));
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    /** option: the plan that changes, or null for none of them. */
    static synchronized void answer(Context context, JSONObject question, JSONObject option) {
        String id = question.optString("id");
        JSONObject all = answers(context);
        try {
            all.put(id, option == null ? NONE : option.optString("id"));
        } catch (JSONException e) {
            return;
        }
        prefs(context).edit().putString("answers", all.toString()).apply();
        if (option != null) {
            // The note that said it isn't a reminder itself any more, and the plan has its new time.
            String target = option.optString("id");
            String title = option.optString("title");
            long at = option.optLong("at"), fire = option.optLong("fire");
            Reminders.cancel(context, id);
            Reminders.cancel(context, target);
            RemindersWidgetProvider.removeNote(context, id);
            if (at > 0) {
                RemindersWidgetProvider.addNote(context, target, at, title, option.optString("say"), option.optString("from"), option.optBoolean("allDay"));
                if (fire > System.currentTimeMillis()) {
                    Reminders.schedule(context, target, fire, title.isEmpty() ? context.getString(R.string.reminders_untitled) : title, option.optString("to"));
                }
            } else {
                RemindersWidgetProvider.removeNote(context, target);
            }
        }
        tidy(context);
    }

    /** The page has saved these answers. */
    static synchronized void ack(Context context, String json) {
        try {
            JSONObject saved = new JSONObject(json);
            JSONObject all = answers(context);
            for (Iterator<String> it = saved.keys(); it.hasNext(); ) {
                String id = it.next();
                if (saved.optString(id).equals(all.optString(id))) all.remove(id);
            }
            prefs(context).edit().putString("answers", all.toString()).apply();
        } catch (JSONException | NullPointerException ignored) {
        }
    }

    /** Nothing left to ask: the notification goes. */
    private static void tidy(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm != null && open(context).isEmpty()) nm.cancel(NOTIFY_ID);
    }

    /** Called when a question came up while EchoVault wasn't on the screen. */
    static void ask(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        List<JSONObject> open = open(context);
        if (nm == null || open.isEmpty()) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Changed plans", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Asks which plan you meant when more than one fits. No sound.");
        nm.createNotificationChannel(ch);
        JSONObject q = open.get(open.size() - 1);
        Notification n = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.w_ic_reminders)
                .setContentTitle(q.optString("question"))
                .setContentText(q.optString("said"))
                .setStyle(new Notification.BigTextStyle().bigText(q.optString("said")))
                .setGroup("echovault-changes")
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, 61,
                        new Intent(context, ChangePopupActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .build();
        try {
            nm.notify(NOTIFY_ID, n);
        } catch (SecurityException ignored) {
        }
    }
}
