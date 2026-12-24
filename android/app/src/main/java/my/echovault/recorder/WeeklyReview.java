package my.echovault.recorder;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Weekly review (Sunday 9 PM at first, off until turned on): up to three notes with no time come up
 * once, so they aren't forgotten. The floating list (ReviewPopupActivity) asks what to do with each.
 * Answers wait here until the page next runs and saves them on the notes (applyReviewAnswers); a time
 * set there rings even if EchoVault isn't opened before it.
 */
public class WeeklyReview extends BroadcastReceiver {
    private static final String PREFS = "echovault_review";
    private static final String ACTION = "my.echovault.recorder.action.WEEKLY_REVIEW";
    static final int NOTIFY_ID = 51;

    // ---- Settings ----

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static JSONObject settings(Context context) {
        SharedPreferences p = prefs(context);
        JSONObject o = new JSONObject();
        try {
            o.put("on", p.getBoolean("on", false));
            o.put("day", p.getInt("day", 7));
            o.put("minute", p.getInt("minute", 21 * 60));
        } catch (JSONException ignored) {
        }
        return o;
    }

    static void save(Context context, boolean on, int day, int minute) {
        prefs(context).edit().putBoolean("on", on).putInt("day", Math.max(1, Math.min(7, day)))
                .putInt("minute", Math.max(0, Math.min(1439, minute))).apply();
        schedule(context);
    }

    // ---- The notes, as last given by the page: {lead, notes: [{id, created, title, say}]} ----

    static void saveNotes(Context context, String json) {
        try {
            new JSONObject(json).getJSONArray("notes");
        } catch (JSONException | NullPointerException e) {
            return;
        }
        prefs(context).edit().putString("notes", json).apply();
    }

