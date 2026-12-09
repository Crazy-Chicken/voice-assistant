package com.opencode.voice;

import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/** Full diff viewer for file write confirmations. */
public class DiffActivity extends AppCompatActivity {
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_DIFF = "diff";

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        setTheme(ThemeManager.themeRes(this));
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
    }

    private LinearLayout buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(ThemeManager.background(this));
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(getIntent().getStringExtra(EXTRA_TITLE) == null
                ? "Diff" : getIntent().getStringExtra(EXTRA_TITLE));
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ThemeManager.color(this, R.color.text));
        top.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(this);
        close.setText("Закрыть");
        close.setTextSize(13);
        close.setTypeface(Typeface.DEFAULT_BOLD);
        close.setTextColor(ThemeManager.color(this, R.color.primary));
        close.setPadding(pad, pad / 2, 0, pad / 2);
        close.setOnClickListener(v -> finish());
        top.addView(close);
        root.addView(top);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        TextView diff = new TextView(this);
        diff.setTypeface(Typeface.MONOSPACE);
        diff.setTextSize(11);
        diff.setTextIsSelectable(true);
        diff.setLineSpacing(2f, 1f);
        diff.setText(colorize(getIntent().getStringExtra(EXTRA_DIFF)));
        diff.setPadding(0, pad, 0, pad);
        scroll.addView(diff, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(pad + bars.left, pad + bars.top,
                    pad + bars.right, pad + bars.bottom);
            return insets;
        });
        return root;
    }

    private CharSequence colorize(String text) {
        String value = text == null ? "" : text;
        SpannableStringBuilder out = new SpannableStringBuilder();
        for (String line : value.split("\n", -1)) {
            int lineStart = out.length();
            out.append(line).append('\n');
            int color;
            if (line.startsWith("+")) {
                color = ThemeManager.color(this, R.color.primary);
            } else if (line.startsWith("-")) {
                color = ThemeManager.color(this, R.color.error);
            } else {
                color = ThemeManager.color(this, R.color.text_muted);
            }
            out.setSpan(new ForegroundColorSpan(color), lineStart, out.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out;
    }
}
