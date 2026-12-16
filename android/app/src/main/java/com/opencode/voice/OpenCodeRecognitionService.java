package com.opencode.voice;

import android.content.Intent;
import android.speech.RecognitionService;

/**
 * Stub recognition service required by the VoiceInteractionService metadata
 * so that the app can qualify for the ASSISTANT role. Actual recognition is
 * done by SpeechInput using bundled offline Vosk or provider STT.
 */
public class OpenCodeRecognitionService extends RecognitionService {
    @Override
    protected void onStartListening(Intent recognizerIntent, Callback listener) {
        // no-op
    }

    @Override
    protected void onStopListening(Callback listener) {
        // no-op
    }

    @Override
    protected void onCancel(Callback listener) {
        // no-op
    }
}
