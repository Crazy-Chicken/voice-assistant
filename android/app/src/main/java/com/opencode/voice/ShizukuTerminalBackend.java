package com.opencode.voice;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

/** Binds the Shizuku UserService and adapts its AIDL callbacks to app callbacks. */
public final class ShizukuTerminalBackend {
    public interface Listener {
        void onOutput(String stream, String chunk);
        void onExit(int exitCode, int durationMs, boolean truncated, String cwd);
        void onError(String message);
        void onDisconnected();
    }

    private static final long BIND_TIMEOUT_MS = 12_000L;
    // Bump when the ITerminalService AIDL changes so Shizuku starts a fresh
    // UserService instead of reusing a process with the old interface.
    private static final int USER_SERVICE_VERSION = 9;

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Shizuku.UserServiceArgs serviceArgs;
    private final Shizuku.OnBinderDeadListener binderDeadListener = this::handleBinderDead;

    private volatile ITerminalService service;
    private volatile Listener listener;
    private volatile boolean binding;
    private volatile ServiceConnection connection;

    public ShizukuTerminalBackend(Context context) {
        this.context = context.getApplicationContext();
        this.serviceArgs = new Shizuku.UserServiceArgs(
                new ComponentName(this.context, TerminalUserService.class))
                .daemon(false)
                .tag("voice-assistant-terminal")
                .processNameSuffix("terminal")
                .debuggable(BuildConfig.DEBUG)
                .version(USER_SERVICE_VERSION);
        Shizuku.addBinderDeadListener(binderDeadListener);
    }

    public boolean isBound() {
        ITerminalService current = service;
        if (current == null) return false;
        try {
            return current.asBinder().pingBinder();
        } catch (Exception ignored) {
            return false;
        }
    }

    public boolean bind() {
        if (isBound()) return true;
        if (!Shizuku.pingBinder()) return false;
        if (Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        synchronized (this) {
            if (isBound()) return true;
            if (binding) return false;
            binding = true;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        ServiceConnection newConnection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {
                service = ITerminalService.Stub.asInterface(binder);
                binding = false;
                latch.countDown();
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                service = null;
                binding = false;
                latch.countDown();
                mainHandler.post(() -> {
                    Listener current = listener;
                    if (current != null) current.onDisconnected();
                });
            }
        };
        connection = newConnection;
        try {
            Shizuku.bindUserService(serviceArgs, newConnection);
            boolean connected = latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!connected || service == null) {
                unbind();
                return false;
            }
            return true;
        } catch (Throwable ignored) {
            binding = false;
            unbind();
            return false;
        }
    }

    public void unbind() {
        ServiceConnection current;
        synchronized (this) {
            current = connection;
            connection = null;
            service = null;
            binding = false;
        }
        if (current != null) {
            try {
                Shizuku.unbindUserService(serviceArgs, current, true);
            } catch (Throwable ignored) {
                // Shizuku may already be gone.
            }
        }
    }

    public void setListener(Listener value) {
        listener = value;
    }

    public void startSession(String cwd, Listener value) {
        listener = value;
        ITerminalService current = service;
        if (current == null) {
            notifyError(value, "Shizuku UserService не подключён");
            return;
        }
        try {
            current.startSession(cwd, new Callback(value));
        } catch (RemoteException e) {
            notifyError(value, "Не удалось открыть сессию: " + e.getMessage());
        }
    }

    public void execute(String command, int timeoutMs, int maxBytes, Listener value) {
        listener = value;
        ITerminalService current = service;
        if (current == null) {
            notifyError(value, "Shizuku UserService не подключён");
            return;
        }
        try {
            current.execute(command, timeoutMs, maxBytes);
        } catch (RemoteException e) {
            notifyError(value, "Не удалось выполнить команду: " + e.getMessage());
        }
    }

    public void runOnce(String command, String cwd, int timeoutMs, int maxBytes,
                        Listener value) {
        listener = value;
        ITerminalService current = service;
        if (current == null) {
            notifyError(value, "Shizuku UserService не подключён");
            return;
        }
        try {
            current.runOnce(command, cwd, timeoutMs, maxBytes, new Callback(value));
        } catch (RemoteException e) {
            notifyError(value, "Не удалось запустить команду: " + e.getMessage());
        }
    }

    public void startAgentSession(String cwd, Listener value) {
        listener = value;
        ITerminalService current = service;
        if (current == null) {
            notifyError(value, "Shizuku UserService не подключён");
            return;
        }
        try {
            current.startAgentSession(cwd, new Callback(value));
        } catch (RemoteException e) {
            notifyError(value, "Не удалось открыть agent shell: " + e.getMessage());
        }
    }

    public void executeAgent(String command, int timeoutMs, int maxBytes,
                             Listener value) {
        listener = value;
        ITerminalService current = service;
        if (current == null) {
            notifyError(value, "Shizuku UserService не подключён");
            return;
        }
        try {
            current.executeAgent(command, timeoutMs, maxBytes, new Callback(value));
        } catch (RemoteException e) {
            notifyError(value, "Не удалось выполнить agent-команду: " + e.getMessage());
        }
    }

    public void cancelAgent() {
        ITerminalService current = service;
        if (current == null) return;
        try {
            current.cancelAgent();
        } catch (RemoteException ignored) {
        }
    }

    public void closeAgentSession() {
        ITerminalService current = service;
        if (current == null) return;
        try {
            current.closeAgentSession();
        } catch (RemoteException ignored) {
        }
    }

    public void cancel() {
        ITerminalService current = service;
        if (current == null) return;
        try {
            current.cancel();
        } catch (RemoteException ignored) {
        }
    }

    public void close() {
        ITerminalService current = service;
        if (current != null) {
            try {
                current.close();
            } catch (RemoteException ignored) {
            }
        }
    }

    private void handleBinderDead() {
        service = null;
        binding = false;
        mainHandler.post(() -> {
            Listener current = listener;
            if (current != null) current.onDisconnected();
        });
    }

    private static void notifyError(Listener listener, String message) {
        if (listener != null) listener.onError(message);
    }

    private final class Callback extends ITerminalCallback.Stub {
        private final Listener target;

        private Callback(Listener target) {
            this.target = target;
        }

        @Override
        public void onOutput(String stream, String chunk) {
            mainHandler.post(() -> {
                if (target != null) target.onOutput(stream, chunk);
            });
        }

        @Override
        public void onExit(int exitCode, int durationMs, boolean truncated, String cwd) {
            mainHandler.post(() -> {
                if (target != null) target.onExit(exitCode, durationMs, truncated, cwd);
            });
        }

        @Override
        public void onError(String message) {
            mainHandler.post(() -> {
                if (target != null) target.onError(message);
            });
        }
    }
}
