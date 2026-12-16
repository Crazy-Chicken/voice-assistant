package com.opencode.voice;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.SweepGradient;

/**
 * Voice-wave renderer shared by the main orb and the chat record button.
 *
 * Ten selectable styles are available. Every style keeps small continuous
 * motion in idle, then smoothly intensifies with voice level when active.
 * Time phases are integrated from dt (never multiplied by a changing level),
 * so level changes can never jump a ripple or an outer ring.
 */
final class VoiceWaveRenderer {
    static final int STYLE_COUNT = 10;
    private static final int STYLE_RINGS = 0;
    private static final int STYLE_HALO = 1;
    private static final int STYLE_RIPPLE = 2;
    private static final int STYLE_ORBIT = 3;
    private static final int STYLE_PULSE = 4;
    private static final int STYLE_AURORA = 5;
    private static final int STYLE_PLASMA = 6;
    private static final int STYLE_EQUALIZER = 7;
    private static final int STYLE_SONAR = 8;
    private static final int STYLE_PARTICLES = 9;

    private static final int SAMPLES = 128;
    private static final float TWO_PI = (float) (Math.PI * 2);
    private static final float[] RING_FACTORS = {1.13f, 1.24f, 1.34f};
    private static final float[] RING_ALPHA = {1.00f, 0.72f, 0.50f};
    private static final float[] RING_WIDTH = {1.00f, 0.90f, 0.80f};
    private static final float[] RING_AMP = {1.00f, 0.82f, 0.62f};
    private static final float[] AURORA_FACTORS = {1.15f, 1.27f, 1.39f};

    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint softPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ribbonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private int style;
    private float flowPhase;
    private float spinPhase;
    private float ripplePhase;
    private float pulsePhase;
    private float speedEase = 1f;

    private boolean paletteReady;
    private int paletteAccent;
    private int colorMain;
    private int colorCool;
    private int colorMint;
    private int brightMain;
    private int brightCool;
    private int brightMint;

    private boolean sweepReady;
    private float sweepCx;
    private float sweepCy;
    private SweepGradient auroraShader;
    private SweepGradient sonarShader;

    // Context for the current draw call.
    private float cx;
    private float cy;
    private float coreRadius;
    private float density;
    private float reach;
    private float activity;
    private float voice;
    private float span;
    private float maxReach;
    private float rippleReach;
    private float ringOutward;
    private float waveAmp;
    private float baseAlpha;
    private Canvas drawCanvas;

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
        fillPaint.setStyle(Paint.Style.FILL);
        dotPaint.setStyle(Paint.Style.FILL);
        ribbonPaint.setStyle(Paint.Style.STROKE);
        ribbonPaint.setStrokeCap(Paint.Cap.ROUND);
        ribbonPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    void setStyle(int style) {
        this.style = Math.max(0, Math.min(STYLE_COUNT - 1, style));
    }

    int getStyle() {
        return style;
    }

