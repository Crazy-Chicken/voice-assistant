package com.opencode.voice;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * Animated assistant orb used on the main screen.
 *
 * The orb floats above a layered Siri-style voice ribbon. All motion is
 * time-step based and smoothed, so voice level changes turn into a calm,
 * continuous wave swell instead of frame-to-frame jitter. Listening and
 * speaking share the same ribbon language: listening reacts to the user's
 * gated microphone level, speaking to TTS playback (with a gentle synthetic
 * envelope between words).
 */
public class VoiceOrbView extends View {
    public enum State {
        IDLE,
        LISTENING,
        THINKING,
        SPEAKING,
        ERROR
    }

    private static final int WAVE_CURVES = 4;
    private static final int WAVE_SAMPLES = 128;
    private static final float[] WAVE_CENTER = {-0.35f, 0.40f, 0.05f, -0.70f};
    private static final float[] WAVE_FREQ_MUL = {1.00f, 1.30f, 0.75f, 1.55f};
    private static final float[] WAVE_FLOW_MUL = {1.00f, 1.20f, 0.85f, 1.40f};
    private static final float[] WAVE_WOBBLE_RATE = {1.30f, 1.70f, 2.10f, 1.10f};
    private static final float[] WAVE_WOBBLE_SEED = {0.30f, 2.10f, 4.20f, 5.40f};
    private static final float[] WAVE_CURVE_AMP = {1.00f, 0.90f, 0.80f, 0.70f};
    private static final float[] WAVE_INITIAL_PHASE = {0.30f, 2.10f, 4.20f, 5.40f};
    private static final float WAVE_LOCAL_WIDTH = 1.32f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint waveFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint waveStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path micPath = new Path();
    private final Path wavePath = new Path();
    private final float[] waveXn = new float[WAVE_SAMPLES + 1];
    private final float[] waveEdge = new float[WAVE_SAMPLES + 1];
    private final float[] waveYs = new float[WAVE_SAMPLES + 1];
    private final float[] wavePhase = new float[WAVE_CURVES];
    private final LinearGradient[] waveFillShaders = new LinearGradient[WAVE_CURVES];
    private final LinearGradient[] waveLineShaders = new LinearGradient[WAVE_CURVES];

    private final int primary;
    private final int primaryDim;
    private final int onPrimary;
    private final int error;

    private State state = State.IDLE;
    private float targetLevel;
    private float visualLevel;
    private float visualEnergy = 0.35f;
    private float visualOrbScale = 1f;
    private long lastFrameAt;
    private float animationTime;

    // Smoothed wave parameters. State changes ease into the new look instead
    // of snapping, and voice level only changes amplitude/speed smoothly.
    private float waveAmpBase = 0.014f;
    private float waveAmpLevel;
    private float waveFreqBase = 1.15f;
    private float waveFreqLevel;
    private float waveFlowBase = 0.55f;
    private float waveFlowLevel;
    private float waveSpread = 0.12f;
    private float waveFillAlpha = 0.075f;
    private float waveLineAlpha = 0.30f;
    private float wavePresence = 0.75f;

    private int waveShaderAccent;
    private float waveShaderWidth = -1f;
    private float waveShaderPad = -1f;

    public VoiceOrbView(Context context) {
        this(context, null);
    }

    public VoiceOrbView(Context context, AttributeSet attrs) {
        super(context, attrs);
        primary = ThemeManager.color(context, R.color.primary);
        primaryDim = ThemeManager.color(context, R.color.primary_dim);
        onPrimary = ThemeManager.color(context, R.color.on_primary);
        error = ThemeManager.color(context, R.color.error);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        waveFill.setStyle(Paint.Style.FILL);
        waveStroke.setStyle(Paint.Style.STROKE);
        waveStroke.setStrokeCap(Paint.Cap.ROUND);
        waveStroke.setStrokeJoin(Paint.Join.ROUND);
        for (int i = 0; i <= WAVE_SAMPLES; i++) {
            float n = (i / (float) WAVE_SAMPLES) * 2f - 1f;
            waveXn[i] = n * 2f;
            float edge = 1f - n * n;
            waveEdge[i] = edge * edge;
        }
        for (int i = 0; i < WAVE_CURVES; i++) {
            wavePhase[i] = WAVE_INITIAL_PHASE[i];
        }
        setClickable(true);
        setFocusable(true);
    }

    public void setState(State next) {
        if (state == next) return;
        state = next;
        targetLevel = 0f;
        invalidate();
    }

    public State getState() {
        return state;
    }

