package com.opencode.voice;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

import androidx.core.content.ContextCompat;

/**
 * Chooses between the visible activity and the headless foreground session.
 */
public final class VoiceLauncher {
    private VoiceLauncher() {
    }

    public static boolean shouldUseHeadless(Context context) {
        KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        boolean locked = keyguard != null && keyguard.isKeyguardLocked();
        boolean interactive = power == null || power.isInteractive();
        return locked || !interactive;
    }

    public static Intent mainIntent(Context context) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra("start_listening", true);
        // Assistant/headset launch must always open the voice screen, even if
        // the user selected Chat as the normal start screen. The preference
        // itself is not changed.
        intent.putExtra("force_voice", true);
        return intent;
    }

    public static void startHeadless(Context context) {
        try {
            ContextCompat.startForegroundService(context,
                    new Intent(context, VoiceSessionService.class)
                            .setAction(VoiceSessionService.ACTION_START));
        } catch (Exception ignored) {
            // caller can fall back to an Activity
        }
    }

    public static void launch(Context context) {
        if (shouldUseHeadless(context)) {
            startHeadless(context);
            return;
        }
        try {
            context.startActivity(mainIntent(context));
        } catch (Exception ignored) {
            startHeadless(context);
        }
    }
}
