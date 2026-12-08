package com.opencode.voice;

import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;
import android.util.Log;

public class OpenCodeVoiceSessionService extends VoiceInteractionSessionService {
    @Override
    public VoiceInteractionSession onNewSession(Bundle args) {
        Log.d("VoiceAssistant", "onNewSession");
        return new OpenCodeVoiceSession(this);
    }
}
