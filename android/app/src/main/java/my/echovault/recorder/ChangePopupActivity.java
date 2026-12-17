package my.echovault.recorder;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** "Which meeting moves to Fri, 18 Dec?": each plan that fits, and none of these. Closing it leaves the question waiting. */
public class ChangePopupActivity extends SlidePopupActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.popup_reminders);
        setFinishOnTouchOutside(true);
        findViewById(R.id.popup_close).setOnClickListener(v -> finish());
        fill();
        show(savedInstanceState);
    }

    /** One question at a time. */
    private void fill() {
        LinearLayout rows = findViewById(R.id.popup_rows);
        rows.removeAllViews();
        List<JSONObject> open = ChangeQuestions.open(this);
        TextView title = findViewById(R.id.popup_title), said = findViewById(R.id.popup_date);
        if (open.isEmpty()) {
            title.setText(R.string.change_title);
            said.setText(R.string.review_none);
            return;
        }
        JSONObject q = open.get(0);
        title.setText(q.optString("question"));
        said.setText(getString(R.string.change_said, q.optString("said")));
        JSONArray options = q.optJSONArray("options");
        for (int i = 0; options != null && i < options.length(); i++) {
            JSONObject o = options.optJSONObject(i);
            if (o == null) continue;
            String name = o.optString("title");
            row(rows, name.isEmpty() ? getString(R.string.reminders_untitled) : name, o.optString("when"), () -> pick(q, o));
        }
        row(rows, getString(R.string.change_none), "", () -> pick(q, null));
    }

    private void row(LinearLayout rows, String title, String when, Runnable tap) {
        View v = getLayoutInflater().inflate(R.layout.popup_choice, rows, false);
        ((TextView) v.findViewById(R.id.choice_title)).setText(title);
        TextView w = v.findViewById(R.id.choice_when);
        w.setText(when);
        w.setVisibility(when.isEmpty() ? View.GONE : View.VISIBLE);
        v.setOnClickListener(x -> tap.run());
        rows.addView(v);
    }

    private void pick(JSONObject q, JSONObject option) {
        ChangeQuestions.answer(getApplicationContext(), q, option);
        String to = option == null ? "" : option.optString("to");
        Toast.makeText(this, option == null ? getString(R.string.change_kept)
                : "cancel".equals(q.optString("kind")) ? getString(R.string.change_cancelled)
                : to.isEmpty() ? getString(R.string.change_off) : getString(R.string.change_moved, to), Toast.LENGTH_LONG).show();
        if (ChangeQuestions.open(this).isEmpty()) finish();
        else fill();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        fill();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (isChangingConfigurations()) return;
        leaving = true; // nobody sees it: no slide
        finish();
    }
}
