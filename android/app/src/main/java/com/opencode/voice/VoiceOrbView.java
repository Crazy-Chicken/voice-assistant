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
    private State state = State.IDLE;
    private final int primary;
    private final int primaryDim;
    private final int onPrimary;
    private final int error;
    private float targetLevel;
    private float visualLevel;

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
        setClickable(true);
        setFocusable(true);
    }

    public void setState(State next) {
        if (state == next) return;
        state = next;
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
        float cx = w / 2f;
        float cy = h / 2f;
        float base = Math.min(w, h) * 0.30f;
        long now = SystemClock.uptimeMillis();
        float phase = (now % 3600L) / 3600f;
        float pulse = 0.5f + 0.5f * (float) Math.sin(phase * Math.PI * 2);

        float smoothing = state == State.SPEAKING ? 0.34f : 0.18f;
        visualLevel = visualLevel * (1f - smoothing) + targetLevel * smoothing;
        int accent = state == State.ERROR ? error : primary;

        // Speech envelope. Neural TTS feeds real playback RMS through
        // setLevel(); the synthetic component keeps the motion alive between
        // words and for Android TTS, where no playback session is exposed.
        float speech = 0f;
        if (state == State.SPEAKING) {
            float t = now / 1000f;
            float synthetic = 0.50f
                    + 0.20f * (float) Math.sin(t * 2.35f)
                    + 0.12f * (float) Math.sin(t * 5.1f + 1.7f)
                    + 0.08f * (float) Math.sin(t * 9.7f + 0.6f);
            synthetic = Math.max(0f, Math.min(1f, synthetic));
            speech = Math.min(1f, Math.max(visualLevel, synthetic * 0.72f));
        }

        float energy = 0.35f;
        if (state == State.LISTENING) {
            energy = 0.48f + 0.62f * Math.max(visualLevel, 0.18f);
        } else if (state == State.THINKING) {
            energy = 0.55f + 0.25f * (float) Math.sin((now % 1400L) / 1400f * Math.PI * 2);
        } else if (state == State.SPEAKING) {
            energy = 0.62f + 0.72f * speech;
        } else if (state == State.IDLE) {
            energy = 0.42f + 0.12f * pulse;
        }

        // Outer glow. Keep the final (transparent) stop inside the view so the
        // square View bounds are never visible as a border.
        float glowRadius = Math.min(
                base * (1.65f + energy * 0.45f),
                Math.min(w, h) * 0.5f - dp(1f));
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(
                cx, cy, glowRadius,
                new int[]{withAlpha(accent, 90), withAlpha(accent, 26), Color.TRANSPARENT},
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx, cy, glowRadius, paint);
        paint.setShader(null);

        float orbRadius = base;
        if (state == State.SPEAKING) {
            orbRadius = base * (1.012f + 0.045f * speech);
        } else if (state == State.LISTENING) {
            orbRadius = base * (1.0f + 0.04f * Math.max(visualLevel, 0.12f));
        }

        // Response waves: soft, breathing sine rings. They expand outward and
        // change depth with the playback level, which makes the orb feel like
        // it has volume instead of a flat looping outline.
        if (state == State.SPEAKING) {
            int speakingAccent = lighten(accent, 0.35f);
            float t = now / 1000f;

            // Three clean rings close to the orb. Fewer, smoother lines read
            // as volume; many overlapping waves turn into visual noise.
            for (int i = 0; i < 3; i++) {
                float drift = (t * 0.18f + i * 0.24f) % 1f;
                float radius = orbRadius * (1.035f + i * 0.095f + drift * 0.07f);
                float amplitude = orbRadius * (0.010f + 0.034f * speech)
                        * (0.55f + 0.45f * (float) Math.sin(t * 1.8f + i * 1.4f));
                int alpha = (int) (135f * (1f - drift) * (0.45f + 0.55f * speech));
                drawSineRing(canvas, cx, cy, radius, amplitude, t * 1.6f + i * 0.9f,
                        withAlpha(speakingAccent, Math.max(22, alpha)), 1.7f);
            }

            // One wide, very soft echo ring suggests air being pushed out.
            float drift = (t * 0.12f) % 1f;
            float radius = orbRadius * (1.30f + drift * 0.14f);
            float amplitude = orbRadius * (0.008f + 0.022f * speech);
            int alpha = (int) (55f * (1f - drift) * (0.35f + 0.65f * speech));
            drawSineRing(canvas, cx, cy, radius, amplitude, t * 1.2f,
                    withAlpha(speakingAccent, Math.max(10, alpha)), 1.3f);
        }

        // Main orb.
        paint.setStyle(Paint.Style.FILL);
        float highlight = 0.26f + 0.14f * speech;
        paint.setShader(new RadialGradient(
                cx - orbRadius * 0.26f, cy - orbRadius * 0.32f, orbRadius * 1.32f,
                new int[]{lighten(accent, highlight), accent, primaryDim},
                new float[]{0f, 0.60f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx, cy, orbRadius, paint);
        paint.setShader(null);

        // Soft shadow inside the lower-right edge adds a third dimension.
        paint.setShader(new RadialGradient(
                cx + orbRadius * 0.24f, cy + orbRadius * 0.34f, orbRadius * 1.12f,
                new int[]{Color.TRANSPARENT, withAlpha(Color.BLACK, 0),
                        withAlpha(Color.BLACK, 48)},
                new float[]{0f, 0.68f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx, cy, orbRadius, paint);
        paint.setShader(null);

        // Specular spot: moves slightly with the level and gives the orb a
        // rounded, lit-from-above look.
        float spotX = cx - orbRadius * 0.27f + speech * orbRadius * 0.025f;
        float spotY = cy - orbRadius * 0.33f + speech * orbRadius * 0.018f;
        paint.setShader(new RadialGradient(
                spotX, spotY, orbRadius * (0.52f + 0.08f * speech),
                new int[]{withAlpha(Color.WHITE, 55 + (int) (35 * speech)),
                        withAlpha(Color.WHITE, 12), Color.TRANSPARENT},
                new float[]{0f, 0.48f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx, cy, orbRadius, paint);
        paint.setShader(null);

        // Inner glass rim.
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(2f));
        stroke.setColor(withAlpha(Color.WHITE, 75 + (int) (30 * speech)));
        canvas.drawCircle(cx, cy, orbRadius * 0.92f, stroke);
        stroke.setStrokeWidth(dp(1f));
        stroke.setColor(withAlpha(Color.WHITE, 32 + (int) (28 * speech)));
        canvas.drawCircle(cx, cy, orbRadius * 0.74f, stroke);

        // Rim light on the upper-left edge.
        RectF rim = new RectF(cx - orbRadius * 0.92f, cy - orbRadius * 0.92f,
                cx + orbRadius * 0.92f, cy + orbRadius * 0.92f);
        stroke.setStrokeWidth(dp(2.2f));
        stroke.setColor(withAlpha(Color.WHITE, 70 + (int) (70 * speech)));
        canvas.drawArc(rim, 198f, 82f, false, stroke);

        if (state == State.SPEAKING) {
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(1.3f));
            stroke.setColor(withAlpha(Color.WHITE, 34 + (int) (70 * speech)));
            canvas.drawCircle(cx, cy, orbRadius * (0.58f + 0.05f * speech), stroke);
        }

        if (state == State.THINKING) {
            RectF arc = new RectF(cx - base * 0.78f, cy - base * 0.78f,
                    cx + base * 0.78f, cy + base * 0.78f);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(3f));
            stroke.setColor(withAlpha(Color.WHITE, 220));
            float angle = (now % 1400L) / 1400f * 360f;
            canvas.drawArc(arc, angle, 78f, false, stroke);
        }

        // Microphone glyph. It breathes with the input/playback level too.
        float micScale = (base / 46f) * (1f
                + (state == State.SPEAKING ? 0.055f * speech
                : state == State.LISTENING ? 0.04f * Math.max(visualLevel, 0.12f) : 0f));
        drawMic(canvas, cx, cy, micScale, state == State.ERROR ? error : onPrimary);

        // Recognition wave: radial bars driven by the real microphone level.
        if (state == State.LISTENING) {
            int bars = 32;
            float step = (float) (Math.PI * 2 / bars);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            float level = Math.max(visualLevel, 0.22f);
            for (int i = 0; i < bars; i++) {
                float angle = step * i;
                float wave = 0.35f + 0.65f * (float) Math.abs(Math.sin(now / 145f + i * 0.55f));
                float height = base * (0.10f + level * 0.64f * wave);
                float inner = base * 0.84f;
                float sx = cx + (float) Math.cos(angle) * inner;
                float sy = cy + (float) Math.sin(angle) * inner;
                float ex = cx + (float) Math.cos(angle) * (inner + height);
                float ey = cy + (float) Math.sin(angle) * (inner + height);
                stroke.setStrokeWidth(dp(2.5f));
                stroke.setColor(withAlpha(accent, 135 + (int) (110 * wave)));
                canvas.drawLine(sx, sy, ex, ey, stroke);
            }
        }

        postInvalidateOnAnimation();
    }

    private void drawSineRing(Canvas canvas, float cx, float cy, float radius,
                              float amplitude, float phase, int color, float widthDp) {
        Path path = new Path();
        int points = 96;
        for (int i = 0; i <= points; i++) {
            float angle = (float) (Math.PI * 2 * i / points);
            float r = radius + (float) Math.sin(angle * 5f + phase * 1.6f) * amplitude;
            float x = cx + (float) Math.cos(angle) * r;
            float y = cy + (float) Math.sin(angle) * r;
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.close();
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(widthDp));
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setColor(color);
        canvas.drawPath(path, stroke);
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
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
