package com.opencode.voice;

import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.Spannable;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Minimal text file editor with backup and one-click undo. */
public class FileEditorActivity extends AppCompatActivity {
    public static final String EXTRA_URI = "uri";
    public static final String EXTRA_NAME = "name";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private EditText editor;
    private TextView status;
    private TextView undoButton;
    private String uri = "";
    private String name = "file";
    private String lastBackupId = "";
    private boolean highlighting = false;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        setTheme(ThemeManager.themeRes(this));
        super.onCreate(savedInstanceState);
        uri = getIntent().getStringExtra(EXTRA_URI);
        name = getIntent().getStringExtra(EXTRA_NAME);
        if (uri == null) uri = "";
        if (name == null || name.isEmpty()) name = "file";
        setContentView(buildUi());
        load();
    }

    private LinearLayout buildUi() {
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(ThemeManager.background(this));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(pad, pad, pad, pad / 2);
        TextView title = new TextView(this);
        title.setText(name);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ThemeManager.color(this, R.color.text));
        title.setMaxLines(1);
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
        actions.setPadding(pad, 0, pad, pad / 2);
        TextView save = new TextView(this);
        save.setText("Сохранить");
        save.setTextSize(13);
        save.setTypeface(Typeface.DEFAULT_BOLD);
        save.setTextColor(ThemeManager.color(this, R.color.primary));
        save.setPadding(0, pad / 2, pad, pad / 2);
        save.setOnClickListener(v -> save());
        actions.addView(save);
        undoButton = new TextView(this);
        undoButton.setText("Отменить");
        undoButton.setTextSize(13);
        undoButton.setTypeface(Typeface.DEFAULT_BOLD);
        undoButton.setTextColor(ThemeManager.color(this, R.color.text_muted));
        undoButton.setPadding(pad, pad / 2, pad, pad / 2);
        undoButton.setEnabled(false);
        undoButton.setOnClickListener(v -> undo());
        actions.addView(undoButton);
        status = new TextView(this);
        status.setTextSize(11);
        status.setTextColor(ThemeManager.color(this, R.color.text_muted));
        status.setPadding(pad / 2, 0, 0, 0);
        actions.addView(status, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(actions);

        editor = new EditText(this);
        editor.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setTextSize(13);
        editor.setTextColor(ThemeManager.color(this, R.color.text));
        editor.setBackgroundColor(ThemeManager.color(this, R.color.surface));
        editor.setPadding(pad, pad, pad, pad);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setMinLines(8);
        editor.setHorizontallyScrolling(false);
        editor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (!highlighting) applyHighlight(s);
            }
        });
        root.addView(editor, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(pad + bars.left, pad + bars.top,
                    pad + bars.right, Math.max(pad + bars.bottom, ime.bottom));
            return insets;
        });
        return root;
    }

    private void load() {
        if (uri.isEmpty()) {
            status.setText("Нет файла");
            return;
        }
        status.setText("Загрузка…");
        executor.execute(() -> {
            try {
                String text = FileTools.readEditableText(this, uri);
                mainHandler.post(() -> {
                    editor.setText(text);
                    status.setText("");
                });
            } catch (Exception e) {
                mainHandler.post(() -> status.setText(e.getMessage() == null
                        ? "Ошибка чтения" : e.getMessage()));
            }
        });
    }

    private void save() {
        String text = editor.getText() == null ? "" : editor.getText().toString();
        status.setText("Сохранение…");
        executor.execute(() -> {
            try {
                FileTools.WriteInfo info = FileTools.writeText(this, uri, text);
                mainHandler.post(() -> {
                    lastBackupId = info.backupId;
                    status.setText("Сохранено");
                    undoButton.setEnabled(!lastBackupId.isEmpty());
                    undoButton.setTextColor(ThemeManager.color(this, R.color.primary));
                });
            } catch (Exception e) {
                mainHandler.post(() -> status.setText(e.getMessage() == null
                        ? "Ошибка сохранения" : e.getMessage()));
            }
        });
    }

    private void undo() {
        if (lastBackupId.isEmpty()) return;
        String backup = lastBackupId;
        status.setText("Отмена…");
        executor.execute(() -> {
            try {
                FileTools.restoreBackup(this, backup);
                String text = FileTools.readEditableText(this, uri);
                mainHandler.post(() -> {
                    editor.setText(text);
                    lastBackupId = "";
                    undoButton.setEnabled(false);
                    undoButton.setTextColor(ThemeManager.color(this, R.color.text_muted));
                    status.setText("Изменение отменено");
                });
            } catch (Exception e) {
                mainHandler.post(() -> status.setText(e.getMessage() == null
                        ? "Ошибка отмены" : e.getMessage()));
            }
        });
    }

    private void applyHighlight(Editable text) {
        if (text == null || text.length() > 120_000) return;
        highlighting = true;
        try {
            ForegroundColorSpan[] old = text.getSpans(0, text.length(),
                    ForegroundColorSpan.class);
            for (ForegroundColorSpan span : old) text.removeSpan(span);
            String value = text.toString();
            String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
            int primary = ThemeManager.color(this, R.color.primary);
            int muted = ThemeManager.color(this, R.color.text_muted);
            if (lower.endsWith(".md") || lower.endsWith(".markdown")) {
                color(text, "(?m)^#{1,6}\\s+.*$", primary);
                color(text, "\\*\\*[^*\\n]+\\*\\*", primary);
                color(text, "`[^`\\n]+`", muted);
                color(text, "\\[[^\\]]+\\]\\([^\\)]+\\)", muted);
            } else if (lower.endsWith(".json")) {
                color(text, "\"([^\"\\\\]|\\\\.)*\"\\s*:", primary);
                color(text, "\\b(true|false|null)\\b", muted);
            } else if (lower.endsWith(".java") || lower.endsWith(".kt")
                    || lower.endsWith(".js") || lower.endsWith(".ts")
                    || lower.endsWith(".py") || lower.endsWith(".sh")) {
                color(text, "(?m)//.*$", muted);
                color(text, "(?s)/\\*.*?\\*/", muted);
                color(text, "\\b(public|private|protected|class|interface|enum|extends|"
                        + "implements|static|final|void|int|long|double|float|boolean|"
                        + "String|var|val|fun|if|else|for|while|return|new|try|catch|"
                        + "import|package|def|import|from|function|const|let)\\b", primary);
            } else if (lower.endsWith(".xml") || lower.endsWith(".html")) {
                color(text, "</?[\\w:.-]+", primary);
                color(text, "(?m)<!--.*?-->", muted);
            } else if (lower.endsWith(".yml") || lower.endsWith(".yaml")) {
                color(text, "(?m)^\\s*[\\w.-]+\\s*:", primary);
            }
        } catch (Exception ignored) {
            // highlighting must not break editing
        } finally {
            highlighting = false;
        }
    }

    private void color(Editable text, String regex, int color) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        while (matcher.find()) {
            if (matcher.start() >= matcher.end()) continue;
            text.setSpan(new ForegroundColorSpan(color), matcher.start(), matcher.end(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}
