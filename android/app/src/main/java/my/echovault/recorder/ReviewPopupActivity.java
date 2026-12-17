package my.echovault.recorder;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.NotificationManager;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.graphics.Paint;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Calendar;
import java.util.Date;
import java.util.List;

/**
 * The floating list the weekly review opens, or with EXTRA_ALL every note with no time (from the
 * Reminders window's "No time yet"): for each note with no time, Done, Set a time or Just keep
 * it. An answered note stays with Undo until the list closes. No answer is fine too: it comes back later.
 */
public class ReviewPopupActivity extends Activity {
    static final String EXTRA_ALL = "all";
    /** The Reminders window's height: at least as tall, so it's fully covered. */
    static final String EXTRA_HEIGHT = "height";
    private static final int MAX_ROWS = 100;
    private static final int SLIDE_MS = 220;

    private boolean overReminders = false;
    private boolean leaving = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.popup_reminders);
        setFinishOnTouchOutside(true);
        ((TextView) findViewById(R.id.popup_title)).setText(R.string.review_title);
        findViewById(R.id.popup_close).setOnClickListener(v -> finish());

        boolean all = overReminders = getIntent().getBooleanExtra(EXTRA_ALL, false);
        List<ReviewPick.Note> notes = all ? WeeklyReview.all(this) : WeeklyReview.current(this);
        ((TextView) findViewById(R.id.popup_date)).setText(notes.isEmpty() ? getString(R.string.review_none)
                : all ? getString(R.string.review_all, notes.size()) : getString(R.string.review_ask));
        LinearLayout rows = findViewById(R.id.popup_rows);
        for (ReviewPick.Note n : notes.subList(0, Math.min(MAX_ROWS, notes.size()))) rows.addView(row(rows, n));

        DisplayMetrics m = getResources().getDisplayMetrics();
        int width = Math.min(Math.round(m.widthPixels * 0.92f), Math.round(420 * m.density));
        int max = Math.round(m.heightPixels * 0.75f);
        View content = ((ViewGroup) findViewById(android.R.id.content)).getChildAt(0);
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = Math.max(Math.min(max, content.getMeasuredHeight()), Math.min(max, getIntent().getIntExtra(EXTRA_HEIGHT, 0)));
        getWindow().setLayout(width, height);

        if (overReminders) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); // Reminders already dims the screen
            if (savedInstanceState == null) {
                View window = getWindow().getDecorView();
                window.setTranslationY(height);
                window.animate().translationY(0).setDuration(SLIDE_MS).setInterpolator(new DecelerateInterpolator());
            }
        }
    }

    /** Over Reminders, ✕, Back and a tap outside slide it down to show Reminders again. */
    @Override
    public void finish() {
        if (!overReminders || leaving) {
            super.finish();
            return;
        }
        leaving = true;
        View window = getWindow().getDecorView();
        window.animate().translationY(window.getHeight()).setDuration(SLIDE_MS).setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    super.finish();
                    overridePendingTransition(0, 0);
                });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent); // the notification was tapped while this is open, or the other way round
        recreate();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (isChangingConfigurations()) return;
        // Everything answered: the notification has done its job.
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && WeeklyReview.current(this).isEmpty()) nm.cancel(WeeklyReview.NOTIFY_ID);
        leaving = true; // nobody sees it: no slide
        finish();
    }

    private View row(ViewGroup rows, ReviewPick.Note n) {
        View v = getLayoutInflater().inflate(R.layout.popup_review, rows, false);
        TextView title = v.findViewById(R.id.review_note);
        title.setText(n.title.isEmpty() ? getString(R.string.reminders_untitled) : n.title);
        title.setOnClickListener(x -> {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(RemindersWidgetProvider.EXTRA_OPEN_NOTE, "note:" + n.id));
            leaving = true;
            finishAffinity(); // Reminders underneath too
        });
        ((TextView) v.findViewById(R.id.review_when)).setText(getString(R.string.review_recorded, RemindersWidgetProvider.date(this, n.created)));
        v.findViewById(R.id.review_done).setOnClickListener(x -> {
            RemindersWidgetProvider.setDone(this, n.id, true);
            answered(v, getString(R.string.review_is_done), true);
        });
        v.findViewById(R.id.review_keep).setOnClickListener(x -> {
            WeeklyReview.keep(this, n.id);
            answered(v, getString(R.string.review_is_kept), false);
        });
        v.findViewById(R.id.review_time).setOnClickListener(x -> pickTime(v, n));
        v.findViewById(R.id.review_undo).setOnClickListener(x -> {
            WeeklyReview.undo(this, n.id);
            answered(v, null, false);
        });
        return v;
    }

    private void answered(View v, String text, boolean strike) {
        v.findViewById(R.id.review_buttons).setVisibility(text == null ? View.VISIBLE : View.GONE);
        v.findViewById(R.id.review_result).setVisibility(text == null ? View.GONE : View.VISIBLE);
        if (text != null) ((TextView) v.findViewById(R.id.review_answer)).setText(text);
        TextView title = v.findViewById(R.id.review_note);
        int flags = title.getPaintFlags();
        title.setPaintFlags(strike ? flags | Paint.STRIKE_THRU_TEXT_FLAG : flags & ~Paint.STRIKE_THRU_TEXT_FLAG);
    }

    /** Day, then time; starts at tomorrow 9:00. */
    private void pickTime(View v, ReviewPick.Note n) {
        Calendar c = Calendar.getInstance();
        c.add(Calendar.DAY_OF_YEAR, 1);
        DatePickerDialog day = new DatePickerDialog(this, (p, y, mo, d) ->
                new TimePickerDialog(this, (t, h, mi) -> {
                    Calendar at = Calendar.getInstance();
                    at.set(y, mo, d, h, mi, 0);
                    at.set(Calendar.MILLISECOND, 0);
                    if (at.getTimeInMillis() <= System.currentTimeMillis()) {
                        Toast.makeText(this, R.string.review_passed, Toast.LENGTH_LONG).show();
                        return;
                    }
                    WeeklyReview.setTime(this, n, at.getTimeInMillis());
                    answered(v, RemindersWidgetProvider.date(this, at.getTimeInMillis()) + " · "
                            + DateFormat.getTimeFormat(this).format(new Date(at.getTimeInMillis())), false);
                }, 9, 0, DateFormat.is24HourFormat(this)).show(),
                c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
        day.getDatePicker().setMinDate(System.currentTimeMillis() - 1000L);
        day.show();
    }
}
