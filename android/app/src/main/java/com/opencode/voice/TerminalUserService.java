package com.opencode.voice;

import android.content.Context;
import android.os.RemoteException;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Runs in a process started by Shizuku with UID 2000 (shell). It never uses
 * root. The persistent shell is used by the manual console; runOnce is used by
 * the agent tool and does not share shell state.
 */
public final class TerminalUserService extends ITerminalService.Stub {
    private static final int MIN_TIMEOUT_MS = 1_000;
    private static final int MAX_TIMEOUT_MS = 600_000;
    private static final int MIN_OUTPUT_BYTES = 4_096;
    private static final int MAX_OUTPUT_BYTES = 1_000_000;

    private final Object lock = new Object();
    private final ExecutorService workers = Executors.newCachedThreadPool();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    private volatile Process shell;
    private volatile BufferedWriter shellInput;
    private volatile Process activeProcess;
    private volatile ITerminalCallback callback;
    private volatile String sessionCwd = "/sdcard";
    private volatile String marker;
    private volatile boolean commandRunning;
    private volatile long commandStartedAt;
    private volatile int maxOutputBytes;
    private volatile int outputBytes;
    private volatile boolean outputTruncated;
    private volatile ScheduledFuture<?> timeoutFuture;

    private volatile Process agentShell;
    private volatile BufferedWriter agentInput;
    private volatile ITerminalCallback agentCallback;
    private volatile String agentCwd = "/sdcard";
    private volatile String agentMarker;
    private volatile boolean agentRunning;
    private volatile long agentStartedAt;
    private volatile int agentMaxBytes;
    private volatile int agentOutputBytes;
    private volatile boolean agentTruncated;
    private volatile ScheduledFuture<?> agentTimeoutFuture;

    public TerminalUserService() {
    }

    public TerminalUserService(Context ignored) {
    }

    @Override
    public void startSession(String cwd, ITerminalCallback newCallback) {
        synchronized (lock) {
            if (agentShell != null || agentRunning) {
                errorTo(newCallback, "Агент использует терминал");
                return;
            }
            closeLocked();
            callback = newCallback;
            sessionCwd = normalizeCwd(cwd);
            if (callback == null) return;
            try {
                shell = new ProcessBuilder("/system/bin/setsid", "/system/bin/sh")
                        .directory(new File(sessionCwd))
                        .redirectErrorStream(false)
                        .start();
                shellInput = new BufferedWriter(new OutputStreamWriter(
                        shell.getOutputStream(), StandardCharsets.UTF_8));
                startReader(shell.getInputStream(), true, null);
                startReader(shell.getErrorStream(), false, null);
            } catch (Exception e) {
                closeLocked();
                if (newCallback != null) {
                    try {
                        newCallback.onError("Не удалось запустить shell: " + e.getMessage());
                    } catch (RemoteException ignored) {
                    }
                }
            }
        }
    }

    @Override
    public void execute(String command, int timeoutMs, int maxBytes) {
        String text = command == null ? "" : command;
        if (text.trim().isEmpty()) {
            error("Пустая команда");
            return;
        }
        synchronized (lock) {
            if (agentShell != null || agentRunning) {
                error("Агент использует терминал");
                return;
            }
            if (shell == null || shellInput == null || callback == null) {
                error("Сессия терминала не запущена");
                return;
            }
            if (commandRunning) {
                error("Предыдущая команда ещё выполняется");
                return;
            }
            String nonce = "__VOICE_TERM_" + UUID.randomUUID().toString().replace("-", "") + "__";
            marker = nonce;
            commandRunning = true;
            commandStartedAt = System.currentTimeMillis();
            maxOutputBytes = clamp(maxBytes, MIN_OUTPUT_BYTES, MAX_OUTPUT_BYTES);
            outputBytes = 0;
            outputTruncated = false;
            try {
                String wrapped = text + "\nprintf '\\n" + nonce
                        + "%s|%s\\n' \"$?\" \"$PWD\"\n";
                shellInput.write(wrapped);
                shellInput.flush();
                scheduleTimeout(nonce, timeoutMs);
            } catch (Exception e) {
                commandRunning = false;
                error("Не удалось передать команду: " + e.getMessage());
            }
        }
    }

