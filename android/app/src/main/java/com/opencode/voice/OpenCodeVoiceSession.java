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
            // startAssistantActivity launches a normal full-screen assistant
            // Activity outside the session window. Unlike startVoiceActivity,
            // the Activity is not tied to the session lifetime, so the empty
            // session can be finished immediately and won't hold window focus.
            startAssistantActivity(VoiceLauncher.mainIntent(getContext()));
            finish();
        }
    }
}