    /**
     * @param coreRadius radius of the circle that is wrapped by the waves
     * @param level      0..1 voice level (smoothed by the caller)
     * @param presence   0..1 visibility shimmer (smoothed by the caller)
     * @param intensity  0..1 active state (idle = 0, listening/recording/speaking = 1)
     * @param dt         frame delta in seconds
     * @param reach      maximal radial extent relative to coreRadius
     */
    void draw(Canvas canvas, float cx, float cy, float coreRadius, float level,
              float presence, float intensity, float dt, int accent, float density,
              float reach) {
        float vis = clamp01(presence);
        float act = clamp01(intensity);
        float lvl = clamp01(level) * act;
        if (vis <= 0.001f || coreRadius <= 0f) return;
        if (dt <= 0f) dt = 1f / 60f;
        if (dt > 0.08f) dt = 0.08f;

        ensurePalette(accent);
        this.drawCanvas = canvas;

        this.cx = cx;
        this.cy = cy;
        this.coreRadius = coreRadius;
        this.density = density;
        this.reach = Math.max(1.1f, reach);
        this.activity = act;
        this.voice = lvl;
        this.span = coreRadius * Math.max(0.18f, this.reach - 1.0f);
        this.maxReach = coreRadius * this.reach * 0.94f;
        this.rippleReach = Math.min(maxReach,
                coreRadius * (1.14f + 0.12f * Math.max(0f, this.reach - 1.0f))
                        + span * (0.42f * act + 0.58f * lvl));
        this.ringOutward = Math.max(0f, maxReach - coreRadius * RING_FACTORS[2])
                * (0.35f * act + 0.65f * lvl);
        this.waveAmp = coreRadius * 0.045f + coreRadius * 0.030f * act
                + span * 0.11f * lvl;
        this.baseAlpha = clamp01(vis * (0.40f + 0.18f * act + 0.42f * lvl));

        float targetSpeed = 1f + 0.55f * act + 1.35f * lvl;
        speedEase += (targetSpeed - speedEase)
                * (1f - (float) Math.exp(-dt / 0.45f));
        flowPhase = wrapAngle(flowPhase + dt * 0.80f * speedEase);
        spinPhase = wrapAngle(spinPhase + dt * 0.42f * speedEase);
        ripplePhase = frac(ripplePhase + dt * 0.19f * speedEase);
        pulsePhase = frac(pulsePhase + dt * 0.32f * speedEase);

        switch (style) {
            case STYLE_HALO:
                drawHalo(canvas);
                break;
            case STYLE_RIPPLE:
                drawRipple(canvas);
                break;
            case STYLE_ORBIT:
                drawOrbit(canvas);
                break;
            case STYLE_PULSE:
                drawPulse(canvas);
                break;
            case STYLE_AURORA:
                drawAurora(canvas);
                break;
            case STYLE_PLASMA:
                drawPlasma(canvas);
                break;
            case STYLE_EQUALIZER:
                drawEqualizer(canvas);
                break;
            case STYLE_SONAR:
                drawSonar(canvas);
                break;
            case STYLE_PARTICLES:
                drawParticles(canvas);
                break;
            case STYLE_RINGS:
            default:
                drawRings(canvas);
                break;
        }
    }

    private void drawRings(Canvas canvas) {
        float range = Math.max(0f, rippleReach - coreRadius * 1.10f);
        for (int k = 1; k >= 0; k--) {
            float p = frac(ripplePhase + k * 0.5f);
            float env = p * (1f - p) * 4f;
            if (env < 0.004f) continue;
            float r = coreRadius * 1.10f + range * p;
            float a = baseAlpha * env * (0.50f + 0.50f * activity)
                    * (0.95f - 0.25f * p);
            float amp = waveAmp * 0.55f * env * (1f - 0.55f * p);
            drawRing(canvas, r, amp, k == 0 ? 1 : 0, 2.1f + k * 1.8f,
                    a * 0.85f, 0.85f,
                    k == 0 ? colorCool : colorMain,
                    k == 0 ? brightCool : brightMain);
        }
        for (int i = 2; i >= 0; i--) {
            float breath = 1f + 0.012f * (float) Math.sin(pulsePhase * TWO_PI + i * 1.4f);
            float r = (coreRadius * RING_FACTORS[i]
                    + ringOutward * (0.25f + 0.25f * i)) * breath;
            float amp = waveAmp * RING_AMP[i];
            int color = i == 0 ? colorMain : (i == 1 ? colorCool : colorMint);
            int bright = i == 0 ? brightMain : (i == 1 ? brightCool : brightMint);
            drawRing(canvas, r, amp, i, 0.4f + i * 1.7f,
                    baseAlpha * RING_ALPHA[i], RING_WIDTH[i], color, bright);
        }
    }

    private void drawHalo(Canvas canvas) {
        float breath = (float) Math.sin(pulsePhase * TWO_PI * 0.75f);
        float alphaMod = 0.80f + 0.20f * breath;
        float expand = span * (0.07f * activity + 0.22f * voice);
        float amp = waveAmp * 0.50f;
        float r2 = coreRadius * (1.28f - 0.015f * breath) + expand * 1.15f;
        drawRing(canvas, r2, amp * 0.8f, 1, 2.6f,
                baseAlpha * 0.55f * alphaMod, 1.35f, colorCool, brightCool);
        float r1 = coreRadius * (1.12f + 0.018f * breath) + expand * 0.8f;
        drawRing(canvas, r1, amp, 0, 0.8f,
                baseAlpha * 0.95f * alphaMod, 1.75f, colorMain, brightMain);
        float range = Math.max(0f, rippleReach - coreRadius * 1.12f);
        float p = frac(ripplePhase + 0.2f);
        float env = p * (1f - p) * 4f;
        if (env > 0.005f) {
            float r = coreRadius * 1.12f + range * p;
            float a = baseAlpha * env * 0.55f * (0.55f + 0.45f * activity);
            drawRing(canvas, r, waveAmp * 0.4f * env, 2, 3.1f,
                    a, 1.0f, colorMint, brightMint);
        }
    }

