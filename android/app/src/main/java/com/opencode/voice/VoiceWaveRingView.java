package com.opencode.voice;

import android.content.Context;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * Reusable circular voice-wave renderer drawn around the chat microphone
 * button. It can show a subtle idle animation and then expand dramatically
 * with the gated microphone level while recording.
 */
public class VoiceWaveRingView extends View {
    private final VoiceWaveRenderer renderer = new VoiceWaveRenderer();
    private final float density;
    private int accent;
    private float coreRadiusDp = 22f;
    private float reach = 2.8f;
    private boolean active;
    private boolean idleVisible;
    private float targetLevel;
    private float levelStage;
    private float visualLevel;
    private float visualPresence;
    private float visualIntensity;
    private float animationTime;
    private long lastFrameAt;

    public VoiceWaveRingView(Context context) {
        this(context, null);
    }

    public VoiceWaveRingView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        accent = ThemeManager.color(context, R.color.primary);
        int style = VoiceAnimationPreferences.indexOf(
                VoiceAnimationPreferences.get(context));
        renderer.setStyle(style < 0 ? 0 : style);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setClickable(false);
        setFocusable(false);
    }

    public void setAccentColor(int color) {
        if (accent == color) return;
        accent = color;
        invalidate();
    }

    public void setAnimationStyle(String styleId) {
        int index = VoiceAnimationPreferences.indexOf(styleId);
        renderer.setStyle(index < 0 ? 0 : index);
        invalidate();
    }

    public void setCoreRadiusDp(float value) {
        coreRadiusDp = Math.max(8f, value);
        invalidate();
    }

    public void setReach(float value) {
        reach = Math.max(1.25f, Math.min(3.4f, value));
        invalidate();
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

    public void setIdleVisible(boolean value) {
        if (idleVisible == value) return;
        idleVisible = value;
        if (idleVisible) postInvalidateOnAnimation();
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
        float tau1 = levelTarget > levelStage ? 0.070f : 0.18f;
        levelStage += (levelTarget - levelStage) * (1f - (float) Math.exp(-dt / tau1));
        float tau2 = levelStage > visualLevel ? 0.13f : 0.30f;
        visualLevel += (levelStage - visualLevel) * (1f - (float) Math.exp(-dt / tau2));
        if (levelStage < 0.001f) levelStage = 0f;
        if (visualLevel < 0.002f) visualLevel = 0f;

        float intensityTarget = active ? 1f : 0f;
        visualIntensity += (intensityTarget - visualIntensity)
                * (1f - (float) Math.exp(-dt / 0.22f));
        if (visualIntensity < 0.002f) visualIntensity = 0f;

        float presenceTarget = (active || idleVisible) ? 1f : 0f;
        visualPresence += (presenceTarget - visualPresence)
                * (1f - (float) Math.exp(-dt / 0.22f));
        if (visualPresence < 0.005f) visualPresence = 0f;

        if (visualPresence > 0f) {
            float coreRadius = coreRadiusDp * density;
            renderer.draw(canvas, w / 2f, h / 2f, coreRadius, visualLevel,
                    visualPresence, visualIntensity, dt, accent, density, reach);
        }
        if (active || idleVisible || visualPresence > 0f
                || visualLevel > 0f || visualIntensity > 0f) {
            postInvalidateOnAnimation();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        lastFrameAt = 0L;
    }
}
