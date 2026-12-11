package com.opencode.voice;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;

import rikka.shizuku.Shizuku;

/** Manual developer console. It uses the same Shizuku backend as terminal_exec. */
public final class TerminalActivity extends AppCompatActivity implements TerminalManager.Listener {
    private static final int REQ_SHIZUKU_PERMISSION = 7402;
    private static final int MAX_VIEW_CHARS = 180_000;

    private final List<String> history = new ArrayList<>();
    private int historyIndex = -1;

    private TerminalManager manager;
    private TextView outputView;
    private TextView statusView;
    private EditText commandInput;
    private MaterialButton runButton;
    private MaterialButton stopButton;
    private ScrollView outputScroll;
    private boolean started;
    private boolean commandRunning;

    private final Shizuku.OnRequestPermissionResultListener permissionListener =
            (requestCode, grantResult) -> {
                if (requestCode != REQ_SHIZUKU_PERMISSION) return;
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    openSession();
                } else {
                    setStatus("Разрешение Shizuku отклонено");
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeManager.themeRes(this));
        super.onCreate(savedInstanceState);
        manager = TerminalManager.get(this);
        Shizuku.addRequestPermissionResultListener(permissionListener);
        buildUi();
        if (!manifestEnabled()) {
            setStatus("Сначала включи терминал в Настройках → Разработчик");
            append("[терминал выключен]\n");
            runButton.setEnabled(false);
            return;
        }
        requestPermissionOrOpen();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (manager != null) manager.closeManual();
        super.onDestroy();
    }

    private boolean manifestEnabled() {
        return TerminalPreferences.isEnabled(this);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(ThemeManager.background(this));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(10), dp(12), dp(4));
        MaterialButton back = new MaterialButton(this);
        back.setText("←");
        back.setTextSize(22);
        back.setAllCaps(false);
        back.setMinWidth(0);
        back.setMinHeight(0);
        back.setPadding(0, 0, 0, 0);
        back.setBackgroundColor(0x00000000);
        back.setTextColor(ThemeManager.color(this, R.color.text));
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));

        TextView title = new TextView(this);
        title.setText("Терминал");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ThemeManager.color(this, R.color.text));
        title.setPadding(dp(4), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(header);

        statusView = new TextView(this);
        statusView.setTextSize(12);
        statusView.setTextColor(ThemeManager.color(this, R.color.text_muted));
        statusView.setPadding(dp(64), 0, dp(16), dp(6));
        root.addView(statusView);

        outputView = new TextView(this);
        outputView.setTextSize(12);
        outputView.setTypeface(Typeface.MONOSPACE);
        outputView.setTextColor(ThemeManager.color(this, R.color.text));
        outputView.setTextIsSelectable(true);
        outputView.setPadding(dp(12), dp(8), dp(12), dp(8));
        outputView.setText("Добро пожаловать в локальный shell.\n"
                + "Это UID shell, не root. Рабочая папка: "
                + TerminalPreferences.workspacePath(this) + "\n\n");
        outputScroll = new ScrollView(this);
        outputScroll.setFillViewport(true);
        outputScroll.addView(outputView);
        root.addView(outputScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(12), dp(6), dp(12), dp(12));

        commandInput = new EditText(this);
        commandInput.setSingleLine(true);
        commandInput.setTextSize(14);
        commandInput.setTypeface(Typeface.MONOSPACE);
        commandInput.setTextColor(ThemeManager.color(this, R.color.text));
        commandInput.setHintTextColor(ThemeManager.color(this, R.color.text_muted));
        commandInput.setHint("команда");
        commandInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        commandInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        commandInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                executeCurrent();
                return true;
            }
            return false;
        });
        commandInput.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                showHistory(-1);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                showHistory(1);
                return true;
            }
            return false;
        });
        controls.addView(commandInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        runButton = button("Выполнить", true);
        runButton.setOnClickListener(v -> executeCurrent());
        buttons.addView(runButton, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        stopButton = button("Стоп", false);
        stopButton.setOnClickListener(v -> {
            if (!commandRunning) {
                setStatus("Перезапускаю shell…");
                started = false;
                manager.startManual(this);
                return;
            }
            manager.stopManual();
            setStatus("Останавливаю команду…");
        });
        buttons.addView(stopButton, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        controls.addView(buttons);

        LinearLayout utility = new LinearLayout(this);
        utility.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton clear = button("Очистить", false);
        clear.setOnClickListener(v -> {
            outputView.setText("");
            setStatus("Готов");
        });
        utility.addView(clear, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        MaterialButton historyButton = button("История", false);
        historyButton.setOnClickListener(v -> showHistoryDialog());
        utility.addView(historyButton, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        controls.addView(utility);
        root.addView(controls, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(0, bars.top, 0, Math.max(bars.bottom, ime.bottom));
            return insets;
        });
        setContentView(root);
    }

    private MaterialButton button(String text, boolean primary) {
        MaterialButton button = new MaterialButton(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setCornerRadius(dp(14));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                ThemeManager.color(this, primary ? R.color.primary : R.color.surface_high)));
        button.setTextColor(ThemeManager.color(this,
                primary ? R.color.on_primary : R.color.text));
        if (!primary) {
            button.setStrokeColor(android.content.res.ColorStateList.valueOf(
                    ThemeManager.color(this, R.color.outline)));
            button.setStrokeWidth(dp(1));
        }
        return button;
    }

    private void requestPermissionOrOpen() {
        if (!Shizuku.pingBinder()) {
            setStatus("Shizuku не запущен. Включи Wireless debugging и запусти Shizuku.");
            append("[Shizuku недоступен]\n");
            runButton.setEnabled(false);
            return;
        }
        try {
            if (Shizuku.getUid() != 2000) {
                setStatus("Shizuku запущен не с ADB shell (UID "
                        + Shizuku.getUid() + "). Этот режим не поддерживает root.");
                append("[root не поддерживается]\n");
                runButton.setEnabled(false);
                return;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                setStatus("Жду разрешение Shizuku…");
                Shizuku.requestPermission(REQ_SHIZUKU_PERMISSION);
                return;
            }
            openSession();
        } catch (Throwable error) {
            setStatus("Ошибка Shizuku: " + error.getMessage());
        }
    }

    private void openSession() {
        if (started) return;
        started = true;
        runButton.setEnabled(false);
        setStatus("Открываю shell…");
        manager.startManual(this);
    }

    private void executeCurrent() {
        if (commandInput == null) return;
        String command = commandInput.getText().toString().trim();
        if (command.isEmpty()) return;
        commandInput.setText("");
        history.remove(command);
        history.add(0, command);
        historyIndex = -1;
        append("$ " + command + "\n");
        if (looksDestructive(command)) {
            append("[!] Похоже на потенциально опасную команду: она может изменить файлы, "
                    + "настройки или состояние приложений.\n");
        }
        commandRunning = true;
        runButton.setEnabled(false);
        stopButton.setEnabled(true);
        setStatus("Выполняется…");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        manager.executeManual(command, 120_000, this);
    }

    private void showHistory(int direction) {
        if (history.isEmpty()) return;
        historyIndex = Math.max(0, Math.min(history.size() - 1, historyIndex + direction));
        commandInput.setText(history.get(historyIndex));
        commandInput.setSelection(commandInput.length());
    }

    private void showHistoryDialog() {
        List<TerminalRun> runs = AppDatabase.get(this).loadTerminalRuns(50);
        if (runs.isEmpty()) {
            new AlertDialog.Builder(this).setMessage("История пуста").show();
            return;
        }
        StringBuilder text = new StringBuilder();
        for (TerminalRun run : runs) {
            text.append(run.exitCode >= 0 ? "[" + run.exitCode + "] " : "[?] ")
                    .append(run.command).append('\n');
        }
        new AlertDialog.Builder(this)
                .setTitle("История терминала")
                .setMessage(text.toString().trim())
                .setPositiveButton("Закрыть", null)
                .show();
    }

    private void append(String text) {
        String current = outputView.getText().toString();
        String combined = current + text;
        if (combined.length() > MAX_VIEW_CHARS) {
            combined = combined.substring(combined.length() - MAX_VIEW_CHARS);
        }
        outputView.setText(combined);
        outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void setStatus(String text) {
        statusView.setText(text);
    }

    @Override
    public void onReady() {
        started = true;
        runButton.setEnabled(true);
        setStatus("Готов · " + manager.startCwd());
    }

    @Override
    public void onOutput(String stream, String chunk) {
        append(stripAnsi(chunk));
    }

    @Override
    public void onExit(int exitCode, int durationMs, boolean truncated, String cwd) {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        commandRunning = false;
        runButton.setEnabled(true);
        stopButton.setEnabled(false);
        StringBuilder line = new StringBuilder();
        line.append("[exit ").append(exitCode);
        if (cwd != null && !cwd.isEmpty()) line.append(" · ").append(cwd);
        line.append("]\n");
        if (truncated) line.append("[вывод обрезан]\n");
        append(line.toString());
        setStatus("Готов" + (cwd == null || cwd.isEmpty() ? "" : " · " + cwd));
        if (exitCode == 130 && !isFinishing() && !isDestroyed()) {
            setStatus("Перезапускаю shell…");
            started = false;
            manager.startManual(this);
        }
    }

    @Override
    public void onError(String message) {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        commandRunning = false;
        append("[ошибка] " + message + "\n");
        runButton.setEnabled(true);
        stopButton.setEnabled(false);
        setStatus(message == null ? "Ошибка" : message);
        if (message != null && message.contains("Сессия терминала")
                && !isFinishing() && !isDestroyed()) {
            started = false;
            setStatus("Открываю новую сессию…");
            manager.startManual(this);
        }
    }

    @Override
    public void onDisconnected() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        started = false;
        runButton.setEnabled(false);
        stopButton.setEnabled(false);
        append("[Shizuku отключился]\n");
        setStatus("Shizuku отключился; открой терминал заново после запуска Shizuku.");
    }

    private static String stripAnsi(String value) {
        if (value == null) return "";
        return value.replaceAll("\u001B\\[[;\\d?]*[ -/]*[@-~]", "");
    }

    private static boolean looksDestructive(String command) {
        if (command == null) return false;
        String text = command.toLowerCase(java.util.Locale.ROOT);
        return text.contains("reboot") || text.contains("pm uninstall")
                || text.contains("pm clear") || text.contains("settings put")
                || text.contains("rm -rf") || text.contains(" rm -r ")
                || text.contains("dd if=") || text.contains("mkfs")
                || text.contains("am force-stop") || text.contains("stop ");
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
