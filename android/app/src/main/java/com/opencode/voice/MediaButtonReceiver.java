package com.opencode.voice;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;

public class MediaButtonReceiver extends BroadcastReceiver {
    private static final String TAG = "OCVoiceMedia";
    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static Runnable longRunnable;
    private static boolean longFired = false;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) {
            return;
        }

        KeyEvent event = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if (event == null) {
            return;
        }

        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && code != KeyEvent.KEYCODE_HEADSETHOOK) {
            return;
        }

        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            longFired = false;
            if (longRunnable != null) {
                handler.removeCallbacks(longRunnable);
            }
            longRunnable = () -> {
                if (longFired) {
                    return;
                }
                longFired = true;
                Log.d(TAG, "long press detected, starting assistant");
                try {
                    VoiceLauncher.launch(context);
                } catch (Exception e) {
                    Log.e(TAG, "failed to start assistant: " + e.getMessage());
                }
            };
            handler.postDelayed(longRunnable, 700);
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            if (longRunnable != null) {
                handler.removeCallbacks(longRunnable);
            }
        }
    }
}
