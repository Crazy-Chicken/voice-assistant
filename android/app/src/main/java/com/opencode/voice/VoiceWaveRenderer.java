package com.opencode.voice;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;

/**
 * Smooth circular voice wave that hugs the main orb or the chat
 * push-to-talk button. Voice level changes the wave amplitude, brightness
 * and ripple strength; time advances continuously between frames and the
 * caller smooths the level, so the animation never jumps or trembles in
 * silence.
 */
final class VoiceWaveRenderer {
    private static final int SAMPLES = 128;
    private static final float TWO_PI = (float) (Math.PI * 2);
    private static final float[] RING_RADIUS = {1.13f, 1.24f, 1.34f};
    private static final float[] RING_AMP = {1.00f, 0.82f, 0.62f};
    private static final float[] RING_ALPHA = {1.00f, 0.72f, 0.50f};
    private static final float[] RING_WIDTH = {1.00f, 0.90f, 0.80f};

    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint softPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private boolean paletteReady;
    private int paletteAccent;
    private int colorMain;
    private int colorCool;
    private int colorMint;
    private int brightMain;
    private int brightCool;
    private int brightMint;

    VoiceWaveRenderer() {
        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setStrokeJoin(Paint.Join.ROUND);
        softPaint.setStyle(Paint.Style.STROKE);
        softPaint.setStrokeCap(Paint.Cap.ROUND);
        softPaint.setStrokeJoin(Paint.Join.ROUND);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
    }

    /**
     * @param coreRadius radius of the circle that is wrapped by the waves
     * @param level      0..1 voice level (already smoothed by the caller)
     * @param presence   0..1 visibility of the aura (already smoothed)
     * @param time       continuous animation time in seconds
     * @param rippleMax  outer radius factor for expanding ripples
     */
    void draw(Canvas canvas, float cx, float cy, float coreRadius, float level,
              float presence, float time, int accent, float density,
              float rippleMax) {
        float waveLevel = clamp01(level);
        float alphaPresence = clamp01(presence);
        if (alphaPresence <= 0.001f || coreRadius <= 0f) return;
        ensurePalette(accent);

        float waveAmp = coreRadius * (0.018f + 0.075f * waveLevel);
        drawRing(canvas, cx, cy, coreRadius, RING_RADIUS[0], waveAmp * RING_AMP[0],
                time, 0, waveLevel, alphaPresence * RING_ALPHA[0],
                RING_WIDTH[0], density, colorMain, brightMain);
        drawRing(canvas, cx, cy, coreRadius, RING_RADIUS[1], waveAmp * RING_AMP[1],
                time, 1, waveLevel, alphaPresence * RING_ALPHA[1],
                RING_WIDTH[1], density, colorCool, brightCool);
        drawRing(canvas, cx, cy, coreRadius, RING_RADIUS[2], waveAmp * RING_AMP[2],
                time, 2, waveLevel, alphaPresence * RING_ALPHA[2],
                RING_WIDTH[2], density, colorMint, brightMint);

        // Two soft ripples expand outwards when the voice becomes active.
        // Their alpha goes to zero at both ends of the cycle, so the wrap
        // around is invisible.
        float speed = 0.22f + 0.10f * waveLevel;
        float maxFactor = Math.max(1.38f, rippleMax);
        for (int k = 0; k < 2; k++) {
            float progress = ((time * speed + k * 0.5f) % 1f + 1f) % 1f;
            float envelope = progress * (1f - progress) * 4f;
            float rippleAlpha = (0.20f + 0.80f * waveLevel) * alphaPresence * envelope;
            if (rippleAlpha <= 0.01f) continue;
            float factor = 1.17f + (maxFactor - 1.17f) * progress;
            float amp = waveAmp * 0.55f * envelope * (1f - 0.55f * progress);
            int color = k == 0 ? colorCool : colorMain;
            int bright = k == 0 ? brightCool : brightMain;
            drawRing(canvas, cx, cy, coreRadius, factor, amp, time,
                    k == 0 ? 1 : 0, waveLevel, rippleAlpha * 0.62f,
                    0.85f, density, color, bright);
        }
    }

