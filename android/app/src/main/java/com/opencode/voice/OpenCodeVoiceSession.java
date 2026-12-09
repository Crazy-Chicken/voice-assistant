package com.opencode.voice;

import android.content.Context;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.util.Log;

public class OpenCodeVoiceSession extends VoiceInteractionSession {
    public OpenCodeVoiceSession(Context context) {
        super(context);
    }

    @Override
    public void onShow(Bundle args, int showFlags) {
        super.onShow(args, showFlags);
        Log.d("VoiceAssistant", "session onShow headless="
                + VoiceLauncher.shouldUseHeadless(getContext()));

        if (VoiceLauncher.shouldUseHeadless(getContext())) {
            VoiceLauncher.startHeadless(getContext());
            finish();
        } else {
            // Use a normal Activity launch so an existing MainActivity task is
            // reused. startAssistantActivity always creates a task of type
            // "assistant", which produced a second app instance when the user
            // already had the app open.
            try {
                getContext().startActivity(VoiceLauncher.mainIntent(getContext()));
                finish();
            } catch (Exception e) {
                Log.w("VoiceAssistant", "normal assistant launch failed: " + e.getMessage());
                startAssistantActivity(VoiceLauncher.mainIntent(getContext()));
                finish();
            }
        }
    }
}
