package my.echovault.recorder;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Paint;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.util.DisplayMetrics;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.ZoneId;
import java.util.Date;
import java.util.List;

/**
 * The floating list the Reminders icon opens: five groups, a tick box on each note. It closes on a
 * tap outside, Back or ✕. A ticked note stays, struck through, until the list closes, so a wrong tap
 * can be undone.
 */
public class RemindersPopupActivity extends Activity {
    private static final int[] HEADINGS = {
            R.string.reminders_today, R.string.reminders_tomorrow, R.string.reminders_two_days,
            R.string.reminders_week, R.string.reminders_month
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.popup_reminders);
        setFinishOnTouchOutside(true);
        findViewById(R.id.popup_close).setOnClickListener(v -> finish());
        fill();
        size();
    }

    private boolean showingOver = false; // another window is on top of this one

    @Override
    protected void onResume() {
        super.onResume();
        if (!showingOver) return;
        // Back from the notes with no time or a question: something may have moved, so fill the list again.
        showingOver = false;
        ((ViewGroup) findViewById(R.id.popup_rows)).removeAllViews();
        fill();
        size();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Always start fresh next time (but live through a rotation).
        if (!isChangingConfigurations()) finish();
    }

    /** As tall as the list needs, up to three quarters of the screen. */
    private void size() {
        DisplayMetrics m = getResources().getDisplayMetrics();
        int width = Math.min(Math.round(m.widthPixels * 0.92f), Math.round(420 * m.density));
        int max = Math.round(m.heightPixels * 0.75f);
        View content = ((ViewGroup) findViewById(android.R.id.content)).getChildAt(0);
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        getWindow().setLayout(width, content.getMeasuredHeight() > max ? max : ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void fill() {
        long now = System.currentTimeMillis();
        ((TextView) findViewById(R.id.popup_date)).setText(RemindersWidgetProvider.date(this, now));
        LinearLayout rows = findViewById(R.id.popup_rows);
        LayoutInflater inflater = getLayoutInflater();

        if (!RemindersWidgetProvider.hasList(this)) {
            View v = inflater.inflate(R.layout.popup_heading, rows, false);
            ((TextView) v.findViewById(R.id.heading_label)).setText(R.string.reminders_open_once);
            v.setOnClickListener(x -> open(RemindersWidgetProvider.OPEN_AGENDA));
            rows.addView(v);
            return;
        }
        toConfirm(inflater, rows);
        List<List<ReminderBuckets.Note>> groups =
                ReminderBuckets.group(RemindersWidgetProvider.load(this), now, ZoneId.systemDefault());
        for (int b = 0; b < groups.size(); b++) {
            List<ReminderBuckets.Note> notes = groups.get(b);
            View v = inflater.inflate(R.layout.popup_heading, rows, false);
            ((TextView) v.findViewById(R.id.heading_label)).setText(HEADINGS[b]);
            TextView count = v.findViewById(R.id.heading_count);
            int[] left = {notes.size()};
            showCount(count, left[0]);
            rows.addView(v);
            for (ReminderBuckets.Note n : notes) rows.addView(note(inflater, rows, b, n, count, left));
        }
        rows.addView(noTime(inflater, rows));
    }

    /** One line at the end: how many notes have no time, and the way to them. */
    private View noTime(LayoutInflater inflater, ViewGroup rows) {
        int n = WeeklyReview.all(this).size();
        View v = inflater.inflate(R.layout.popup_no_time, rows, false);
        ((TextView) v.findViewById(R.id.no_time_count)).setText(n == 0 ? getString(R.string.reminders_none) : n + "  ›");
        if (n > 0) {
            v.setOnClickListener(x -> {
                slideOver(new Intent(this, ReviewPopupActivity.class).putExtra(ReviewPopupActivity.EXTRA_ALL, true));
            });
        } else {
            v.setBackground(null);
        }
        return v;
    }

    /** First line, only when there's a question: "1 to confirm", about a changed plan. */
    private void toConfirm(LayoutInflater inflater, ViewGroup rows) {
        int n = ChangeQuestions.open(this).size();
        if (n == 0) return;
        View v = inflater.inflate(R.layout.popup_no_time, rows, false);
        v.findViewById(R.id.no_time_line).setVisibility(View.GONE);
        ((TextView) v.findViewById(R.id.no_time_label)).setText(getString(R.string.change_waiting, n));
        ((TextView) v.findViewById(R.id.no_time_count)).setText("›");
        v.setOnClickListener(x -> slideOver(new Intent(this, ChangePopupActivity.class)));
        rows.addView(v);
    }

    /** It slides up over this window, which stays underneath and is there again when it closes. */
    private void slideOver(Intent window) {
        showingOver = true;
        startActivity(window.putExtra(SlidePopupActivity.EXTRA_HEIGHT, getWindow().getDecorView().getHeight()));
        overridePendingTransition(0, 0);
    }

    private void showCount(TextView count, int left) {
        count.setText(left == 0 ? getString(R.string.reminders_none) : String.valueOf(left));
    }

    private View note(LayoutInflater inflater, ViewGroup rows, int bucket, ReminderBuckets.Note n, TextView count, int[] left) {
        View v = inflater.inflate(R.layout.popup_note, rows, false);
        String title = n.title.isEmpty() ? getString(R.string.reminders_untitled) : n.title;
        String when = n.allDay ? getString(R.string.reminders_all_day) : DateFormat.getTimeFormat(this).format(new Date(n.at));
        // The first three headings already say which day it is.
        if (bucket >= ReminderBuckets.WEEK) when = RemindersWidgetProvider.date(this, n.at) + " · " + when;
        TextView titleView = v.findViewById(R.id.note_title);
        titleView.setText(title);
        ((TextView) v.findViewById(R.id.note_when)).setText(n.place.isEmpty() ? when : when + " · " + n.place);
        v.findViewById(R.id.note_open).setOnClickListener(x -> open(n.id));

        CheckBox done = v.findViewById(R.id.note_done);
        done.setSaveEnabled(false); // every row has the same view id
        done.setContentDescription(getString(R.string.reminders_done, title));
        done.setOnCheckedChangeListener((box, ticked) -> {
            RemindersWidgetProvider.setDone(this, n.id, ticked);
            int flags = titleView.getPaintFlags();
            titleView.setPaintFlags(ticked ? flags | Paint.STRIKE_THRU_TEXT_FLAG : flags & ~Paint.STRIKE_THRU_TEXT_FLAG);
            titleView.setAlpha(ticked ? 0.6f : 1f);
            left[0] += ticked ? -1 : 1;
            showCount(count, left[0]);
        });
        return v;
    }

    private void open(String what) {
        startActivity(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(RemindersWidgetProvider.EXTRA_OPEN_NOTE, what));
        finish();
    }
}
