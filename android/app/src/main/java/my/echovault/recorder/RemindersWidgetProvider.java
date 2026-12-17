package my.echovault.recorder;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Reminders icon for the home screen: shows how many are left today; a tap opens the floating list
 * (RemindersPopupActivity). The page hands over its notes whenever they change
 * (NativeBridge.setWidgetNotes); they're kept here so this works with the app closed. Ticks made in
 * the list wait here until the page next runs and marks those notes done (__evApplyWidgetDone).
 */
public class RemindersWidgetProvider extends AppWidgetProvider {
    private static final String PREFS = "echovault_widget_notes";
    private static final String KEY_NOTES = "notes";
    private static final String KEY_DONE = "done"; // {note id: when it was ticked}
    private static final String ACTION_MIDNIGHT = "my.echovault.recorder.action.WIDGET_MIDNIGHT";
    static final String EXTRA_OPEN_NOTE = "openNote";
    /** Opens the Agenda without a particular note. */
    static final String OPEN_AGENDA = "agenda";

    // ---- The list, as last given by the page ----

    static void save(Context context, String json) {
        try {
            new JSONArray(json); // keep the old list rather than something unreadable
        } catch (JSONException | NullPointerException e) {
            return;
        }
        prefs(context).edit().putString(KEY_NOTES, json).apply();
        updateAll(context);
    }

    /** False until the app has been opened once with this version. */
    static boolean hasList(Context context) {
        return prefs(context).contains(KEY_NOTES);
    }

    static List<ReminderBuckets.Note> load(Context context) {
        List<ReminderBuckets.Note> out = new ArrayList<>();
        JSONObject done = doneTicks(context);
        try {
            JSONArray a = new JSONArray(prefs(context).getString(KEY_NOTES, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id");
                long at = o.optLong("at");
                if (id.isEmpty() || at <= 0 || done.has(id)) continue;
                out.add(new ReminderBuckets.Note(id, at, o.optString("title"), o.optString("place"), o.optString("say"),
                        o.optBoolean("allDay")));
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    // ---- Ticks from the floating list, waiting for the page ----

    static synchronized JSONObject doneTicks(Context context) {
        try {
            return new JSONObject(prefs(context).getString(KEY_DONE, "{}"));
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    static boolean isDone(Context context, String id) {
        return doneTicks(context).has(id);
    }

    static synchronized void setDone(Context context, String id, boolean done) {
        JSONObject ticks = doneTicks(context);
        try {
            if (done) ticks.put(id, System.currentTimeMillis());
            else ticks.remove(id);
        } catch (JSONException e) {
            return;
        }
        prefs(context).edit().putString(KEY_DONE, ticks.toString()).apply();
        if (done) Reminders.dismiss(context, id);
        updateAll(context);
    }

    /** A note given a time while the page isn't running; the page's next list has it too. */
    static void addNote(Context context, String id, long at, String title, String say) {
        addNote(context, id, at, title, say, "", false);
    }

    static synchronized void addNote(Context context, String id, long at, String title, String say, String place, boolean allDay) {
        try {
            JSONArray keep = without(context, id);
            keep.put(new JSONObject().put("id", id).put("at", at).put("title", title).put("place", place).put("say", say).put("allDay", allDay));
            prefs(context).edit().putString(KEY_NOTES, keep.toString()).apply();
        } catch (JSONException e) {
            return;
        }
        updateAll(context);
    }

    static synchronized void removeNote(Context context, String id) {
        try {
            prefs(context).edit().putString(KEY_NOTES, without(context, id).toString()).apply();
        } catch (JSONException e) {
            return;
        }
        updateAll(context);
    }

    private static JSONArray without(Context context, String id) throws JSONException {
        JSONArray notes = new JSONArray(prefs(context).getString(KEY_NOTES, "[]"));
        JSONArray keep = new JSONArray();
        for (int i = 0; i < notes.length(); i++) {
            JSONObject o = notes.optJSONObject(i);
            if (o != null && !id.equals(o.optString("id"))) keep.put(o);
        }
        return keep;
    }

    /** The page has marked these notes done: forget the ticks, and the notes until its next list. */
    static synchronized void ackDone(Context context, String json) {
        try {
            JSONObject saved = new JSONObject(json);
            JSONObject ticks = doneTicks(context);
            JSONArray notes = new JSONArray(prefs(context).getString(KEY_NOTES, "[]"));
            JSONArray keep = new JSONArray();
            for (int i = 0; i < notes.length(); i++) {
                JSONObject o = notes.optJSONObject(i);
                if (o != null && !saved.has(o.optString("id"))) keep.put(o);
            }
            for (java.util.Iterator<String> it = saved.keys(); it.hasNext(); ) ticks.remove(it.next());
            SharedPreferences.Editor edit = prefs(context).edit().putString(KEY_DONE, ticks.toString());
            if (hasList(context)) edit.putString(KEY_NOTES, keep.toString());
            edit.apply();
        } catch (JSONException | NullPointerException e) {
            return;
        }
        updateAll(context);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- Widget events ----

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        updateAll(context);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (ACTION_MIDNIGHT.equals(action) || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action) || Intent.ACTION_LOCALE_CHANGED.equals(action)) {
            updateAll(context);
            MorningBrief.schedule(context); // the clock or time zone changed
            return;
        }
        super.onReceive(context, intent);
    }

    @Override
    public void onDisabled(Context context) {
        AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(midnight(context));
    }

    static void updateAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        if (manager == null) return;
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, RemindersWidgetProvider.class));
        if (ids == null || ids.length == 0) return;
        RemoteViews views = build(context);
        for (int id : ids) manager.updateAppWidget(id, views);

        // Days change at midnight. A few minutes late is fine, so no exact alarm (and no alarm icon).
        AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am != null) {
            am.setWindow(AlarmManager.RTC, ReminderBuckets.nextMidnight(System.currentTimeMillis(), ZoneId.systemDefault()) + 1000L,
                    10 * 60_000L, midnight(context));
        }
    }

    private static PendingIntent midnight(Context context) {
        return PendingIntent.getBroadcast(context, 31,
                new Intent(context, RemindersWidgetProvider.class).setAction(ACTION_MIDNIGHT),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static RemoteViews build(Context context) {
        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.widget_reminders);
        int today = ReminderBuckets.group(load(context), System.currentTimeMillis(), ZoneId.systemDefault())
                .get(ReminderBuckets.TODAY).size();
        v.setViewVisibility(R.id.reminders_badge, today == 0 ? View.GONE : View.VISIBLE);
        v.setTextViewText(R.id.reminders_badge, today > 99 ? "99+" : String.valueOf(today));
        v.setContentDescription(R.id.reminders_icon, context.getString(R.string.reminders_icon, today));
        v.setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(context, 32,
                new Intent(context, RemindersPopupActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        return v;
    }

    /** "Thu, 17 Dec" in the phone's language. */
    static String date(Context context, long at) {
        Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        return DateFormat.format(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), new Date(at)).toString();
    }
}
