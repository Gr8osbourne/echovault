package my.echovault.recorder;

import android.Manifest;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.view.View;
import android.widget.RemoteViews;

/** One-tap widget: tap to start recording, tap again to stop and save. */
public class RecordWidgetProvider extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) {
            manager.updateAppWidget(id, build(context));
        }
    }

    public static void updateAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        if (manager == null) return;
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, RecordWidgetProvider.class));
        if (ids == null || ids.length == 0) return;
        RemoteViews views = build(context);
        for (int id : ids) {
            manager.updateAppWidget(id, views);
        }
    }

    static boolean hasMic(Context context) {
        return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private static RemoteViews build(Context context) {
        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.widget_record);
        boolean recording = RecorderService.isRecording();
        PendingIntent tap;
        if (!hasMic(context)) {
            // The widget can't ask for the microphone; the app can, once.
            tap = PendingIntent.getActivity(context, 21,
                    new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            v.setImageViewResource(R.id.widget_icon, R.drawable.w_ic_mic);
            v.setTextViewText(R.id.widget_label, context.getString(R.string.widget_setup));
            v.setViewVisibility(R.id.widget_label, View.VISIBLE);
            v.setViewVisibility(R.id.widget_timer, View.GONE);
            v.setInt(android.R.id.background, "setBackgroundResource", R.drawable.widget_bg_idle);
            v.setInt(R.id.widget_icon, "setBackgroundResource", R.drawable.widget_icon_bg_idle);
        } else if (recording) {
            tap = PendingIntent.getForegroundService(context, 22,
                    RecorderService.intent(context, RecorderService.ACTION_STOP),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            // The timer digits sit inside the red circle in the mic's place (v0.19), so nothing moves.
            v.setImageViewResource(R.id.widget_icon, R.drawable.w_blank);
            v.setViewVisibility(R.id.widget_label, View.GONE);
            v.setChronometer(R.id.widget_timer, RecorderService.startedElapsed(), null, true);
            v.setViewVisibility(R.id.widget_timer, View.VISIBLE);
            // Tile keeps its wallpaper colours while recording; only the mic square turns into the red circle.
            v.setInt(android.R.id.background, "setBackgroundResource", R.drawable.widget_bg_idle);
            v.setInt(R.id.widget_icon, "setBackgroundResource", R.drawable.widget_icon_bg_recording);
        } else {
            tap = PendingIntent.getForegroundService(context, 23,
                    RecorderService.intent(context, RecorderService.ACTION_START),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            v.setImageViewResource(R.id.widget_icon, R.drawable.w_ic_mic);
            // v0.16: just a big mic, no "Record" word (it's still the description for screen readers).
            v.setViewVisibility(R.id.widget_label, View.GONE);
            v.setChronometer(R.id.widget_timer, 0L, null, false);
            v.setViewVisibility(R.id.widget_timer, View.GONE);
            v.setInt(android.R.id.background, "setBackgroundResource", R.drawable.widget_bg_idle);
            v.setInt(R.id.widget_icon, "setBackgroundResource", R.drawable.widget_icon_bg_idle);
        }
        v.setOnClickPendingIntent(android.R.id.background, tap);
        return v;
    }
}
