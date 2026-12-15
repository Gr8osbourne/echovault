package my.echovault.recorder;

import android.Manifest;
import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Setup screen: allow the mic once, add the widget, and a plain Record button. */
public class MainActivity extends Activity {
    private static final int REQ_PERMS = 1;
    private static final int CANVAS = 0xFF0B0D10;
    private static final int SURFACE = 0xFF151921;
    private static final int BORDER = 0xFF232936;
    private static final int TEXT = 0xFFF4F6F8;
    private static final int MUTED = 0xFF8B93A1;
    private static final int CORAL = 0xFFFF5A36;
    private static final int CYAN = 0xFF38BDF8;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private Button allowBtn;
    private Button recordBtn;
    private Button widgetBtn;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        RecorderService.createChannels(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(CANVAS);
        scroll.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        col.setPadding(pad, pad, pad, pad);
        scroll.addView(col);

        TextView title = text("EchoVault Recorder", 22, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(title);
        col.addView(text("Tap the home-screen widget to record a note with nothing opening. Tap it again to stop. "
                + "Notes are saved in " + RecorderService.folder() + ".", 14, MUTED), spaced(8));

        status = text("", 15, TEXT);
        col.addView(status, spaced(20));

        allowBtn = button("Allow microphone", CYAN);
        allowBtn.setOnClickListener(v -> askPermissions());
        col.addView(allowBtn, spaced(16));

        widgetBtn = button("Add widget to home screen", CYAN);
        widgetBtn.setOnClickListener(v -> pinWidget());
        col.addView(widgetBtn, spaced(12));

        recordBtn = button("Record", CORAL);
        recordBtn.setOnClickListener(v -> toggleRecording());
        col.addView(recordBtn, spaced(12));

        TextView how = text("Getting notes into EchoVault\n\n"
                + "1. After a note is saved, tap \"Send to EchoVault\" in the notification and pick EchoVault "
                + "(works when EchoVault is installed on the home screen).\n\n"
                + "2. Or open EchoVault, tap Import, and pick the files in " + RecorderService.folder()
                + ". Notes already imported are skipped.\n\n"
                + "Then tap Upgrade Queued in EchoVault to transcribe them with Whisper.", 14, MUTED);
        col.addView(how, spaced(28));

        applyInsets(scroll);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(tick);
        RecordWidgetProvider.updateAll(this);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    private void refresh() {
        boolean mic = RecordWidgetProvider.hasMic(this);
        boolean recording = RecorderService.isRecording();
        allowBtn.setVisibility(mic ? View.GONE : View.VISIBLE);
        recordBtn.setEnabled(mic);
        if (!mic) {
            status.setText("Step 1: allow the microphone so the widget can record.");
        } else if (recording) {
            long secs = (SystemClock.elapsedRealtime() - RecorderService.startedElapsed()) / 1000;
            status.setText(String.format(java.util.Locale.US, "Recording… %d:%02d", secs / 60, secs % 60));
        } else {
            status.setText("Ready. Add the widget, then tap it to record.");
        }
        recordBtn.setText(recording ? "Stop and save" : "Record");
    }

    private void askPermissions() {
        List<String> perms = new ArrayList<>();
        perms.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS);
        requestPermissions(perms.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        RecordWidgetProvider.updateAll(this);
        refresh();
        if (!RecordWidgetProvider.hasMic(this)) {
            Toast.makeText(this, "Without the microphone the widget can't record. You can allow it in Settings > Apps.", Toast.LENGTH_LONG).show();
        }
    }

    private void toggleRecording() {
        String action = RecorderService.isRecording() ? RecorderService.ACTION_STOP : RecorderService.ACTION_START;
        startForegroundService(RecorderService.intent(this, action));
        handler.postDelayed(this::refresh, 400);
    }

    private void pinWidget() {
        AppWidgetManager mgr = getSystemService(AppWidgetManager.class);
        if (mgr != null && mgr.isRequestPinAppWidgetSupported()) {
            mgr.requestPinAppWidget(new ComponentName(this, RecordWidgetProvider.class), null, null);
        } else {
            Toast.makeText(this, "Long-press the home screen, tap Widgets, and find EchoVault Recorder.", Toast.LENGTH_LONG).show();
        }
    }

    private void applyInsets(View root) {
        final int base = dp(0);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottom, left, right;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                top = i.top; bottom = i.bottom; left = i.left; right = i.right;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            v.setPadding(base + left, base + top, base + right, base + bottom);
            return insets;
        });
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private Button button(String label, int accent) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(TEXT);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(SURFACE);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(2), accent);
        b.setBackground(bg);
        b.setMinHeight(dp(52));
        return b;
    }

    private LinearLayout.LayoutParams spaced(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
