package com.opencode.voice;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import android.animation.ValueAnimator;
import android.view.animation.LinearInterpolator;

/**
 * Compact audio-wave indicator used by the voice test button. Bars animate
 * while speech is loading or playing and settle into a low idle line otherwise.
 */
public class AudioWaveView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private ValueAnimator animator;
    private float phase;
    private boolean active;

    public AudioWaveView(Context context) {
        this(context, null);
    }

    public AudioWaveView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(dp(3));
        paint.setColor(Color.WHITE);
        setContentDescription("Аудиоволна");
    }

    public void setWaveColor(int color) {
        paint.setColor(color);
        invalidate();
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean value) {
        if (active == value) return;
        active = value;
        if (active) {
            startAnimation();
        } else {
            stopAnimation();
        }
        invalidate();
    }

    private void startAnimation() {
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2));
            animator.setDuration(950L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(animation -> {
                phase = (float) animation.getAnimatedValue();
                invalidate();
            });
        }
        if (animator != null) animator.start();
    }

    private void stopAnimation() {
        if (animator != null) animator.cancel();
        phase = 0f;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (active) startAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimation();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;

        int bars = Math.max(16, Math.min(40, width / (int) dp(10)));
        float step = width / (float) (bars + 1);
        float centerY = height / 2f;
        float maxHalf = height * 0.38f;

        for (int i = 0; i < bars; i++) {
            float x = step * (i + 1);
            float envelope = (float) Math.sin(Math.PI * (i + 0.5) / bars);
            float half;
            if (active) {
                float first = (float) Math.abs(Math.sin(phase + i * 0.42));
                float second = (float) Math.abs(Math.sin(phase * 0.63 + i * 0.17));
                float energy = 0.2f + 0.8f * first * (0.45f + 0.55f * second);
                half = maxHalf * envelope * energy + dp(1.5f);
            } else {
                half = dp(1.5f) + maxHalf * envelope * 0.06f;
            }
            canvas.drawLine(x, centerY - half, x, centerY + half, paint);
        }
    }

    private float dp(float value) {
        return value * density;
    }
}
