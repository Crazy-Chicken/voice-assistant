package com.opencode.voice;

import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Minimal built-in input method used by the agent to commit arbitrary Unicode
 * text into the currently focused field. It has no keyboard UI and is enabled
 * only for the duration of one device_input_text call.
 */
public final class AgentInputMethodService extends InputMethodService {
    private static volatile AgentInputMethodService active;
    private static volatile boolean connected;

    @Override
    public void onCreate() {
        super.onCreate();
        active = this;
    }

    @Override
    public void onStartInput(EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        connected = getCurrentInputConnection() != null;
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        connected = getCurrentInputConnection() != null;
    }

    @Override
    public void onFinishInput() {
        connected = false;
        super.onFinishInput();
    }

    @Override
    public void onDestroy() {
        if (active == this) {
            active = null;
            connected = false;
        }
        super.onDestroy();
    }

    @Override
    public boolean onEvaluateInputViewShown() {
        super.onEvaluateInputViewShown();
        return false;
    }

    @Override
    public View onCreateInputView() {
        return null;
    }

    static boolean isReady() {
        return active != null && connected;
    }

    static boolean waitForConnection(long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(100L, timeoutMs);
        while (System.currentTimeMillis() < deadline) {
            if (isReady()) return true;
            try {
                Thread.sleep(40L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return isReady();
    }

    static boolean commitText(String text) {
        if (text == null || text.isEmpty()) return false;
        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] result = {false};
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                AgentInputMethodService service = active;
                InputConnection connection = service == null
                        ? null : service.getCurrentInputConnection();
                if (connection != null) {
                    result[0] = connection.commitText(text, 1);
                    connection.finishComposingText();
                }
            } catch (Throwable ignored) {
                result[0] = false;
            } finally {
                latch.countDown();
            }
        });
        try {
            if (!latch.await(1500L, TimeUnit.MILLISECONDS)) return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return result[0];
    }
}