    @Override
    public void runOnce(String command, String cwd, int timeoutMs, int maxBytes,
                        ITerminalCallback newCallback) {
        String text = command == null ? "" : command;
        if (text.trim().isEmpty()) {
            error("Пустая команда");
            return;
        }
        synchronized (lock) {
            if (commandRunning || shell != null || agentShell != null
                    || agentRunning) {
                error("Терминал занят другой сессией");
                return;
            }
            callback = newCallback;
            sessionCwd = normalizeCwd(cwd);
            commandRunning = true;
            commandStartedAt = System.currentTimeMillis();
            maxOutputBytes = clamp(maxBytes, MIN_OUTPUT_BYTES, MAX_OUTPUT_BYTES);
            outputBytes = 0;
            outputTruncated = false;
            marker = null;
            final Process process;
            try {
                process = new ProcessBuilder("/system/bin/setsid",
                        "/system/bin/sh", "-c", text)
                        .directory(new File(sessionCwd))
                        .redirectErrorStream(false)
                        .start();
                activeProcess = process;
            } catch (Exception e) {
                commandRunning = false;
                error("Не удалось запустить команду: " + e.getMessage());
                callback = null;
                return;
            }
            Thread out = startReader(process.getInputStream(), true, null);
            Thread err = startReader(process.getErrorStream(), false, null);
            scheduleTimeout(null, timeoutMs);
            workers.execute(() -> {
                int exit = -1;
                try {
                    exit = process.waitFor();
                    if (out != null) out.join(250);
                    if (err != null) err.join(250);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    finish(exit, sessionCwd, false);
                    synchronized (lock) {
                        if (activeProcess == process) activeProcess = null;
                        callback = null;
                    }
                }
            });
        }
    }

    @Override
    public void startAgentSession(String cwd, ITerminalCallback newCallback) {
        synchronized (lock) {
            if (shell != null || commandRunning) {
                errorTo(newCallback, "Ручной терминал использует shell");
                return;
            }
            closeAgentLocked();
            agentCallback = newCallback;
            agentCwd = normalizeCwd(cwd);
            if (agentCallback == null) return;
            try {
                agentShell = new ProcessBuilder("/system/bin/setsid", "/system/bin/sh")
                        .directory(new File(agentCwd))
                        .redirectErrorStream(false)
                        .start();
                agentInput = new BufferedWriter(new OutputStreamWriter(
                        agentShell.getOutputStream(), StandardCharsets.UTF_8));
                startAgentReader(agentShell.getInputStream(), true);
                startAgentReader(agentShell.getErrorStream(), false);
            } catch (Exception e) {
                closeAgentLocked();
                errorTo(newCallback, "Не удалось запустить agent shell: " + e.getMessage());
            }
        }
    }

    @Override
    public void executeAgent(String command, int timeoutMs, int maxBytes,
                             ITerminalCallback newCallback) {
        String text = command == null ? "" : command;
        if (text.trim().isEmpty()) {
            errorTo(newCallback, "Пустая команда");
            return;
        }
        synchronized (lock) {
            if (agentShell == null || agentInput == null) {
                errorTo(newCallback, "Agent shell не запущен");
                return;
            }
            if (shell != null || commandRunning) {
                errorTo(newCallback, "Ручной терминал использует shell");
                return;
            }
            if (agentRunning) {
                errorTo(newCallback, "Предыдущая agent-команда ещё выполняется");
                return;
            }
            agentCallback = newCallback;
            agentRunning = true;
            agentStartedAt = System.currentTimeMillis();
            agentMaxBytes = clamp(maxBytes, MIN_OUTPUT_BYTES, MAX_OUTPUT_BYTES);
            agentOutputBytes = 0;
            agentTruncated = false;
            String nonce = "__VOICE_AGENT_" + UUID.randomUUID()
                    .toString().replace("-", "") + "__";
            agentMarker = nonce;
            try {
                String wrapped = text + "\nprintf '\\n" + nonce
                        + "%s|%s\\n' \"$?\" \"$PWD\"\n";
                agentInput.write(wrapped);
                agentInput.flush();
                scheduleAgentTimeout(nonce, timeoutMs);
            } catch (Exception e) {
                agentRunning = false;
                errorTo(newCallback, "Не удалось передать agent-команду: "
                        + e.getMessage());
            }
        }
    }

