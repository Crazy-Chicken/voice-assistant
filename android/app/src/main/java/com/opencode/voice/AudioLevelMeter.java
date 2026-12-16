package com.opencode.voice;

/** Converts raw 16 kHz PCM16 RMS into a lively 0..1 level for the voice orb. */
public final class AudioLevelMeter {
    private AudioLevelMeter() {
    }

    public static float fromRms(double rms) {
        if (rms <= 0) return 0f;
        double db = 20.0 * Math.log10(Math.max(60.0, rms));
        float level = (float) ((db - 38.0) / 26.0);
        return Math.max(0f, Math.min(1f, level));
    }
}