    private static JSONObject object(Context context, String key) {
        try {
            return new JSONObject(prefs(context).getString(key, "{}"));
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    /** Minutes before the event a new reminder rings (the main setting in the app). */
    static int lead(Context context) {
        return object(context, "notes").optInt("lead", 15);
    }

    private static List<ReviewPick.Note> load(Context context) {
        List<ReviewPick.Note> out = new ArrayList<>();
        JSONArray a = object(context, "notes").optJSONArray("notes");
        JSONObject answers = answers(context), done = RemindersWidgetProvider.doneTicks(context);
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("id");
            if (id.isEmpty() || answers.has(id) || done.has(id)) continue;
            out.add(new ReviewPick.Note(id, o.optLong("created"), o.optString("title"), o.optString("say")));
        }
        return out;
    }

    /** Chooses this week's notes and keeps them, so the voice, the notification and the list agree. */
    private static List<ReviewPick.Note> choose(Context context, long minAge, boolean remember) {
        JSONObject asked = object(context, "asked");
        Map<String, Long> last = new HashMap<>();
        for (Iterator<String> it = asked.keys(); it.hasNext(); ) {
            String id = it.next();
            last.put(id, asked.optLong(id));
        }
        List<ReviewPick.Note> all = load(context);
        long now = System.currentTimeMillis();
        List<ReviewPick.Note> picked = ReviewPick.pick(all, last, now, minAge);
        JSONArray ids = new JSONArray();
        for (ReviewPick.Note n : picked) ids.put(n.id);
        SharedPreferences.Editor edit = prefs(context).edit().putString("current", ids.toString());
        if (remember) {
            JSONObject next = new JSONObject();
            try {
                for (ReviewPick.Note n : all) if (last.containsKey(n.id)) next.put(n.id, last.get(n.id).longValue());
                for (ReviewPick.Note n : picked) next.put(n.id, now);
            } catch (JSONException ignored) {
            }
            edit.putString("asked", next.toString());
        }
        edit.apply();
        return picked;
    }

    /** Every open note with no time, the longest waiting first (the Reminders window's "No time yet"). */
    static List<ReviewPick.Note> all(Context context) {
        List<ReviewPick.Note> out = load(context);
        out.sort((a, b) -> Long.compare(a.created, b.created));
        return out;
    }

    /** This week's notes that still need an answer. */
    static List<ReviewPick.Note> current(Context context) {
        List<ReviewPick.Note> out = new ArrayList<>();
        try {
            JSONArray ids = new JSONArray(prefs(context).getString("current", "[]"));
            List<ReviewPick.Note> all = load(context);
            for (int i = 0; i < ids.length(); i++) {
                for (ReviewPick.Note n : all) if (n.id.equals(ids.optString(i))) out.add(n);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    // ---- Answers waiting for the page: {note id: {keep: true} or {at: when}} ----

    static synchronized JSONObject answers(Context context) {
        return object(context, "answers");
    }

    private static synchronized void answer(Context context, String id, JSONObject answer) {
        JSONObject all = answers(context);
        try {
            if (answer == null) all.remove(id);
            else all.put(id, answer);
        } catch (JSONException e) {
            return;
        }
        prefs(context).edit().putString("answers", all.toString()).apply();
    }

    static void keep(Context context, String id) {
        try {
            answer(context, id, new JSONObject().put("keep", true));
        } catch (JSONException ignored) {
        }
    }

    /** allDay: at is the start of the day; the morning brief is its alert, or a ring at 8:00 without it. */
    static void setTime(Context context, ReviewPick.Note n, long at, boolean allDay) {
        try {
            answer(context, n.id, new JSONObject().put("at", at).put("allDay", allDay));
        } catch (JSONException e) {
            return;
        }
        String when = RemindersWidgetProvider.date(context, at) + " · " + (allDay ? context.getString(R.string.reminders_all_day)
                : android.text.format.DateFormat.getTimeFormat(context).format(new Date(at)));
        String title = n.title.isEmpty() ? context.getString(R.string.reminders_untitled) : n.title;
        long now = System.currentTimeMillis();
        long fire = allDay ? ReviewPick.ringAllDay(at, lead(context), now, MorningBrief.settings(context).optBoolean("on"), ZoneId.systemDefault())
                : ReviewPick.ringAt(at, lead(context), now);
        if (fire > 0) Reminders.schedule(context, n.id, fire, title, when);
        RemindersWidgetProvider.addNote(context, n.id, at, n.title, n.say, "", allDay);
    }

    static void undo(Context context, String id) {
        if (answers(context).optJSONObject(id) != null && answers(context).optJSONObject(id).has("at")) {
            Reminders.cancel(context, id);
            RemindersWidgetProvider.removeNote(context, id);
        }
        answer(context, id, null);
        if (RemindersWidgetProvider.isDone(context, id)) RemindersWidgetProvider.setDone(context, id, false);
    }

    /** The page has saved these answers: forget the ones that haven't changed since. */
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

    // ---- The weekly alarm ----

    static void schedule(Context context) {
        AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am == null) return;
        PendingIntent pi = PendingIntent.getBroadcast(context, 51,
                new Intent(context, WeeklyReview.class).setAction(ACTION),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (!prefs(context).getBoolean("on", false)) {
            am.cancel(pi);
            return;
        }
        long at = ReviewPick.nextAt(System.currentTimeMillis(), prefs(context).getInt("day", 7),
                prefs(context).getInt("minute", 21 * 60), ZoneId.systemDefault());
        try {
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
        if (!ACTION.equals(intent.getAction())) return;
        schedule(context); // next week's
        if (!prefs(context).getBoolean("on", false)) return;
        if (choose(context, ReviewPick.MIN_AGE, true).isEmpty()) {
            Reminders.log(context, "weekly review: no notes waiting, so nothing shown");
            return;
        }
        MorningBrief.announce(context, "weekly review", NOTIFY_ID, BriefService.ACTION_READ_REVIEW,
                MorningBrief.quietReason(context), WeeklyReview::notification);
    }

    /** From Settings, to see and hear it now: also takes today's notes, and doesn't use up a turn. */
    static boolean tryNow(Context context) {
        if (choose(context, 0, false).isEmpty()) return false;
        MorningBrief.announce(context, "weekly review (try)", NOTIFY_ID, BriefService.ACTION_READ_REVIEW,
                MorningBrief.speaks(context) ? "" : "reading aloud is switched off", WeeklyReview::notification);
        return true;
    }

    // ---- What it says ----

    static String spoken(Context context, boolean malay) {
        int hour = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(ZoneId.systemDefault()).getHour();
        return ReviewPick.spoken(current(context), hour, malay);
    }

    static Notification notification(Context context, boolean reading) {
        List<ReviewPick.Note> notes = current(context);
        StringBuilder lines = new StringBuilder();
        for (ReviewPick.Note n : notes) {
            if (lines.length() > 0) lines.append('\n');
            lines.append("• ").append(n.title.isEmpty() ? context.getString(R.string.reminders_untitled) : n.title);
        }
        PendingIntent open = PendingIntent.getActivity(context, 52,
                new Intent(context, ReviewPopupActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return MorningBrief.build(context, reading, ReviewPick.title(notes.size(), MorningBrief.malay(context)),
                lines.toString(), open, "echovault-review", BriefService.ACTION_READ_REVIEW, 53);
    }
}
