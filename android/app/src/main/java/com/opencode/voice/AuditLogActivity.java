package com.opencode.voice;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Viewer and share sheet for the agent audit log. */
public class AuditLogActivity extends AppCompatActivity {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private TextView logView;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        setTheme(ThemeManager.themeRes(this));
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        load();
    }

    private LinearLayout buildUi() {
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(ThemeManager.background(this));
        root.setPadding(pad, pad, pad, pad);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Журнал агента");
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ThemeManager.color(this, R.color.text));
        top.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(this);
        close.setText("Закрыть");
        close.setTextSize(13);
        close.setTypeface(Typeface.DEFAULT_BOLD);
        close.setTextColor(ThemeManager.color(this, R.color.text_muted));
        close.setPadding(pad / 2, pad / 2, 0, pad / 2);
        close.setOnClickListener(v -> finish());
        top.addView(close);
        root.addView(top);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(0, pad / 2, 0, pad / 2);
        TextView share = new TextView(this);
        share.setText("Поделиться");
        share.setTextSize(13);
        share.setTypeface(Typeface.DEFAULT_BOLD);
        share.setTextColor(ThemeManager.color(this, R.color.primary));
        share.setPadding(0, pad / 2, pad, pad / 2);
        share.setOnClickListener(v -> share());
        actions.addView(share);
        TextView clear = new TextView(this);
        clear.setText("Очистить");
        clear.setTextSize(13);
        clear.setTextColor(ThemeManager.color(this, R.color.error));
        clear.setPadding(pad, pad / 2, pad, pad / 2);
        clear.setOnClickListener(v -> confirmClear());
        actions.addView(clear);
        root.addView(actions);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(11);
        logView.setTextIsSelectable(true);
        logView.setLineSpacing(2f, 1f);
        logView.setTextColor(ThemeManager.color(this, R.color.text));
        logView.setPadding(0, pad, 0, pad);
        scroll.addView(logView, new ScrollView.LayoutParams(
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

    private void load() {
        logView.setText("Загрузка…");
        executor.execute(() -> {
            String text = AgentAuditLog.read(this);
            mainHandler.post(() -> logView.setText(text));
        });
    }

    private void share() {
        String text = logView.getText() == null ? "" : logView.getText().toString();
        if (text.isEmpty()) return;
        Intent intent = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Журнал агента Voice Assistant")
                .putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(intent, "Поделиться журналом"));
    }

    private void confirmClear() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Очистить журнал?")
                .setMessage("Записи действий агента будут удалены.")
                .setPositiveButton("Очистить", (dialog, which) -> {
                    AgentAuditLog.clear(this);
                    logView.setText("Журнал пуст.");
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}