    @Override
    public void cancelAgent() {
        synchronized (lock) {
            if (!agentRunning) {
                killAgentLocked();
                return;
            }
            killAgentLocked();
            agentRunning = false;
            cancelAgentTimeoutLocked();
            ITerminalCallback cb = agentCallback;
            if (cb != null) {
                try {
                    cb.onExit(130, agentDuration(), agentTruncated, agentCwd);
                } catch (RemoteException ignored) {
                }
            }
        }
    }

    @Override
    public void closeAgentSession() {
        synchronized (lock) {
            closeAgentLocked();
        }
    }

    private Thread startAgentReader(java.io.InputStream input, boolean stdout) {
        Thread thread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (stdout && agentMarker != null && line.startsWith(agentMarker)
                            && agentRunning) {
                        String tail = line.substring(agentMarker.length());
                        int split = tail.indexOf('|');
                        int exit = -1;
                        String cwd = agentCwd;
                        if (split >= 0) {
                            try {
                                exit = Integer.parseInt(tail.substring(0, split));
                            } catch (Exception ignored) {
                            }
                            cwd = tail.substring(split + 1);
                        }
                        if (cwd != null && !cwd.isEmpty()) agentCwd = cwd;
                        finishAgent(exit, agentCwd, false);
                    } else {
                        emitAgent(stdout ? "stdout" : "stderr", line + "\n");
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (agentRunning && stdout && agentMarker != null) {
                    finishAgent(-1, agentCwd, true);
                }
            }
        }, stdout ? "agent-stdout" : "agent-stderr");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private void emitAgent(String stream, String chunk) {
        if (chunk == null || chunk.isEmpty()) return;
        ITerminalCallback cb = agentCallback;
        if (cb == null) return;
        String outgoing;
        synchronized (lock) {
            if (!agentRunning || cb != agentCallback) return;
            if (agentOutputBytes >= agentMaxBytes) {
                if (agentTruncated) return;
                agentTruncated = true;
                outgoing = "\n...[вывод обрезан]\n";
            } else {
                int remaining = agentMaxBytes - agentOutputBytes;
                outgoing = chunk.length() <= remaining
                        ? chunk : chunk.substring(0, remaining);
                agentOutputBytes += outgoing.length();
                if (outgoing.length() < chunk.length()) agentTruncated = true;
            }
        }
        try {
            cb.onOutput(stream, outgoing);
        } catch (RemoteException ignored) {
        }
    }

    private void finishAgent(int exitCode, String cwd, boolean truncated) {
        ITerminalCallback cb;
        int duration;
        boolean wasTruncated;
        synchronized (lock) {
            if (!agentRunning) return;
            agentRunning = false;
            cancelAgentTimeoutLocked();
            cb = agentCallback;
            duration = agentDuration();
            wasTruncated = agentTruncated || truncated;
            if (cwd != null && !cwd.isEmpty()) agentCwd = cwd;
        }
        if (cb != null) {
            try {
                cb.onExit(exitCode, duration, wasTruncated, agentCwd);
            } catch (RemoteException ignored) {
            }
        }
    }

    private void scheduleAgentTimeout(final String expectedMarker, int timeoutMs) {
        cancelAgentTimeoutLocked();
        long timeout = clamp(timeoutMs, MIN_TIMEOUT_MS, MAX_TIMEOUT_MS);
        agentTimeoutFuture = scheduler.schedule(() -> {
            synchronized (lock) {
                if (!agentRunning
                        || (expectedMarker != null
                        && !expectedMarker.equals(agentMarker))) {
                    return;
                }
                killAgentLocked();
                agentRunning = false;
                cancelAgentTimeoutLocked();
            }
            ITerminalCallback cb = agentCallback;
            if (cb != null) {
                try {
                    cb.onExit(-1, agentDuration(), true, agentCwd);
                } catch (RemoteException ignored) {
                }
            }
        }, timeout, TimeUnit.MILLISECONDS);
    }

    private void cancelAgentTimeoutLocked() {
        if (agentTimeoutFuture != null) {
            agentTimeoutFuture.cancel(false);
            agentTimeoutFuture = null;
        }
    }

    private void closeAgentLocked() {
        agentRunning = false;
        cancelAgentTimeoutLocked();
        killAgentLocked();
        agentInput = null;
        agentMarker = null;
        agentCallback = null;
    }

    private void killAgentLocked() {
        Process process = agentShell;
        agentShell = null;
        agentInput = null;
        if (process != null) killTree(process);
    }

    private int agentDuration() {
        return (int) Math.max(0, System.currentTimeMillis() - agentStartedAt);
    }

    private static void errorTo(ITerminalCallback cb, String message) {
        if (cb == null) return;
        try {
            cb.onError(message == null ? "Ошибка терминала" : message);
        } catch (RemoteException ignored) {
        }
    }

    @Override
    public void cancel() {
        synchronized (lock) {
            if (!commandRunning) {
                killCurrentLocked();
                return;
            }
            killCurrentLocked();
            commandRunning = false;
            cancelTimeoutLocked();
            ITerminalCallback cb = callback;
            if (cb != null) {
                try {
                    cb.onExit(130, duration(), outputTruncated, sessionCwd);
                } catch (RemoteException ignored) {
                }
            }
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            closeLocked();
        }
    }

    @Override
    public void destroy() {
        synchronized (lock) {
            closeLocked();
        }
        scheduler.shutdownNow();
        workers.shutdownNow();
        System.exit(0);
    }

    private Thread startReader(java.io.InputStream input, boolean stdout, String unused) {
        Thread thread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (stdout && marker != null && line.startsWith(marker)
                            && commandRunning) {
                        String tail = line.substring(marker.length());
                        int split = tail.indexOf('|');
                        int exit = -1;
                        String cwd = sessionCwd;
                        if (split >= 0) {
                            try {
                                exit = Integer.parseInt(tail.substring(0, split));
                            } catch (Exception parseError) {
                            }
                            cwd = tail.substring(split + 1);
                        }
                        if (cwd != null && !cwd.isEmpty()) sessionCwd = cwd;
                        finish(exit, sessionCwd, false);
                    } else {
                        emit(stdout ? "stdout" : "stderr", line + "\n");
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (commandRunning && stdout && marker == null) {
                    // A one-shot process closed its stdout; waitFor reports the exit code.
                } else if (commandRunning && stdout && marker != null) {
                    finish(-1, sessionCwd, true);
                }
            }
        }, stdout ? "terminal-stdout" : "terminal-stderr");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private void emit(String stream, String chunk) {
        if (chunk == null || chunk.isEmpty()) return;
        ITerminalCallback cb = callback;
        if (cb == null) return;
        String outgoing;
        synchronized (lock) {
            if (!commandRunning || cb != callback) return;
            if (outputBytes >= maxOutputBytes) {
                if (outputTruncated) return;
                outputTruncated = true;
                outgoing = "\n...[вывод обрезан]\n";
            } else {
                int remaining = maxOutputBytes - outputBytes;
                outgoing = chunk.length() <= remaining ? chunk : chunk.substring(0, remaining);
                outputBytes += outgoing.length();
                if (outgoing.length() < chunk.length()) outputTruncated = true;
            }
        }
        try {
            cb.onOutput(stream, outgoing);
        } catch (RemoteException ignored) {
        }
    }

    private void finish(int exitCode, String cwd, boolean truncated) {
        ITerminalCallback cb;
        int duration;
        boolean wasTruncated;
        synchronized (lock) {
            if (!commandRunning) return;
            commandRunning = false;
            cancelTimeoutLocked();
            cb = callback;
            duration = duration();
            wasTruncated = outputTruncated || truncated;
            if (cwd != null && !cwd.isEmpty()) sessionCwd = cwd;
        }
        if (cb != null) {
            try {
                cb.onExit(exitCode, duration, wasTruncated, sessionCwd);
            } catch (RemoteException ignored) {
            }
        }
    }

    private void scheduleTimeout(final String expectedMarker, int timeoutMs) {
        cancelTimeoutLocked();
        long timeout = clamp(timeoutMs, MIN_TIMEOUT_MS, MAX_TIMEOUT_MS);
        timeoutFuture = scheduler.schedule(() -> {
            synchronized (lock) {
                if (!commandRunning
                        || (expectedMarker != null && !expectedMarker.equals(marker))) {
                    return;
                }
                killCurrentLocked();
                commandRunning = false;
                cancelTimeoutLocked();
            }
            ITerminalCallback cb = callback;
            if (cb != null) {
                try {
                    cb.onExit(-1, duration(), true, sessionCwd);
                } catch (RemoteException ignored) {
                }
            }
        }, timeout, TimeUnit.MILLISECONDS);
    }

    private void cancelTimeoutLocked() {
        if (timeoutFuture != null) {
            timeoutFuture.cancel(false);
            timeoutFuture = null;
        }
    }

    private void closeLocked() {
        commandRunning = false;
        cancelTimeoutLocked();
        killCurrentLocked();
        shell = null;
        shellInput = null;
        activeProcess = null;
        marker = null;
        callback = null;
        closeAgentLocked();
    }

    private void killCurrentLocked() {
        Process process = activeProcess != null ? activeProcess : shell;
        if (process == null) return;
        killTree(process);
        if (process == shell) {
            shell = null;
            shellInput = null;
        }
        if (process == activeProcess) activeProcess = null;
    }

    private static void killTree(Process process) {
        int pid = pidOf(process);
        if (pid > 0) {
            try {
                Process killer = new ProcessBuilder("/system/bin/kill", "-TERM", "-" + pid)
                        .redirectErrorStream(true).start();
                killer.waitFor(300, TimeUnit.MILLISECONDS);
                killer.destroy();
            } catch (Exception ignored) {
            }
        }
        try {
            process.destroy();
            if (!process.waitFor(300, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
            }
        } catch (Exception ignored) {
            // best effort
        }
    }

    private static int pidOf(Process process) {
        try {
            Method method = Process.class.getMethod("pid");
            Object value = method.invoke(process);
            return value instanceof Number ? ((Number) value).intValue() : -1;
        } catch (Exception ignored) {
            return -1;
        }
    }

    private void error(String message) {
        ITerminalCallback cb = callback;
        if (cb == null) return;
        try {
            cb.onError(message == null ? "Ошибка терминала" : message);
        } catch (RemoteException ignored) {
        }
    }

    private int duration() {
        return (int) Math.max(0, System.currentTimeMillis() - commandStartedAt);
    }

    private static String normalizeCwd(String cwd) {
        if (cwd == null || cwd.trim().isEmpty()) return "/sdcard";
        File file = new File(cwd.trim());
        return file.isDirectory() ? file.getAbsolutePath() : "/sdcard";
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
