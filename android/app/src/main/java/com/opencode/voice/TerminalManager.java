package com.opencode.voice;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import rikka.shizuku.Shizuku;

/**
 * One shared terminal facade for the manual console and the agent tool.
 * The manual console keeps a persistent shell; the agent gets one-shot shell
 * scripts via `sh -c`. Shizuku must be started with UID 2000; root is denied.
 */
public final class TerminalManager {
    public enum Status {
        DISABLED("Терминал выключен"),
        NO_SHIZUKU("Shizuku не установлен или не запущен"),
        NEEDS_PERMISSION("Нужно разрешение Shizuku"),
        READY("Готов"),
        ROOT("Shizuku запущен с root — режим запрещён"),
        UNSUPPORTED("Нужна версия Shizuku API 10 или новее");

        public final String title;

        Status(String title) {
            this.title = title;
        }
    }

    public interface Listener {
        void onOutput(String stream, String chunk);
        void onExit(int exitCode, int durationMs, boolean truncated, String cwd);
        void onError(String message);
        void onDisconnected();
        default void onReady() {
        }
    }

    private static final int DEFAULT_TIMEOUT_MS = 120_000;
    private static final int MANUAL_MAX_BYTES = 512_000;
    private static final int AGENT_MAX_BYTES = 64_000;
    private static volatile TerminalManager instance;

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Object agentLock = new Object();
    private final ShizukuTerminalBackend backend;

    private volatile Listener manualListener;
    private volatile boolean manualActive;
    private volatile boolean manualCommandRunning;
    private volatile boolean agentRunning;
    private volatile boolean agentShellActive;
    private volatile long manualRunId;

    private TerminalManager(Context context) {
        this.context = context.getApplicationContext();
        this.backend = new ShizukuTerminalBackend(this.context);
        this.backend.setListener(new ShizukuTerminalBackend.Listener() {
            @Override
            public void onOutput(String stream, String chunk) {
                Listener listener = manualListener;
                if (listener != null) listener.onOutput(stream, chunk);
            }

            @Override
            public void onExit(int exitCode, int durationMs, boolean truncated, String cwd) {
                finishManualRun(exitCode, truncated, cwd);
            }

            @Override
            public void onError(String message) {
                failManualRun(message);
            }

            @Override
            public void onDisconnected() {
                manualActive = false;
                manualCommandRunning = false;
                agentShellActive = false;
                Listener listener = manualListener;
                if (listener != null) listener.onDisconnected();
            }
        });
    }

    public static TerminalManager get(Context context) {
        TerminalManager existing = instance;
        if (existing != null) return existing;
        synchronized (TerminalManager.class) {
            existing = instance;
            if (existing == null) {
                existing = new TerminalManager(context);
                instance = existing;
            }
            return existing;
        }
    }

    public Context context() {
        return context;
    }

    public boolean isEnabled() {
        return TerminalPreferences.isEnabled(context);
    }

    public void setEnabled(boolean enabled) {
        TerminalPreferences.setEnabled(context, enabled);
        if (!enabled) {
            PermissionManager.clearTerminalSessionGrants();
            closeManual();
            closeAgentShell();
        }
    }

