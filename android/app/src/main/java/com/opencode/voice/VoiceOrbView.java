package com.opencode.voice;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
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
 * The orb is wrapped by smooth circular voice waves: the same wave language as
 * the chat push-to-talk button. Listening reacts to the user's gated
 * microphone level, speaking to TTS playback (with a gentle synthetic envelope
 * between words). All motion is time-step based and smoothed, so voice level
 * changes turn into a calm, continuous swell instead of jitter.
 */
public class VoiceOrbView extends View {
    public enum State {
        IDLE,
        LISTENING,
        THINKING,
        SPEAKING,
        ERROR
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path micPath = new Path();
    private final VoiceWaveRenderer waveRenderer = new VoiceWaveRenderer();
    private final float density;

    private final int primary;
    private final int primaryDim;
    private final int onPrimary;
    private final int error;

    private State state = State.IDLE;
    private float targetLevel;
    private float levelStage;
    private float visualLevel;
    private float visualEnergy = 0.35f;
    private float visualOrbScale = 1f;
    private float visualPresence = 1f;
    private float visualIntensity;
    private long lastFrameAt;
    private float animationTime;

    public VoiceOrbView(Context context) {
        this(context, null);
    }

    public VoiceOrbView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        primary = ThemeManager.color(context, R.color.primary);
        primaryDim = ThemeManager.color(context, R.color.primary_dim);
        onPrimary = ThemeManager.color(context, R.color.on_primary);
        error = ThemeManager.color(context, R.color.error);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        int style = VoiceAnimationPreferences.indexOf(
                VoiceAnimationPreferences.get(context));
        waveRenderer.setStyle(style < 0 ? 0 : style);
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

    public void setAnimationStyle(String styleId) {
        int index = VoiceAnimationPreferences.indexOf(styleId);
        waveRenderer.setStyle(index < 0 ? 0 : index);
        invalidate();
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

        // Two-stage smoothing: the first stage absorbs 20 Hz RMS steps and the
        // second shapes the visual attack/release. This keeps rings, ripples
        // and particles fluid even when speech level jumps.
        boolean active = state == State.LISTENING || state == State.SPEAKING;
        float levelTarget = active ? targetLevel : 0f;
        float tau1 = levelTarget > levelStage ? 0.070f : 0.18f;
        levelStage += (levelTarget - levelStage) * (1f - (float) Math.exp(-dt / tau1));
        float tau2 = levelStage > visualLevel ? 0.13f : 0.30f;
        visualLevel += (levelStage - visualLevel) * (1f - (float) Math.exp(-dt / tau2));
        if (levelStage < 0.001f) levelStage = 0f;
        if (visualLevel < 0.002f) visualLevel = 0f;

        int accent = state == State.ERROR ? error : primary;
        float slowBreath = 0.5f + 0.5f * (float) Math.sin(animationTime * 1.15f);

        // Speech envelope. Neural TTS feeds real playback RMS through
        // setLevel(); a slow synthetic swell keeps the orb alive between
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
        float intensityTarget;
        float presenceTarget;
        switch (state) {
            case LISTENING:
                energyTarget = 0.38f + 0.34f * speech;
                intensityTarget = 1f;
                presenceTarget = 1f;
                break;
            case THINKING:
                energyTarget = 0.42f + 0.10f * slowBreath;
                intensityTarget = 0.45f;
                presenceTarget = 1f;
                break;
            case SPEAKING:
                energyTarget = 0.44f + 0.36f * speech;
                intensityTarget = 1f;
                presenceTarget = 1f;
                break;
            case ERROR:
                energyTarget = 0.34f;
                intensityTarget = 0.25f;
                presenceTarget = 0.85f;
                break;
            default:
                energyTarget = 0.34f + 0.06f * slowBreath;
                intensityTarget = 0f;
                presenceTarget = 1f;
                break;
        }
        visualEnergy += (energyTarget - visualEnergy)
                * (1f - (float) Math.exp(-5.5f * dt));
        visualPresence += (presenceTarget - visualPresence)
                * (1f - (float) Math.exp(-dt / 0.25f));
        visualIntensity += (intensityTarget - visualIntensity)
                * (1f - (float) Math.exp(-dt / 0.25f));
        if (visualIntensity < 0.002f) visualIntensity = 0f;

        float base = Math.min(w, h) * 0.275f;
        float orbCy = h * 0.5f;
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
        float glowRadius = Math.min(base * (1.38f + 0.32f * visualEnergy), maxGlow);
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

        // Circular voice waves wrap the orb like the chat recording button.
        float waveLevel = active ? speech : 0f;
        waveRenderer.draw(canvas, cx, orbCy, orbRadius, waveLevel,
                visualPresence, visualIntensity, dt, accent, density, 1.68f);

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

    private int dp(float value) {
        return (int) (value * density + 0.5f);
    }
}
