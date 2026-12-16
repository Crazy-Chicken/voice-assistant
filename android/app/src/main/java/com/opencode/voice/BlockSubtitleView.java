package com.opencode.voice;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * Multi-line subtitle block for large assistant answers. The view shows a
 * five-line window over the response; as speech advances the old lines slide
 * out and fade while the following lines appear, and the current spoken word
 * is highlighted. Works with the same speech progress callbacks as the ticker.
 */
public class BlockSubtitleView extends View {
    private static final float SMOOTHING_MS = 65f;
    private static final int DEFAULT_MAX_LINES = 5;

    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint highlightTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF highlightRect = new RectF();

    private String text = "";
    private StaticLayout layout;
    private int layoutWidth = -1;
    private int maxLines = DEFAULT_MAX_LINES;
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

    public BlockSubtitleView(Context context) {
        super(context);
        textPaint.setColor(Color.BLACK);
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 15f,
                getResources().getDisplayMetrics()));
        highlightPaint.setStyle(Paint.Style.FILL);
        highlightTextPaint.setStyle(Paint.Style.FILL);
        highlightTextPaint.setTextSize(textPaint.getTextSize());
        setFocusable(false);
        setFocusableInTouchMode(false);
    }

    public void setTextSizeSp(float sizeSp) {
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                sizeSp, getResources().getDisplayMetrics());
        textPaint.setTextSize(px);
        highlightTextPaint.setTextSize(px);
        layout = null;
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

    public void setMaxLines(int lines) {
        int value = Math.max(1, lines);
        if (maxLines == value) return;
        maxLines = value;
        updateTargetScroll();
        requestLayout();
        invalidate();
    }

    public String getText() {
        return text;
    }

    public void setText(String value) {
        text = value == null ? "" : value;
        layout = null;
        charPosition = 0f;
        highlightStart = -1;
        highlightEnd = -1;
        scrollOffset = 0f;
        targetScroll = 0f;
        setContentDescription(text.isEmpty() ? null : text);
        requestLayout();
        invalidate();
    }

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

    private void ensureLayout(int width) {
        if (width <= 0 || text.isEmpty()) {
            layout = null;
            layoutWidth = -1;
            return;
        }
        if (layout != null && layoutWidth == width) return;
        layoutWidth = width;
        layout = StaticLayout.Builder.obtain(text, 0, text.length(), textPaint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setLineSpacing(dp(2f), 1f)
                .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_HIGH_QUALITY)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .build();
    }

    private void updateTargetScroll() {
        if (layout == null || layout.getLineCount() == 0) {
            targetScroll = 0f;
            return;
        }
        int totalLines = layout.getLineCount();
        int visible = Math.min(maxLines, totalLines);
        if (totalLines <= visible) {
            targetScroll = 0f;
            return;
        }
        int len = text.length();
        int index = charPosition >= len ? len - 1 : Math.max(0, (int) Math.floor(charPosition));
        index = Math.max(0, Math.min(len - 1, index));
        int currentLine = layout.getLineForOffset(index);
        int anchor = visible / 2;
        int firstLine = Math.max(0, Math.min(totalLines - visible, currentLine - anchor));
        float target = layout.getLineTop(firstLine);
        targetScroll = Math.max(0f, target);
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
        int width = widthMode == MeasureSpec.UNSPECIFIED
                ? (int) Math.ceil(textPaint.measureText(text)) + getPaddingLeft() + getPaddingRight()
                : widthSize;
        int contentWidth = Math.max(0, width - getPaddingLeft() - getPaddingRight());
        if (contentWidth > 0) ensureLayout(contentWidth);
        int height;
        if (text.isEmpty()) {
            height = getPaddingTop() + getPaddingBottom();
        } else if (layout != null && layout.getLineCount() > 0) {
            int lines = Math.min(maxLines, layout.getLineCount());
            height = layout.getLineBottom(lines - 1) - layout.getLineTop(0);
            height += getPaddingTop() + getPaddingBottom();
        } else {
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            height = (int) Math.ceil(fm.descent - fm.ascent)
                    + getPaddingTop() + getPaddingBottom();
        }
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        int contentWidth = Math.max(0, w - getPaddingLeft() - getPaddingRight());
        if (contentWidth > 0) ensureLayout(contentWidth);
        updateTargetScroll();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (layout == null || text.isEmpty()) return;
        int left = getPaddingLeft();
        int top = getPaddingTop();
        int right = getWidth() - getPaddingRight();
        int bottom = getHeight() - getPaddingBottom();
        if (right <= left || bottom <= top) return;

        int totalLines = layout.getLineCount();
        int visible = Math.min(maxLines, totalLines);
        float maxScroll = totalLines > visible
                ? layout.getLineTop(totalLines - visible) - layout.getLineTop(0)
                : 0f;
        boolean hasHighlight = highlightStart >= 0 && highlightEnd > highlightStart
                && highlightEnd <= text.length();

        canvas.save();
        canvas.clipRect(left, top, right, bottom);
        canvas.translate(left, top - scrollOffset);

        int wordLine = -1;
        float wordX1 = 0f;
        float wordX2 = 0f;
        if (hasHighlight) {
            int startLine = layout.getLineForOffset(highlightStart);
            int endLine = layout.getLineForOffset(Math.max(highlightStart, highlightEnd - 1));
            if (startLine == endLine) {
                wordLine = startLine;
                wordX1 = layout.getPrimaryHorizontal(highlightStart);
                wordX2 = layout.getPrimaryHorizontal(highlightEnd);
                if (wordX2 < wordX1) {
                    float t = wordX1;
                    wordX1 = wordX2;
                    wordX2 = t;
                }
                float pad = dp(3f);
                highlightRect.set(wordX1 - pad, layout.getLineTop(wordLine) + dp(2f),
                        wordX2 + pad, layout.getLineBottom(wordLine) - dp(2f));
                canvas.drawRoundRect(highlightRect, dp(5f), dp(5f), highlightPaint);
            }
        }
        layout.draw(canvas);
        if (wordLine >= 0) {
            canvas.save();
            canvas.clipRect(wordX1, layout.getLineTop(wordLine),
                    wordX2, layout.getLineBottom(wordLine));
            canvas.drawText(text, highlightStart, highlightEnd, wordX1,
                    layout.getLineBaseline(wordLine), highlightTextPaint);
            canvas.restore();
        }
        canvas.restore();

        if (maxScroll > 0f && fadeColor != Color.TRANSPARENT) {
            int fadeHeight = (int) Math.min((bottom - top) / 3f, dp(18));
            int transparent = fadeColor & 0x00FFFFFF;
            if (scrollOffset > 0.5f) {
                fadePaint.setShader(new LinearGradient(0, top, 0, top + fadeHeight,
                        fadeColor, transparent, Shader.TileMode.CLAMP));
                canvas.drawRect(left, top, right, top + fadeHeight, fadePaint);
            }
            if (scrollOffset < maxScroll - 0.5f) {
                fadePaint.setShader(new LinearGradient(0, bottom - fadeHeight, 0, bottom,
                        transparent, fadeColor, Shader.TileMode.CLAMP));
                canvas.drawRect(left, bottom - fadeHeight, right, bottom, fadePaint);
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
