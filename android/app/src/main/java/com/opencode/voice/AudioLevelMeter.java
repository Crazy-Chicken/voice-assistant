package com.opencode.voice;

/**
 * Converts raw 16 kHz PCM16 RMS into a gated 0..1 level for the voice orb.
 * The adaptive noise floor suppresses room noise so silence does not make the
 * animation tremble, while speech still drives a lively wave.
 */
public final class AudioLevelMeter {
    private AudioLevelMeter() {
    }

    public static float fromRms(double rms) {
        return fromRms(rms, 150.0);
    }

    public static float fromRms(double rms, double noiseFloor) {
        if (rms <= 0) return 0f;
        double noise = Math.max(80.0, Math.min(noiseFloor, 450.0));
        double gate = Math.max(120.0, noise * 1.5 + 60.0);
        if (rms <= gate * 1.12) return 0f;
        double db = 20.0 * Math.log10(rms / gate);
        float level = (float) (db / 14.0);
        return Math.max(0f, Math.min(1f, level));
    }
}