    private void drawRipple(Canvas canvas) {
        float alpha = baseAlpha * 0.95f;
        float range = Math.max(0f, rippleReach - coreRadius * 1.08f);
        for (int k = 3; k >= 0; k--) {
            float p = frac(ripplePhase + k * 0.25f);
            float env = p * (1f - p) * 4f;
            if (env < 0.004f) continue;
            float r = coreRadius * 1.08f + range * p;
            float amp = (coreRadius * 0.025f + span * 0.035f * voice)
                    * env * (1f - 0.35f * p);
            float a = alpha * env * (0.55f + 0.45f * activity)
                    * (1f - 0.30f * p);
            int idx = k % 3;
            int color = idx == 0 ? colorMain : (idx == 1 ? colorCool : colorMint);
            int bright = idx == 0 ? brightMain : (idx == 1 ? brightCool : brightMint);
            drawRing(canvas, r, amp, idx, 0.6f + k * 1.3f,
                    a, 1.0f - 0.25f * p, color, bright);
        }
    }

    private void drawOrbit(Canvas canvas) {
        float expand = span * (0.06f * activity + 0.24f * voice);
        float sizeAmp = coreRadius * 0.03f + span * 0.045f * voice;
        for (int i = 2; i >= 0; i--) {
            float r = coreRadius * (1.18f + 0.105f * i) + expand * (0.60f + 0.25f * i);
            float tilt = 0.62f + 0.11f * (i % 2)
                    + 0.035f * (float) Math.sin(pulsePhase * TWO_PI + i * 1.7f);
            float rot = spinPhase * (1f + 0.22f * i) + i * 2.1f;
            float amp = sizeAmp * (1f - 0.16f * i)
                    * (0.85f + 0.15f * (float) Math.sin(flowPhase * 0.8f + i));
            float cosR = (float) Math.cos(rot);
            float sinR = (float) Math.sin(rot);
            path.reset();
            for (int j = 0; j < SAMPLES; j++) {
                float theta = TWO_PI * j / SAMPLES;
                float wobble = undulation(i, theta, 0.8f + i * 1.3f) * amp;
                float x0 = (r + wobble) * (float) Math.cos(theta);
                float y0 = tilt * (r + wobble) * (float) Math.sin(theta);
                float x = cx + x0 * cosR - y0 * sinR;
                float y = cy + x0 * sinR + y0 * cosR;
                if (j == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            path.close();
            float a = baseAlpha * (i == 0 ? 0.95f : (i == 1 ? 0.68f : 0.48f));
            int color = i == 0 ? colorMain : (i == 1 ? colorCool : colorMint);
            int bright = i == 0 ? brightMain : (i == 1 ? brightCool : brightMint);
            drawPathLayers(path, a, i == 0 ? 1f : (i == 1 ? 0.9f : 0.8f),
                    color, bright);
            float dotTheta = spinPhase * 1.5f + i * 2.0f;
            float dr = r * 0.98f;
            float dx0 = dr * (float) Math.cos(dotTheta);
            float dy0 = tilt * dr * (float) Math.sin(dotTheta);
            float dx = cx + dx0 * cosR - dy0 * sinR;
            float dy = cy + dx0 * sinR + dy0 * cosR;
            float dotR = Math.max(1.4f * density, coreRadius * 0.024f * (1f + 0.5f * voice));
            drawDot(dx, dy, dotR, clamp01(a * (0.75f + 0.25f * voice)), color, bright);
        }
    }

    private void drawPulse(Canvas canvas) {
        float beat = 0.5f + 0.5f * (float) Math.sin(pulsePhase * TWO_PI);
        float alpha = baseAlpha * 0.95f;
        float expand = coreRadius * 0.03f * beat
                + span * (0.025f * activity * beat + 0.05f * voice);
        float amp = (coreRadius * 0.04f + span * 0.055f * voice) * (0.72f + 0.28f * beat);
        drawRing(canvas, coreRadius * 1.14f + expand, amp, 0, 0.4f,
                alpha * (0.72f + 0.28f * beat), 1.55f, colorMain, brightMain);
        drawRing(canvas, coreRadius * 1.29f + expand * 0.8f, amp * 0.8f, 1, 2.0f,
                alpha * 0.62f * (0.62f + 0.38f * beat), 1.15f, colorCool, brightCool);
        float range = Math.max(0f, rippleReach - coreRadius * 1.10f);
        for (int k = 1; k >= 0; k--) {
            float p = frac(pulsePhase + k * 0.5f);
            float env = p * (1f - p) * 4f;
            if (env < 0.005f) continue;
            float r = coreRadius * 1.10f + range * p;
            float ampP = amp * 0.65f * env * (1f - 0.45f * p);
            float a = alpha * env * (0.55f + 0.45f * activity) * (1f - 0.25f * p);
            drawRing(canvas, r, ampP, k == 0 ? 2 : 0, 1.2f + k * 1.5f,
                    a, 0.95f - 0.15f * p,
                    k == 0 ? colorMint : colorCool,
                    k == 0 ? brightMint : brightCool);
        }
    }

    private void drawAurora(Canvas canvas) {
        ensureSweep();
        float expand = span * (0.06f * activity + 0.16f * voice);
        float amp = coreRadius * 0.035f + coreRadius * 0.02f * activity
                + span * 0.06f * voice;
        for (int i = 2; i >= 0; i--) {
            float r = coreRadius * AURORA_FACTORS[i] + expand * (0.5f + 0.25f * i);
            float a = baseAlpha * (i == 0 ? 0.95f : (i == 1 ? 0.70f : 0.48f));
            float w = Math.max(coreRadius * 0.065f, 2.8f * density)
                    * (1f - 0.14f * i) * (1f + 0.65f * voice);
            buildWavyPath(r, amp * (1f - 0.15f * i), i, 0.5f + i * 1.6f);
            float deg = (float) Math.toDegrees(
                    spinPhase * (i == 1 ? -0.85f : 1f) + i * 1.25f);
            canvas.save();
            canvas.rotate(deg, cx, cy);
            ribbonPaint.setShader(auroraShader);
            ribbonPaint.setStrokeWidth(w * 2.0f);
            ribbonPaint.setAlpha((int) (255f * clamp01(a * 0.30f)));
            canvas.drawPath(path, ribbonPaint);
            ribbonPaint.setStrokeWidth(w);
            ribbonPaint.setAlpha((int) (255f * clamp01(a * 0.68f)));
            canvas.drawPath(path, ribbonPaint);
            ribbonPaint.setStrokeWidth(Math.max(1.15f * density, coreRadius * 0.018f)
                    * (1f + 0.25f * voice));
            ribbonPaint.setAlpha((int) (255f * clamp01(a * 0.92f)));
            canvas.drawPath(path, ribbonPaint);
            canvas.restore();
        }
        ribbonPaint.setShader(null);
    }

    private void drawPlasma(Canvas canvas) {
        float baseR = coreRadius * (1.12f + 0.035f * activity + 0.07f * voice)
                + span * (0.03f * activity + 0.16f * voice);
        float deform = 0.035f + 0.025f * activity + 0.070f * voice;
        for (int i = 2; i >= 0; i--) {
            float r = baseR * (0.94f + 0.11f * i);
            int color = i == 0 ? colorMain : (i == 1 ? colorCool : colorMint);
            int bright = i == 0 ? brightMain : (i == 1 ? brightCool : brightMint);
            buildBlobPath(r, deform * (1f - 0.12f * i), i);
            float a = baseAlpha * (i == 0 ? 1f : (i == 1 ? 0.78f : 0.58f));
            int fillA = (int) (255f * clamp01(
                    a * (0.18f + 0.16f * voice + 0.05f * activity)));
            fillPaint.setColor(withAlpha(color, fillA));
            canvas.drawPath(path, fillPaint);
            drawPathLayers(path, a * 0.90f, i == 0 ? 1.0f : 0.82f, color, bright);
        }
    }

    private void drawEqualizer(Canvas canvas) {
        float inner = coreRadius * (1.08f + 0.015f * activity);
        float maxLen = Math.max(0f,
                coreRadius * reach * 0.95f - inner - 3f * density);
        float presence = clamp01(0.18f + 0.22f * activity + 0.60f * voice);
        float rot = spinPhase * 0.35f;
        int bars = 36;
        float crispW = Math.max(1.8f * density, coreRadius * 0.026f)
                * (0.85f + 0.25f * voice);
        for (int i = 0; i < bars; i++) {
            float angle = TWO_PI * i / bars + rot;
            float wave = 0.55f + 0.45f * (float) (
                    0.62f * Math.sin(3f * angle + flowPhase * 1.6f)
                            + 0.38f * Math.sin(5f * angle - flowPhase * 1.2f + 1.1f));
            wave = clamp01(wave);
            float tall = clamp01(presence * (0.32f + 0.68f * wave));
            float len = maxLen * tall;
            if (len < 0.5f) continue;
            float c = (float) Math.cos(angle);
            float s = (float) Math.sin(angle);
            float x0 = cx + c * inner;
            float y0 = cy + s * inner;
            float x1 = cx + c * (inner + len);
            float y1 = cy + s * (inner + len);
            int idx = Math.min(2, (i * 3) / bars);
            int color = idx == 0 ? colorMain : (idx == 1 ? colorCool : colorMint);
            int bright = idx == 0 ? brightMain : (idx == 1 ? brightCool : brightMint);
            float a = baseAlpha * (0.55f + 0.45f * wave);
            glowPaint.setColor(withAlpha(color, (int) (255f * clamp01(a * 0.30f))));
            glowPaint.setStrokeWidth(crispW * 2.4f);
            canvas.drawLine(x0, y0, x1, y1, glowPaint);
            linePaint.setColor(withAlpha(bright, (int) (255f * clamp01(a * 0.95f))));
            linePaint.setStrokeWidth(crispW);
            canvas.drawLine(x0, y0, x1, y1, linePaint);
        }
        drawRing(canvas, coreRadius * (1.06f + 0.012f * activity),
                coreRadius * 0.02f + span * 0.025f * voice,
                0, 0.8f, baseAlpha * 0.55f, 0.8f, colorMain, brightMain);
    }

    private void drawSonar(Canvas canvas) {
        ensureSweep();
        float expand = span * (0.03f * activity + 0.10f * voice);
        float ringR = coreRadius * (1.15f + 0.04f * activity) + expand;
        drawRing(canvas, ringR, coreRadius * 0.03f + span * 0.04f * voice,
                1, 1.3f, baseAlpha * 0.55f, 0.9f, colorMain, brightMain);
        float beamR = coreRadius * (1.14f + 0.05f * activity)
                + span * (0.04f * activity + 0.14f * voice);
        float beamW = Math.max(coreRadius * 0.075f, 3.2f * density)
                * (1f + 0.55f * voice);
        float deg = (float) Math.toDegrees(spinPhase * 1.35f);
        canvas.save();
        canvas.rotate(deg, cx, cy);
        ribbonPaint.setShader(sonarShader);
        ribbonPaint.setStrokeWidth(beamW * 2.1f);
        ribbonPaint.setAlpha((int) (255f * clamp01(baseAlpha * 0.30f)));
        canvas.drawCircle(cx, cy, beamR, ribbonPaint);
        ribbonPaint.setStrokeWidth(beamW);
        ribbonPaint.setAlpha((int) (255f * clamp01(baseAlpha * 0.62f)));
        canvas.drawCircle(cx, cy, beamR, ribbonPaint);
        ribbonPaint.setStrokeWidth(Math.max(1.15f * density, coreRadius * 0.018f)
                * (1f + 0.25f * voice));
        ribbonPaint.setAlpha((int) (255f * clamp01(baseAlpha * 0.95f)));
        canvas.drawCircle(cx, cy, beamR, ribbonPaint);
        canvas.restore();
        ribbonPaint.setShader(null);
        float range = Math.max(0f, rippleReach - coreRadius * 1.10f);
        for (int k = 1; k >= 0; k--) {
            float p = frac(ripplePhase + k * 0.5f);
            float env = p * (1f - p) * 4f;
            if (env < 0.005f) continue;
            float r = coreRadius * 1.10f + range * p;
            float amp = (coreRadius * 0.025f + span * 0.035f * voice)
                    * env * (1f - 0.35f * p);
            float a = baseAlpha * env * (0.65f + 0.35f * activity)
                    * (1f - 0.25f * p);
            drawRing(canvas, r, amp, k == 0 ? 0 : 2, 1.1f + k * 2.3f,
                    a, 0.85f,
                    k == 0 ? colorCool : colorMint,
                    k == 0 ? brightCool : brightMint);
        }
    }

    private void drawParticles(Canvas canvas) {
        float expand = span * (0.04f * activity + 0.14f * voice);
        drawRing(canvas, coreRadius * 1.14f + expand * 0.6f,
                coreRadius * 0.025f + span * 0.02f * voice,
                0, 0.5f, baseAlpha * 0.32f, 0.75f, colorMain, brightMain);
        drawRing(canvas, coreRadius * 1.33f + expand * 0.9f,
                coreRadius * 0.025f + span * 0.02f * voice,
                1, 2.1f, baseAlpha * 0.25f, 0.70f, colorCool, brightCool);
        float maxParticleReach = coreRadius * reach * 0.92f;
        float factor = clamp01(0.22f * activity + 0.78f * voice);
        float baseSize = Math.max(1.25f * density,
                coreRadius * (0.020f + 0.014f * activity + 0.018f * voice));
        int count = 18;
        for (int i = 0; i < count; i++) {
            int band = i % 4;
            float bandT = band / 3f;
            float baseR = coreRadius * (1.12f + 0.36f * bandT);
            float outerR = maxParticleReach * (0.92f + 0.08f * bandT);
            float r = baseR + (outerR - baseR) * factor * (0.45f + 0.55f * bandT);
            float tilt = 0.68f + 0.12f * (band % 2)
                    + 0.05f * (float) Math.sin(pulsePhase * TWO_PI + band * 1.35f);
            float dir = (band % 2 == 0) ? 1f : -0.82f;
            float orbit = i * 2.399963f + spinPhase * (0.95f + 0.12f * band) * dir;
            float x0 = (float) Math.cos(orbit) * r;
            float y0 = (float) Math.sin(orbit) * r * tilt;
            float rot = band * 1.05f + 0.25f;
            float cosRot = (float) Math.cos(rot);
            float sinRot = (float) Math.sin(rot);
            float x = cx + x0 * cosRot - y0 * sinRot;
            float y = cy + x0 * sinRot + y0 * cosRot;
            float twinkle = 0.65f + 0.35f * (float) Math.sin(flowPhase * 1.4f + i * 1.7f);
            float a = clamp01(baseAlpha * twinkle * (0.55f + 0.45f * activity));
            if (a < 0.01f) continue;
            int ci = i % 3;
            int color = ci == 0 ? colorMain : (ci == 1 ? colorCool : colorMint);
            int bright = ci == 0 ? brightMain : (ci == 1 ? brightCool : brightMint);
            float size = baseSize * (0.72f + 0.18f * (i % 4)) * (1f + 0.35f * voice);
            dotPaint.setColor(withAlpha(color, (int) (255f * clamp01(a * 0.32f))));
            canvas.drawCircle(x, y, size * 2.9f, dotPaint);
            dotPaint.setColor(withAlpha(bright, (int) (255f * clamp01(a))));
            canvas.drawCircle(x, y, size, dotPaint);
        }
    }

    private void buildWavyPath(float radius, float amplitude, int shape, float seed) {
        path.reset();
        for (int i = 0; i < SAMPLES; i++) {
            float angle = TWO_PI * i / SAMPLES;
            float r = radius + amplitude * undulation(shape, angle, seed);
            float x = cx + (float) Math.cos(angle) * r;
            float y = cy + (float) Math.sin(angle) * r;
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.close();
    }

    private void buildBlobPath(float radius, float deform, int seed) {
        path.reset();
        float spinSign = seed == 1 ? -1f : 1f;
        float angA = spinPhase * spinSign + seed * 1.9f;
        float angB = -spinPhase * 0.75f + seed * 2.4f + flowPhase * 0.55f;
        float angC = flowPhase * 1.05f + seed * 0.7f;
        for (int j = 0; j < SAMPLES; j++) {
            float angle = TWO_PI * j / SAMPLES;
            float w = 0.50f * (float) Math.sin(2f * angle + angA)
                    + 0.32f * (float) Math.sin(3f * angle + angB)
                    + 0.18f * (float) Math.sin(5f * angle + angC);
            float r = radius * (1f + deform * w * 1.55f);
            float x = cx + (float) Math.cos(angle) * r;
            float y = cy + (float) Math.sin(angle) * r;
            if (j == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.close();
    }

    private void drawRing(Canvas canvas, float radius, float amplitude, int shape,
                          float seed, float alpha, float widthScale,
                          int color, int brightColor) {
        if (alpha <= 0.002f) return;
        buildWavyPath(radius, amplitude, shape, seed);
        drawPathLayers(path, alpha, widthScale, color, brightColor);
    }

    private void drawPathLayers(Path target, float alpha, float widthScale,
                                int color, int brightColor) {
        if (alpha <= 0.002f) return;
        float glowBase = Math.max(4.5f * density, coreRadius * 0.09f) * widthScale;
        float crispBase = Math.max(1.15f * density, coreRadius * 0.017f) * widthScale;
        glowPaint.setColor(withAlpha(color, (int) (255f * clamp01(alpha * 0.32f))));
        glowPaint.setStrokeWidth(glowBase * (1f + 0.45f * voice));
        drawCanvas.drawPath(target, glowPaint);
        softPaint.setColor(withAlpha(brightColor, (int) (255f * clamp01(alpha * 0.42f))));
        softPaint.setStrokeWidth(glowBase * 0.45f);
        drawCanvas.drawPath(target, softPaint);
        linePaint.setColor(withAlpha(brightColor, (int) (255f * clamp01(alpha * 0.95f))));
        linePaint.setStrokeWidth(crispBase * (1f + 0.15f * voice));
        drawCanvas.drawPath(target, linePaint);
    }

    private void drawDot(float x, float y, float radius, float alpha,
                         int color, int brightColor) {
        if (alpha <= 0.002f) return;
        dotPaint.setColor(withAlpha(color, (int) (255f * clamp01(alpha * 0.34f))));
        drawCanvas.drawCircle(x, y, radius * 2.8f, dotPaint);
        dotPaint.setColor(withAlpha(brightColor, (int) (255f * clamp01(alpha))));
        drawCanvas.drawCircle(x, y, radius, dotPaint);
    }

    private float undulation(int shape, float angle, float seed) {
        switch (shape % 3) {
            case 1:
                return 0.58f * (float) Math.sin(4f * angle - flowPhase * 0.95f + seed)
                        + 0.42f * (float) Math.sin(2f * angle + flowPhase * 1.15f + seed * 1.3f);
            case 2:
                return 0.55f * (float) Math.sin(2f * angle - flowPhase * 0.72f + seed)
                        + 0.45f * (float) Math.sin(5f * angle + flowPhase * 1.05f + seed * 0.8f);
            default:
                return 0.62f * (float) Math.sin(3f * angle + flowPhase + seed)
                        + 0.38f * (float) Math.sin(5f * angle - flowPhase * 1.35f + seed * 1.7f);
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
        sweepReady = false;
    }

    private void ensureSweep() {
        if (sweepReady && Math.abs(sweepCx - cx) < 0.5f && Math.abs(sweepCy - cy) < 0.5f) {
            return;
        }
        sweepReady = true;
        sweepCx = cx;
        sweepCy = cy;
        int transparent = Color.TRANSPARENT;
        int[] auroraColors = {
                transparent, withAlpha(brightCool, 255), transparent,
                withAlpha(brightMint, 255), transparent,
                withAlpha(brightMain, 255), transparent, transparent
        };
        float[] auroraPositions = {0f, 0.12f, 0.26f, 0.42f, 0.56f, 0.72f, 0.86f, 1f};
        auroraShader = new SweepGradient(cx, cy, auroraColors, auroraPositions);
        int[] sonarColors = {
                transparent, withAlpha(brightCool, 255),
                withAlpha(colorCool, 145), transparent, transparent
        };
        float[] sonarPositions = {0f, 0.07f, 0.16f, 0.34f, 1f};
        sonarShader = new SweepGradient(cx, cy, sonarColors, sonarPositions);
    }

    private static float wrapAngle(float value) {
        float wrapped = value % TWO_PI;
        return wrapped < 0f ? wrapped + TWO_PI : wrapped;
    }

    private static float frac(float value) {
        return value - (float) Math.floor(value);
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