    public void setLevel(float level) {
        targetLevel = Math.max(0f, Math.min(1f, level));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desired = dp(280);
        int width = resolveSize(desired, widthMeasureSpec);
        int height = resolveSize(desired, heightMeasureSpec);
        int size = Math.min(width, height);
        setMeasuredDimension(size, size);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;
        float cx = w / 2f;
        long now = SystemClock.uptimeMillis();
        float dt = lastFrameAt == 0L ? (1f / 60f) : (now - lastFrameAt) / 1000f;
        lastFrameAt = now;
        if (dt <= 0f || dt > 0.08f) dt = 1f / 60f;
        animationTime += dt;

        // Smooth the incoming 20 Hz level twice over: a quick attack for
        // responsiveness and a slower release so syllables blend into a wave
        // instead of flickering.
        boolean active = state == State.LISTENING || state == State.SPEAKING;
        float levelTarget = active ? targetLevel : 0f;
        float tau = levelTarget > visualLevel ? 0.085f : 0.26f;
        visualLevel += (levelTarget - visualLevel) * (1f - (float) Math.exp(-dt / tau));
        if (visualLevel < 0.002f) visualLevel = 0f;

        int accent = state == State.ERROR ? error : primary;
        float slowBreath = 0.5f + 0.5f * (float) Math.sin(animationTime * 1.15f);

        // Speech envelope. Neural TTS feeds real playback RMS through
        // setLevel(); a slow synthetic swell keeps the ribbon alive between
        // words without competing with the real level. Listening uses only
        // the gated microphone level, so silence is genuinely still.
        float speech = 0f;
        if (state == State.SPEAKING) {
            float t = animationTime;
            float synthetic = 0.50f
                    + 0.16f * (float) Math.sin(t * 1.25f)
                    + 0.08f * (float) Math.sin(t * 2.05f + 1.2f);
            speech = clamp01(0.16f + 0.62f * visualLevel + 0.22f * synthetic);
        } else if (state == State.LISTENING) {
            speech = visualLevel;
        }

        float energyTarget;
        switch (state) {
            case LISTENING:
                energyTarget = 0.38f + 0.34f * speech;
                break;
            case THINKING:
                energyTarget = 0.42f + 0.10f * slowBreath;
                break;
            case SPEAKING:
                energyTarget = 0.44f + 0.36f * speech;
                break;
            case ERROR:
                energyTarget = 0.34f;
                break;
            default:
                energyTarget = 0.34f + 0.06f * slowBreath;
                break;
        }
        visualEnergy += (energyTarget - visualEnergy)
                * (1f - (float) Math.exp(-5.5f * dt));

        float base = Math.min(w, h) * 0.275f;
        float orbCy = h * 0.435f;
        float orbScaleTarget;
        if (state == State.LISTENING) {
            orbScaleTarget = 1f + 0.020f * speech;
        } else if (state == State.SPEAKING) {
            orbScaleTarget = 1f + 0.028f * speech + 0.005f * slowBreath;
        } else if (state == State.THINKING) {
            orbScaleTarget = 1f + 0.010f * slowBreath;
        } else {
            orbScaleTarget = 1f + 0.005f * slowBreath;
        }
        visualOrbScale += (orbScaleTarget - visualOrbScale)
                * (1f - (float) Math.exp(-7f * dt));
        float orbRadius = base * visualOrbScale;

        // Outer glow, kept inside the square view so its bounds never show.
        float maxGlow = Math.min(Math.min(cx, w - cx), Math.min(orbCy, h - orbCy)) - dp(1f);
        float glowRadius = Math.min(base * (1.25f + 0.28f * visualEnergy), maxGlow);
        glowRadius = Math.max(base * 1.05f, glowRadius);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(
                cx, orbCy, glowRadius,
                new int[]{withAlpha(accent, 70 + (int) (36 * visualEnergy)),
                        withAlpha(accent, 22), Color.TRANSPARENT},
                new float[]{0f, 0.56f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx, orbCy, glowRadius, paint);
        paint.setShader(null);

        drawWaveRibbons(canvas, w, h, accent, speech, dt);

        // Main orb.
        paint.setStyle(Paint.Style.FILL);
        float highlight = 0.24f + 0.14f * speech + 0.03f * slowBreath;
        paint.setShader(new RadialGradient(
                cx - orbRadius * 0.26f, orbCy - orbRadius * 0.32f, orbRadius * 1.32f,
                new int[]{lighten(accent, highlight), accent, primaryDim},
                new float[]{0f, 0.60f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx, orbCy, orbRadius, paint);
        paint.setShader(null);

        // Soft shadow inside the lower-right edge adds a third dimension.
        paint.setShader(new RadialGradient(
                cx + orbRadius * 0.24f, orbCy + orbRadius * 0.34f, orbRadius * 1.12f,
                new int[]{Color.TRANSPARENT, withAlpha(Color.BLACK, 0),
                        withAlpha(Color.BLACK, 48)},
                new float[]{0f, 0.68f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx, orbCy, orbRadius, paint);
        paint.setShader(null);

        // Specular spot: moves slightly with the level and gives the orb a
        // rounded, lit-from-above look.
        float spotX = cx - orbRadius * 0.27f + speech * orbRadius * 0.025f;
        float spotY = orbCy - orbRadius * 0.33f + speech * orbRadius * 0.018f;
        paint.setShader(new RadialGradient(
                spotX, spotY, orbRadius * (0.52f + 0.08f * speech),
                new int[]{withAlpha(Color.WHITE, 55 + (int) (35 * speech)),
                        withAlpha(Color.WHITE, 12), Color.TRANSPARENT},
                new float[]{0f, 0.48f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx, orbCy, orbRadius, paint);
        paint.setShader(null);

        // Inner glass rim.
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(2f));
        stroke.setColor(withAlpha(Color.WHITE, 75 + (int) (30 * speech)));
        canvas.drawCircle(cx, orbCy, orbRadius * 0.92f, stroke);
        stroke.setStrokeWidth(dp(1f));
        stroke.setColor(withAlpha(Color.WHITE, 32 + (int) (28 * speech)));
        canvas.drawCircle(cx, orbCy, orbRadius * 0.74f, stroke);

        // Rim light on the upper-left edge.
        RectF rim = new RectF(cx - orbRadius * 0.92f, orbCy - orbRadius * 0.92f,
                cx + orbRadius * 0.92f, orbCy + orbRadius * 0.92f);
        stroke.setStrokeWidth(dp(2.2f));
        stroke.setColor(withAlpha(Color.WHITE, 70 + (int) (70 * speech)));
        canvas.drawArc(rim, 198f, 82f, false, stroke);

        if (state == State.SPEAKING) {
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(1.3f));
            stroke.setColor(withAlpha(Color.WHITE, 34 + (int) (70 * speech)));
            canvas.drawCircle(cx, orbCy, orbRadius * (0.58f + 0.05f * speech), stroke);
        }

        if (state == State.THINKING) {
            float arcRadius = base * 0.78f;
            RectF arc = new RectF(cx - arcRadius, orbCy - arcRadius,
                    cx + arcRadius, orbCy + arcRadius);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(3f));
            stroke.setColor(withAlpha(Color.WHITE, 220));
            float angle = (animationTime * 150f) % 360f;
            canvas.drawArc(arc, angle, 78f, false, stroke);
        }

        // Microphone glyph. It breathes with the input/playback level too.
        float micScale = (base / 46f) * (1f
                + (state == State.SPEAKING ? 0.04f * speech
                : state == State.LISTENING ? 0.03f * speech : 0f));
        drawMic(canvas, cx, orbCy, micScale, state == State.ERROR ? error : onPrimary);

        postInvalidateOnAnimation();
    }

    private void drawWaveRibbons(Canvas canvas, float w, float h, int accent,
                                 float speech, float dt) {
        float tAmpBase;
        float tAmpLevel;
        float tFreqBase;
        float tFreqLevel;
        float tFlowBase;
        float tFlowLevel;
        float tSpread;
        float tFill;
        float tLine;
        float tPresence;
        switch (state) {
            case LISTENING:
                tAmpBase = 0.006f;
                tAmpLevel = 0.72f;
                tFreqBase = 2.05f;
                tFreqLevel = 1.20f;
                tFlowBase = 1.15f;
                tFlowLevel = 1.05f;
                tSpread = 0.44f;
                tFill = 0.25f;
                tLine = 0.86f;
                tPresence = 0.18f + 0.82f * speech;
                break;
            case SPEAKING:
                tAmpBase = 0.018f;
                tAmpLevel = 0.68f;
                tFreqBase = 2.20f;
                tFreqLevel = 1.35f;
                tFlowBase = 1.45f;
                tFlowLevel = 0.95f;
                tSpread = 0.56f;
                tFill = 0.27f;
                tLine = 0.90f;
                tPresence = 0.62f + 0.38f * speech;
                break;
            case THINKING:
                tAmpBase = 0.028f;
                tAmpLevel = 0f;
                tFreqBase = 1.40f;
                tFreqLevel = 0f;
                tFlowBase = 0.70f;
                tFlowLevel = 0f;
                tSpread = 0.14f;
                tFill = 0.10f;
                tLine = 0.42f;
                tPresence = 0.75f;
                break;
            case ERROR:
                tAmpBase = 0.016f;
                tAmpLevel = 0f;
                tFreqBase = 1.20f;
                tFreqLevel = 0f;
                tFlowBase = 0.50f;
                tFlowLevel = 0f;
                tSpread = 0.14f;
                tFill = 0.08f;
                tLine = 0.35f;
                tPresence = 0.65f;
                break;
            default:
                tAmpBase = 0.014f;
                tAmpLevel = 0f;
                tFreqBase = 1.15f;
                tFreqLevel = 0f;
                tFlowBase = 0.55f;
                tFlowLevel = 0f;
                tSpread = 0.12f;
                tFill = 0.075f;
                tLine = 0.30f;
                tPresence = 0.75f;
                break;
        }
        float ease = 1f - (float) Math.exp(-5.5f * dt);
        waveAmpBase += (tAmpBase - waveAmpBase) * ease;
        waveAmpLevel += (tAmpLevel - waveAmpLevel) * ease;
        waveFreqBase += (tFreqBase - waveFreqBase) * ease;
        waveFreqLevel += (tFreqLevel - waveFreqLevel) * ease;
        waveFlowBase += (tFlowBase - waveFlowBase) * ease;
        waveFlowLevel += (tFlowLevel - waveFlowLevel) * ease;
        waveSpread += (tSpread - waveSpread) * ease;
        waveFillAlpha += (tFill - waveFillAlpha) * ease;
        waveLineAlpha += (tLine - waveLineAlpha) * ease;
        wavePresence += (tPresence - wavePresence) * ease;

        float level = state == State.LISTENING || state == State.SPEAKING ? speech : 0f;
        float amplitudeScale = waveAmpBase + waveAmpLevel * level;
        float freq = waveFreqBase + waveFreqLevel * level;
        float flow = waveFlowBase + waveFlowLevel * level;
        float presence = clamp01(wavePresence);
        int fillAlpha = (int) (255f * clamp01(waveFillAlpha * presence));
        int lineAlpha = (int) (255f * clamp01(waveLineAlpha * presence));
        if (fillAlpha <= 0 && lineAlpha <= 0) return;

        float pad = Math.max(dp(6f), w * 0.03f);
        float span = w - pad * 2f;
        float centerY = h * 0.79f;
        float halfHeight = h * 0.094f;
        ensureWaveShaders(accent, w, pad);

        for (int i = 0; i < WAVE_CURVES; i++) {
            wavePhase[i] += dt * flow * WAVE_FLOW_MUL[i];
            float wobble = 1f - 0.24f * (0.5f + 0.5f * (float) Math.sin(
                    animationTime * WAVE_WOBBLE_RATE[i] + WAVE_WOBBLE_SEED[i]));
            float amp = amplitudeScale * WAVE_CURVE_AMP[i] * wobble * halfHeight;
            if (amp < 0.08f) continue;
            float curveCenter = waveSpread * WAVE_CENTER[i];
            float fk = freq * WAVE_FREQ_MUL[i];
            float ph = wavePhase[i];
            for (int j = 0; j <= WAVE_SAMPLES; j++) {
                float localX = (waveXn[j] - curveCenter) / WAVE_LOCAL_WIDTH;
                float localX2 = localX * localX;
                float local = 2f / (2f + localX2 * localX2);
                local *= local;
                waveYs[j] = amp * waveEdge[j] * local
                        * (float) Math.sin(fk * waveXn[j] - ph);
            }
            wavePath.reset();
            wavePath.moveTo(pad, centerY - waveYs[0]);
            for (int j = 1; j <= WAVE_SAMPLES; j++) {
                float x = pad + span * (j / (float) WAVE_SAMPLES);
                wavePath.lineTo(x, centerY - waveYs[j]);
            }
            for (int j = WAVE_SAMPLES; j >= 0; j--) {
                float x = pad + span * (j / (float) WAVE_SAMPLES);
                wavePath.lineTo(x, centerY + waveYs[j]);
            }
            wavePath.close();

            waveFill.setShader(waveFillShaders[i]);
            waveFill.setAlpha(fillAlpha);
            canvas.drawPath(wavePath, waveFill);

            waveStroke.setShader(waveLineShaders[i]);
            waveStroke.setStrokeWidth(dp(6.0f + 3.2f * level));
            waveStroke.setAlpha((int) (lineAlpha * 0.18f));
            canvas.drawPath(wavePath, waveStroke);
            waveStroke.setStrokeWidth(dp(2.6f));
            waveStroke.setAlpha((int) (lineAlpha * 0.32f));
            canvas.drawPath(wavePath, waveStroke);
            waveStroke.setStrokeWidth(dp(1.15f + 0.20f * level));
            waveStroke.setAlpha((int) (lineAlpha * 0.92f));
            canvas.drawPath(wavePath, waveStroke);
        }
    }

    private void ensureWaveShaders(int accent, float width, float pad) {
        if (waveShaderAccent == accent
                && Math.abs(waveShaderWidth - width) < 0.5f
                && Math.abs(waveShaderPad - pad) < 0.5f) {
            return;
        }
        waveShaderAccent = accent;
        waveShaderWidth = width;
        waveShaderPad = pad;
        float x0 = pad;
        float x1 = Math.max(x0 + 1f, width - pad);
        float[] stops = {0f, 0.16f, 0.5f, 0.84f, 1f};
        int accentCool = shiftHue(accent, 26f);
        int accentMint = shiftHue(accent, -22f);
        int[] bases = {
                accent,
                mixColor(accent, accentCool, 0.55f),
                accentCool,
                mixColor(accent, accentMint, 0.55f)
        };
        for (int i = 0; i < WAVE_CURVES; i++) {
            int base = bases[i];
            int bright = mixColor(lighten(base, 0.34f), Color.WHITE, 0.05f);
            waveFillShaders[i] = new LinearGradient(
                    x0, 0f, x1, 0f,
                    new int[]{withAlpha(base, 0), withAlpha(base, 155),
                            withAlpha(base, 245), withAlpha(base, 155),
                            withAlpha(base, 0)},
                    stops, Shader.TileMode.CLAMP);
            waveLineShaders[i] = new LinearGradient(
                    x0, 0f, x1, 0f,
                    new int[]{withAlpha(bright, 0), withAlpha(bright, 205),
                            withAlpha(bright, 255), withAlpha(bright, 205),
                            withAlpha(bright, 0)},
                    stops, Shader.TileMode.CLAMP);
        }
    }

    private void drawMic(Canvas canvas, float cx, float cy, float scale, int color) {
        float width = 18f * scale;
        float height = 34f * scale;
        float top = cy - 34f * scale;
        micPath.reset();
        micPath.addRoundRect(new RectF(cx - width / 2f, top, cx + width / 2f, top + height),
                width / 2f, width / 2f, Path.Direction.CW);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(micPath, paint);

        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(4.4f * scale);
        stroke.setColor(color);
        RectF holder = new RectF(cx - 23f * scale, top + 12f * scale,
                cx + 23f * scale, top + 50f * scale);
        canvas.drawArc(holder, 0f, 180f, false, stroke);
        canvas.drawLine(cx, top + 50f * scale, cx, top + 63f * scale, stroke);
        canvas.drawLine(cx - 12f * scale, top + 63f * scale,
                cx + 12f * scale, top + 63f * scale, stroke);
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private int withAlpha(int color, int alpha) {
        return Color.argb(Math.max(0, Math.min(255, alpha)),
                Color.red(color), Color.green(color), Color.blue(color));
    }

    private int lighten(int color, float amount) {
        int r = (int) (Color.red(color) + (255 - Color.red(color)) * amount);
        int g = (int) (Color.green(color) + (255 - Color.green(color)) * amount);
        int b = (int) (Color.blue(color) + (255 - Color.blue(color)) * amount);
        return Color.rgb(Math.min(255, r), Math.min(255, g), Math.min(255, b));
    }

    private int shiftHue(int color, float degrees) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[0] = (hsv[0] + degrees + 360f) % 360f;
        hsv[1] = Math.min(1f, hsv[1] * 1.35f + 0.03f);
        hsv[2] = Math.min(1f, hsv[2] * 1.02f);
        return Color.HSVToColor(hsv);
    }

    private int mixColor(int first, int second, float amount) {
        float k = clamp01(amount);
        int r = (int) (Color.red(first) + (Color.red(second) - Color.red(first)) * k);
        int g = (int) (Color.green(first) + (Color.green(second) - Color.green(first)) * k);
        int b = (int) (Color.blue(first) + (Color.blue(second) - Color.blue(first)) * k);
        return Color.rgb(Math.max(0, Math.min(255, r)),
                Math.max(0, Math.min(255, g)),
                Math.max(0, Math.min(255, b)));
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