    public Status status() {
        if (!isEnabled()) return Status.DISABLED;
        if (!Shizuku.pingBinder()) return Status.NO_SHIZUKU;
        try {
            if (Shizuku.isPreV11() || Shizuku.getVersion() < 10) {
                return Status.UNSUPPORTED;
            }
            if (Shizuku.getUid() != 2000) return Status.ROOT;
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                return Status.NEEDS_PERMISSION;
            }
            return Status.READY;
        } catch (Throwable ignored) {
            return Status.NO_SHIZUKU;
        }
    }

    public boolean canUse() {
        return status() == Status.READY;
    }

    public String statusText() {
        Status state = status();
        if (state == Status.READY) {
            return "Готов · shell UID 2000 · " + TerminalPreferences.workspacePath(context);
        }
        if (state == Status.NEEDS_PERMISSION) {
            return "Нужно разрешение Shizuku. Открой Shizuku и разреши Voice Assistant.";
        }
        if (state == Status.NO_SHIZUKU) {
            return "Shizuku не запущен. Включи Wireless debugging и запусти Shizuku.";
        }
        if (state == Status.ROOT) {
            return "Shizuku запущен с root. Этот режим поддерживает только ADB shell.";
        }
        return state.title;
    }

    public String workspacePath() {
        return TerminalPreferences.workspacePath(context);
    }

    public String startCwd() {
        String last = TerminalPreferences.lastCwd(context);
        if (last != null && !last.trim().isEmpty() && new File(last).isDirectory()) {
            return last;
        }
        return workspacePath();
    }

    public void startManual(Listener listener) {
        if (listener == null) return;
        if (!isEnabled()) {
            listener.onError("Сначала включи терминал в Настройках → Разработчик");
            return;
        }
        Status state = status();
        if (state != Status.READY) {
            listener.onError(statusText());
            return;
        }
        if (agentShellActive || agentRunning) {
            listener.onError("Агент использует терминал. Дождись завершения run.");
            return;
        }
        manualListener = listener;
        manualActive = true;
        executor.execute(() -> {
            if (!manualActive) return;
            if (!backend.bind()) {
                manualActive = false;
                listener.onError("Не удалось подключиться к Shizuku UserService");
                return;
            }
            if (!manualActive) {
                backend.unbind();
                return;
            }
            backend.startSession(startCwd(), backendListener());
            mainHandler.post(() -> {
                Listener current = manualListener;
                if (current != null) current.onReady();
            });
        });
    }

    public void executeManual(String command, int timeoutMs, Listener listener) {
        if (listener == null) return;
        if (!manualActive) {
            listener.onError("Сессия терминала не открыта");
            return;
        }
        if (!canUse()) {
            listener.onError(statusText());
            return;
        }
        if (isRootCommand(command)) {
            listener.onError("Root-команды запрещены: этот режим работает только с UID shell");
            return;
        }
        if (manualCommandRunning) {
            listener.onError("Дождись завершения текущей команды");
            return;
        }
        manualListener = listener;
        manualCommandRunning = true;
        long runId = AppDatabase.get(context).beginTerminalRun(command, startCwd());
        manualRunId = runId;
        executor.execute(() -> backend.execute(command,
                clampTimeout(timeoutMs), MANUAL_MAX_BYTES, backendListener()));
    }

    public void stopManual() {
        backend.cancel();
    }

    public void closeManual() {
        manualActive = false;
        manualCommandRunning = false;
        manualListener = null;
        executor.execute(() -> {
            backend.close();
            backend.unbind();
        });
    }

    public boolean isManualActive() {
        return manualActive;
    }

    /** Structured result of an agent shell command. */
    public static final class ShellResult {
        public final int exitCode;
        public final int durationMs;
        public final boolean truncated;
        public final String cwd;
        public final String stdout;
        public final String stderr;
        public final String error;

        ShellResult(int exitCode, int durationMs, boolean truncated, String cwd,
                    String stdout, String stderr, String error) {
            this.exitCode = exitCode;
            this.durationMs = durationMs;
            this.truncated = truncated;
            this.cwd = cwd == null ? "" : cwd;
            this.stdout = stdout == null ? "" : stdout;
            this.stderr = stderr == null ? "" : stderr;
            this.error = error == null ? "" : error;
        }

        static ShellResult error(String message) {
            return new ShellResult(-1, 0, false, "", "", "",
                    message == null || message.isEmpty() ? "Ошибка терминала" : message);
        }

        public boolean completed() {
            return error.isEmpty();
        }

        public boolean ok() {
            return error.isEmpty() && exitCode == 0;
        }

        public String render() {
            if (!error.isEmpty()) return "TOOL_ERROR: " + error;
            StringBuilder out = new StringBuilder();
            out.append("exitCode=").append(exitCode).append('\n');
            out.append("durationMs=").append(durationMs).append('\n');
            if (!cwd.isEmpty()) out.append("cwd=").append(cwd).append('\n');
            if (truncated) out.append("truncated=true\n");
            if (!stdout.isEmpty()) {
                out.append("\nstdout:\n").append(stdout);
            }
            if (!stderr.isEmpty()) {
                out.append("\nstderr:\n").append(stderr);
            }
            return out.toString();
        }
    }

    /**
     * Blocking shell execution used by ToolGateway and terminal-backed device
     * tools. Never call on the main thread.
     */
    public ShellResult runAgentShell(String command, String cwd, int timeoutMs) {
        if (!isEnabled()) return ShellResult.error("терминал выключен");
        if (isRootCommand(command)) {
            return ShellResult.error("root-команды запрещены, разрешён только UID shell");
        }
        if (manualActive) {
            return ShellResult.error("закрой ручной терминал перед запуском команды агента");
        }
        Status state = status();
        if (state != Status.READY) return ShellResult.error(statusText());
        synchronized (agentLock) {
            if (agentRunning) return ShellResult.error("терминал уже выполняет команду");
            if (manualActive) {
                return ShellResult.error("закрой ручной терминал перед запуском команды агента");
            }
            agentRunning = true;
            try {
                int timeout = clampTimeout(timeoutMs);
                String target = cwd == null || cwd.trim().isEmpty()
                        ? workspacePath() : cwd.trim();
                if (!agentShellActive) {
                    if (!backend.bind()) {
                        return ShellResult.error(
                                "не удалось подключиться к Shizuku UserService");
                    }
                    backend.startAgentSession(target, new CommandCollector());
                    agentShellActive = true;
                }
                CommandCollector collector = new CommandCollector();
                backend.executeAgent(command, timeout, AGENT_MAX_BYTES, collector);
                boolean completed = collector.await(timeout + 12_000L);
                if (!completed) {
                    backend.cancelAgent();
                    closeAgentShellLocked();
                    return ShellResult.error("команда не завершилась за "
                            + (timeout / 1000) + " с");
                }
                ShellResult result = collector.toResult();
                if (!result.error.isEmpty()) closeAgentShellLocked();
                return result;
            } catch (Throwable error) {
                return ShellResult.error(error.getMessage() == null
                        ? error.toString() : error.getMessage());
            } finally {
                agentRunning = false;
            }
        }
    }

    /**
     * Blocking one-shot used by ToolGateway. Never call on the main thread.
     * Returns a model-facing text result; infrastructure failures use TOOL_ERROR.
     */
    public String runAgentBlocking(String command, String cwd, int timeoutMs) {
        return runAgentShell(command, cwd, timeoutMs).render();
    }

    /** Closes the per-run agent shell; safe to call for Chat/no-op runs. */
    public void closeAgentShell() {
        synchronized (agentLock) {
            closeAgentShellLocked();
        }
    }

    private void closeAgentShellLocked() {
        if (!agentShellActive) return;
        if (agentRunning) backend.cancelAgent();
        backend.closeAgentSession();
        agentShellActive = false;
        backend.unbind();
    }

    private ShizukuTerminalBackend.Listener backendListener() {
        return new ShizukuTerminalBackend.Listener() {
            @Override
            public void onOutput(String stream, String chunk) {
                Listener listener = manualListener;
                if (listener != null) listener.onOutput(stream, chunk);
            }

            @Override
            public void onExit(int exitCode, int durationMs, boolean truncated, String cwd) {
                finishManualRun(exitCode, truncated, cwd);
            }

            @Override
            public void onError(String message) {
                failManualRun(message);
            }

            @Override
            public void onDisconnected() {
                manualActive = false;
                manualCommandRunning = false;
                agentShellActive = false;
                Listener listener = manualListener;
                if (listener != null) listener.onDisconnected();
            }
        };
    }

    private void finishManualRun(int exitCode, boolean truncated, String cwd) {
        boolean wasRunning = manualCommandRunning;
        manualCommandRunning = false;
        if (cwd != null && !cwd.isEmpty()) TerminalPreferences.setLastCwd(context, cwd);
        long runId = manualRunId;
        manualRunId = 0;
        if (runId > 0) {
            String status = exitCode == 130 ? "cancelled"
                    : truncated ? "truncated" : "ok";
            AppDatabase.get(context).finishTerminalRun(runId, exitCode, status, cwd);
        }
        Listener listener = manualListener;
        if (listener != null && wasRunning) {
            listener.onExit(exitCode, 0, truncated, cwd);
        }
    }

    private void failManualRun(String message) {
        boolean wasRunning = manualCommandRunning;
        manualCommandRunning = false;
        long runId = manualRunId;
        manualRunId = 0;
        if (runId > 0) {
            AppDatabase.get(context).finishTerminalRun(runId, -1, "error", "");
        }
        Listener listener = manualListener;
        if (listener != null) listener.onError(message);
        if (listener != null && wasRunning) {
            listener.onExit(-1, 0, false, "");
        }
    }

    private static int clampTimeout(int timeoutMs) {
        if (timeoutMs <= 0) return DEFAULT_TIMEOUT_MS;
        return Math.max(1_000, Math.min(600_000, timeoutMs));
    }

    private static boolean isRootCommand(String command) {
        if (command == null) return false;
        String text = command.trim();
        if (text.isEmpty()) return false;
        String first = text.split("\\s+", 2)[0];
        if ("su".equals(first) || "sudo".equals(first)
                || first.endsWith("/su") || first.endsWith("/sudo")) {
            return true;
        }
        // Best-effort defence for commands such as `sh -c su`; this is not a
        // shell parser and must not be treated as a security sandbox.
        for (String token : text.split("[\\s;&|()]+")) {
            if ("su".equals(token) || "sudo".equals(token)
                    || token.endsWith("/su") || token.endsWith("/sudo")) {
                return true;
            }
        }
        return false;
    }

    private final class CommandCollector implements ShizukuTerminalBackend.Listener {
        private final CountDownLatch latch = new CountDownLatch(1);
        private final StringBuilder stdout = new StringBuilder();
        private final StringBuilder stderr = new StringBuilder();
        private volatile int exitCode = -1;
        private volatile int durationMs;
        private volatile boolean truncated;
        private volatile String cwd = "";
        private volatile String error = "";

        @Override
        public void onOutput(String stream, String chunk) {
            if (chunk == null) return;
            StringBuilder target = "stderr".equals(stream) ? stderr : stdout;
            synchronized (target) {
                if (target.length() + chunk.length() > AGENT_MAX_BYTES) {
                    int remaining = Math.max(0, AGENT_MAX_BYTES - target.length());
                    if (remaining > 0) target.append(chunk, 0, remaining);
                    truncated = true;
                } else {
                    target.append(chunk);
                }
            }
        }

        @Override
        public void onExit(int exitCode, int durationMs, boolean truncated, String cwd) {
            this.exitCode = exitCode;
            this.durationMs = durationMs;
            this.truncated = this.truncated || truncated;
            this.cwd = cwd == null ? "" : cwd;
            latch.countDown();
        }

        @Override
        public void onError(String message) {
            error = message == null ? "Ошибка терминала" : message;
            latch.countDown();
        }

        @Override
        public void onDisconnected() {
            error = "Shizuku UserService отключился";
            latch.countDown();
        }

        boolean await(long timeoutMs) {
            try {
                return latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        ShellResult toResult() {
            String stdoutText;
            String stderrText;
            synchronized (stdout) {
                stdoutText = stdout.toString();
            }
            synchronized (stderr) {
                stderrText = stderr.toString();
            }
            return new ShellResult(exitCode, durationMs, truncated, cwd,
                    stdoutText, stderrText, error);
        }
    }
}
