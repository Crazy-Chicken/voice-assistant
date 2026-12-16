package com.opencode.voice;

import android.content.Context;

import java.io.File;

/**
 * Offline file transcription through the bundled Vosk model (16 kHz mono
 * PCM16). Used for video/audio analysis and any local transcription path.
 */
public final class LocalSpeechTranscriber {
    private LocalSpeechTranscriber() {
    }

    public static String transcribe(Context context, File pcm16kMono,
                                    String language, boolean preferOffline) throws Exception {
        String text = LocalAsr.transcribePcm(context, pcm16kMono, language);
        if (text.trim().isEmpty()) {
            throw new Exception("Локальное распознавание не вернуло текст");
        }
        return text.trim();
    }
}
