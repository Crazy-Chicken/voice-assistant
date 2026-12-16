package com.opencode.voice;

import android.content.Context;

/** Persisted presentation style for voice-mode assistant subtitles. */
public final class SubtitlePreferences {
    public static final String PREF = "subtitleStyle";
    public static final String BLOCK = "block";
    public static final String TICKER = "ticker";
    public static final String DEFAULT = BLOCK;

    private SubtitlePreferences() {
    }

    public static String get(Context context) {
        String value = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE)
                .getString(PREF, DEFAULT);
        return TICKER.equals(value) ? TICKER : BLOCK;
    }

    public static void set(Context context, String style) {
        String normalized = TICKER.equals(style) ? TICKER : BLOCK;
        context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE)
                .edit().putString(PREF, normalized).apply();
    }

    public static boolean isBlock(Context context) {
        return BLOCK.equals(get(context));
    }
}
