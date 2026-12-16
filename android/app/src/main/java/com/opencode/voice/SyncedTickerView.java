package com.opencode.voice;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * Single-line subtitle ticker driven by real speech progress instead of an
 * independent marquee animation. The line follows the currently spoken
 * character and highlights the spoken word; scrolling speed therefore matches
 * the active voice (including pauses and changed speech rate).
 */
public class SyncedTickerView extends View {
    private static final float ANCHOR_FRACTION = 0.58f;
    private static final float SMOOTHING_MS = 55f;

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF highlightRect = new RectF();

    private String text = "";
    private float charPosition;
    private int highlightStart = -1;
    private int highlightEnd = -1;
    private float scrollOffset;
    private float targetScroll;
    private int highlightColor = 0x33000000;
    private int fadeColor = Color.TRANSPARENT;

    private boolean frameScheduled;
    private long lastFrameNanos;

    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            frameScheduled = false;
            float diff = targetScroll - scrollOffset;
            if (Math.abs(diff) < 0.35f) {
                if (scrollOffset != targetScroll) {
                    scrollOffset = targetScroll;
                    invalidate();
                }
                lastFrameNanos = 0L;
                return;
            }
            float dtMs = lastFrameNanos == 0L
                    ? 16f : Math.max(4f, (frameTimeNanos - lastFrameNanos) / 1_000_000f);
            lastFrameNanos = frameTimeNanos;
            float alpha = 1f - (float) Math.exp(-dtMs / SMOOTHING_MS);
            scrollOffset += diff * alpha;
            invalidate();
            scheduleFrame();
        }
    };

    public SyncedTickerView(Context context) {
        super(context);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 15f,
                getResources().getDisplayMetrics()));
        highlightPaint.setStyle(Paint.Style.FILL);
        highlightTextPaint.setTextSize(textPaint.getTextSize());
        highlightTextPaint.setStyle(Paint.Style.FILL);
        setFocusable(false);
        setFocusableInTouchMode(false);
    }

    public void setTextSizeSp(float sizeSp) {
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                sizeSp, getResources().getDisplayMetrics());
        textPaint.setTextSize(px);
        highlightTextPaint.setTextSize(px);
        requestLayout();
        invalidate();
    }

    public void setTextColor(int color) {
        textPaint.setColor(color);
        invalidate();
    }

    public void setHighlightColor(int color) {
        highlightColor = color;
        highlightPaint.setColor(color);
        highlightPaint.setAlpha(44);
        highlightTextPaint.setColor(color);
        invalidate();
    }

    public void setFadeColor(int color) {
        fadeColor = color;
        invalidate();
    }

    public String getText() {
        return text;
    }

    /**
     * Sets a single-line text. Line breaks and tabs are replaced with spaces
     * without changing the string length, so character positions reported by
     * speech engines stay valid.
     */
    public void setText(String value) {
        String normalized = value == null ? "" : value;
        char[] chars = normalized.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            if (chars[i] == '\n' || chars[i] == '\r' || chars[i] == '\t') chars[i] = ' ';
        }
        text = new String(chars);
        charPosition = 0f;
        highlightStart = -1;
        highlightEnd = -1;
        scrollOffset = 0f;
        targetScroll = 0f;
        setContentDescription(text.isEmpty() ? null : text);
        requestLayout();
        invalidate();
    }

    /**
     * Updates the ticker from speech progress. {@code position} is a character
     * offset in {@link #getText()}; {@code rangeStart}/{@code rangeEnd} are an
     * optional exact spoken word range (e.g. from Android TTS onRangeStart).
     */
    public void setProgress(float position, int rangeStart, int rangeEnd) {
        int length = text.length();
        if (length == 0) return;
        float clamped = Math.max(0f, Math.min(length, position));
        charPosition = clamped;
        if (rangeStart >= 0 && rangeEnd > rangeStart && rangeEnd <= length) {
            highlightStart = rangeStart;
            highlightEnd = rangeEnd;
        } else {
            updateDerivedHighlight(clamped);
        }
        updateTargetScroll();
        invalidate();
        scheduleFrame();
    }

    public float getCharPosition() {
        return charPosition;
    }

    public float getTargetScrollOffset() {
        return targetScroll;
    }

    public int getHighlightStart() {
        return highlightStart;
    }

    public int getHighlightEnd() {
        return highlightEnd;
    }

    private void updateDerivedHighlight(float position) {
        int len = text.length();
        if (position <= 0f || position >= len) {
            highlightStart = -1;
            highlightEnd = -1;
            return;
        }
        int index = Math.min(len - 1, (int) Math.floor(position));
        if (!isWordChar(text.charAt(index))) {
            int previous = index;
            while (previous > 0 && !isWordChar(text.charAt(previous - 1))) previous--;
            if (previous > 0) {
                index = previous - 1;
            } else {
                int next = index;
                while (next < len && !isWordChar(text.charAt(next))) next++;
                if (next >= len) {
                    highlightStart = -1;
                    highlightEnd = -1;
                    return;
                }
                index = next;
            }
        }
        int start = index;
        while (start > 0 && isWordChar(text.charAt(start - 1))) start--;
        int end = index + 1;
        while (end < len && isWordChar(text.charAt(end))) end++;
        highlightStart = start;
        highlightEnd = end;
    }

    private void updateTargetScroll() {
        int contentWidth = getContentWidth();
        if (contentWidth <= 0 || text.isEmpty()) {
            targetScroll = 0f;
            return;
        }
        float textWidth = textPaint.measureText(text);
        float maxScroll = Math.max(0f, textWidth - contentWidth);
        if (maxScroll <= 0f) {
            targetScroll = 0f;
            return;
        }
        float charX = measureX(charPosition);
        float target = charX - contentWidth * ANCHOR_FRACTION;
        targetScroll = Math.max(0f, Math.min(maxScroll, target));
        if (scrollOffset > maxScroll) scrollOffset = maxScroll;
    }

    private float measureX(float position) {
        int len = text.length();
        if (position <= 0f) return 0f;
        if (position >= len) return textPaint.measureText(text);
        int whole = (int) Math.floor(position);
        float fraction = position - whole;
        float x = textPaint.measureText(text, 0, whole);
        if (whole < len) {
            x += textPaint.measureText(text, whole, whole + 1) * fraction;
        }
        return x;
    }

    private int getContentWidth() {
        return Math.max(0, getWidth() - getPaddingLeft() - getPaddingRight());
    }

    private void scheduleFrame() {
        if (frameScheduled) return;
        frameScheduled = true;
        lastFrameNanos = 0L;
        Choreographer.getInstance().postFrameCallback(frameCallback);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float desiredWidth = text.isEmpty() ? 0f : textPaint.measureText(text);
        int width = widthMode == MeasureSpec.UNSPECIFIED
                ? (int) Math.ceil(desiredWidth) + getPaddingLeft() + getPaddingRight()
                : widthSize;
        int height = (int) Math.ceil(fm.descent - fm.ascent)
                + getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateTargetScroll();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (text.isEmpty()) return;
        int left = getPaddingLeft();
        int right = getWidth() - getPaddingRight();
        int contentWidth = right - left;
        if (contentWidth <= 0) return;
        int top = getPaddingTop();
        int bottom = getHeight() - getPaddingBottom();
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = top + (bottom - top) / 2f - (fm.ascent + fm.descent) / 2f;
        float textX = left - scrollOffset;

        float textWidth = textPaint.measureText(text);
        float maxScroll = Math.max(0f, textWidth - contentWidth);
        float wordX1 = 0f;
        float wordX2 = 0f;
        boolean hasHighlight = highlightStart >= 0 && highlightEnd > highlightStart
                && highlightEnd <= text.length();

        canvas.save();
        canvas.clipRect(left, 0, right, getHeight());
        if (hasHighlight) {
            wordX1 = textX + textPaint.measureText(text, 0, highlightStart);
            wordX2 = textX + textPaint.measureText(text, 0, highlightEnd);
            float pad = dp(3f);
            highlightRect.set(wordX1 - pad, baseline + fm.ascent - dp(1f),
                    wordX2 + pad, baseline + fm.descent + dp(1f));
            canvas.drawRoundRect(highlightRect, dp(5f), dp(5f), highlightPaint);
        }
        canvas.drawText(text, textX, baseline, textPaint);
        if (hasHighlight) {
            canvas.save();
            canvas.clipRect(wordX1, top, wordX2, bottom);
            canvas.drawText(text, highlightStart, highlightEnd, wordX1, baseline,
                    highlightTextPaint);
            canvas.restore();
        }
        canvas.restore();

        if (maxScroll > 0f && fadeColor != Color.TRANSPARENT) {
            int fadeWidth = (int) Math.min(contentWidth / 3f, dp(28));
            int transparent = fadeColor & 0x00FFFFFF;
            if (scrollOffset > 0.5f) {
                fadePaint.setShader(new LinearGradient(left, 0, left + fadeWidth, 0,
                        fadeColor, transparent, Shader.TileMode.CLAMP));
                canvas.drawRect(left, top, left + fadeWidth, bottom, fadePaint);
            }
            if (scrollOffset < maxScroll - 0.5f) {
                fadePaint.setShader(new LinearGradient(right - fadeWidth, 0, right, 0,
                        transparent, fadeColor, Shader.TileMode.CLAMP));
                canvas.drawRect(right - fadeWidth, top, right, bottom, fadePaint);
            }
            fadePaint.setShader(null);
        }
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setText(text);
        info.setClassName("android.widget.TextView");
    }

    @Override
    protected void onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(frameCallback);
        frameScheduled = false;
        super.onDetachedFromWindow();
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '\'' || c == '-';
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
