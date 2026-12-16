package com.opencode.voice;

import android.content.Context;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * Reusable circular wave aura drawn behind a round button (for example the
 * chat push-to-talk microphone). It reacts smoothly to the gated microphone
 * level and hides itself when inactive.
 */
public class VoiceWaveRingView extends View {
    private final VoiceWaveRenderer renderer = new VoiceWaveRenderer();
    private final float density;
    private int accent;
    private float coreFraction = 0.70f;
    private float rippleMax = 1.38f;
    private boolean active;
    private float targetLevel;
    private float visualLevel;
    private float visualPresence;
    private float animationTime;
    private long lastFrameAt;

    public VoiceWaveRingView(Context context) {
        this(context, null);
    }

    public VoiceWaveRingView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        accent = ThemeManager.color(context, R.color.primary);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setClickable(false);
        setFocusable(false);
    }

    public void setAccentColor(int color) {
        if (accent == color) return;
        accent = color;
        invalidate();
    }

    public void setCoreFraction(float value) {
        coreFraction = Math.max(0.35f, Math.min(0.95f, value));
    }

    public void setRippleMaxFactor(float value) {
        rippleMax = Math.max(1.38f, Math.min(1.80f, value));
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean value) {
        if (active == value) return;
        active = value;
        if (active) postInvalidateOnAnimation();
        else invalidate();
    }

    public void setLevel(float level) {
        targetLevel = Math.max(0f, Math.min(1f, level));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;
        long now = SystemClock.uptimeMillis();
        float dt = lastFrameAt == 0L ? (1f / 60f) : (now - lastFrameAt) / 1000f;
        lastFrameAt = now;
        if (dt <= 0f || dt > 0.08f) dt = 1f / 60f;
        animationTime += dt;

        float levelTarget = active ? targetLevel : 0f;
        float tau = levelTarget > visualLevel ? 0.085f : 0.26f;
        visualLevel += (levelTarget - visualLevel) * (1f - (float) Math.exp(-dt / tau));
        if (visualLevel < 0.002f) visualLevel = 0f;
        float presenceTarget = active ? 1f : 0f;
        visualPresence += (presenceTarget - visualPresence)
                * (1f - (float) Math.exp(-dt / 0.18f));
        if (visualPresence < 0.005f) {
            visualPresence = 0f;
            return;
        }
        float coreRadius = Math.min(w, h) * 0.5f * coreFraction;
        renderer.draw(canvas, w / 2f, h / 2f, coreRadius, visualLevel,
                visualPresence, animationTime, accent, density, rippleMax);
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        lastFrameAt = 0L;
    }
}
