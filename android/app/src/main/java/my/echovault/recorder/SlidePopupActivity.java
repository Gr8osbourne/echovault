package my.echovault.recorder;

import android.app.Activity;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;

/** A floating window that, opened from the Reminders window, slides up over it and back down to it. */
abstract class SlidePopupActivity extends Activity {
    /** The Reminders window's height: at least as tall, so it's fully covered. */
    static final String EXTRA_HEIGHT = "height";
    private static final int SLIDE_MS = 220;

    boolean overReminders = false;
    boolean leaving = false;

    /** Sets the window's size once its rows are in, and slides it up when it's over Reminders. */
    void show(Bundle savedInstanceState) {
        overReminders = getIntent().hasExtra(EXTRA_HEIGHT);
        DisplayMetrics m = getResources().getDisplayMetrics();
        int width = Math.min(Math.round(m.widthPixels * 0.92f), Math.round(420 * m.density));
        int max = Math.round(m.heightPixels * 0.75f);
        View content = ((ViewGroup) findViewById(android.R.id.content)).getChildAt(0);
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = Math.max(Math.min(max, content.getMeasuredHeight()), Math.min(max, getIntent().getIntExtra(EXTRA_HEIGHT, 0)));
        getWindow().setLayout(width, height);
        if (!overReminders) return;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); // Reminders already dims the screen
        if (savedInstanceState != null) return;
        View window = getWindow().getDecorView();
        window.setTranslationY(height);
        window.animate().translationY(0).setDuration(SLIDE_MS).setInterpolator(new DecelerateInterpolator());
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
}