    private void drawRing(Canvas canvas, float cx, float cy, float coreRadius,
                          float radiusFactor, float amplitude, float time,
                          int shape, float level, float alphaScale,
                          float widthScale, float density,
                          int color, int brightColor) {
        path.reset();
        float baseRadius = coreRadius * radiusFactor;
        for (int i = 0; i < SAMPLES; i++) {
            float angle = TWO_PI * i / SAMPLES;
            float wave = undulation(shape, angle, time);
            float breath = 1f + 0.008f * (float) Math.sin(time * 1.1f + shape * 1.7f);
            float radius = baseRadius * breath + amplitude * wave;
            float x = cx + (float) Math.cos(angle) * radius;
            float y = cy + (float) Math.sin(angle) * radius;
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.close();

        float glowBase = Math.max(4.5f * density, coreRadius * 0.09f) * widthScale;
        float crispBase = Math.max(1.15f * density, coreRadius * 0.017f) * widthScale;

        glowPaint.setColor(withAlpha(color, (int) (255f * clamp01(
                alphaScale * (0.10f + 0.10f * level)))));
        glowPaint.setStrokeWidth(glowBase * (1f + 0.45f * level));
        canvas.drawPath(path, glowPaint);

        softPaint.setColor(withAlpha(brightColor, (int) (255f * clamp01(
                alphaScale * (0.14f + 0.12f * level)))));
        softPaint.setStrokeWidth(glowBase * 0.45f);
        canvas.drawPath(path, softPaint);

        linePaint.setColor(withAlpha(brightColor, (int) (255f * clamp01(
                alphaScale * (0.38f + 0.46f * level)))));
        linePaint.setStrokeWidth(crispBase * (1f + 0.15f * level));
        canvas.drawPath(path, linePaint);
    }

    private static float undulation(int shape, float angle, float time) {
        switch (shape) {
            case 1:
                return 0.58f * (float) Math.sin(4f * angle - time * 0.95f + 2.2f)
                        + 0.42f * (float) Math.sin(2f * angle + time * 1.15f + 0.8f);
            case 2:
                return 0.55f * (float) Math.sin(2f * angle - time * 0.72f + 3.6f)
                        + 0.45f * (float) Math.sin(5f * angle + time * 1.05f + 2.0f);
            default:
                return 0.62f * (float) Math.sin(3f * angle + time * 1.05f + 0.4f)
                        + 0.38f * (float) Math.sin(5f * angle - time * 1.35f + 1.7f);
        }
    }

    private void ensurePalette(int accent) {
        if (paletteReady && paletteAccent == accent) return;
        paletteReady = true;
        paletteAccent = accent;
        int cool = shiftHue(accent, 26f);
        int mint = shiftHue(accent, -22f);
        colorMain = accent;
        colorCool = cool;
        colorMint = mint;
        brightMain = mixColor(lighten(accent, 0.32f), Color.WHITE, 0.06f);
        brightCool = mixColor(lighten(cool, 0.32f), Color.WHITE, 0.06f);
        brightMint = mixColor(lighten(mint, 0.32f), Color.WHITE, 0.06f);
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(Math.max(0, Math.min(255, alpha)),
                Color.red(color), Color.green(color), Color.blue(color));
    }

    private static int lighten(int color, float amount) {
        int r = (int) (Color.red(color) + (255 - Color.red(color)) * amount);
        int g = (int) (Color.green(color) + (255 - Color.green(color)) * amount);
        int b = (int) (Color.blue(color) + (255 - Color.blue(color)) * amount);
        return Color.rgb(Math.min(255, r), Math.min(255, g), Math.min(255, b));
    }

    private static int shiftHue(int color, float degrees) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[0] = (hsv[0] + degrees + 360f) % 360f;
        hsv[1] = Math.min(1f, hsv[1] * 1.35f + 0.03f);
        hsv[2] = Math.min(1f, hsv[2] * 1.02f);
        return Color.HSVToColor(hsv);
    }

    private static int mixColor(int first, int second, float amount) {
        float k = clamp01(amount);
        int r = (int) (Color.red(first) + (Color.red(second) - Color.red(first)) * k);
        int g = (int) (Color.green(first) + (Color.green(second) - Color.green(first)) * k);
        int b = (int) (Color.blue(first) + (Color.blue(second) - Color.blue(first)) * k);
        return Color.rgb(Math.max(0, Math.min(255, r)),
                Math.max(0, Math.min(255, g)),
                Math.max(0, Math.min(255, b)));
    }
}
