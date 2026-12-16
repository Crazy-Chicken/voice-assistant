package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.View;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class BlockSubtitleViewTest {
    @Test
    public void blockScrollsWindowAsSpeechAdvances() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = ApplicationProvider.getApplicationContext();
            BlockSubtitleView view = new BlockSubtitleView(context);
            view.setTextSizeSp(15f);
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < 12; i++) {
                builder.append("Строка номер ").append(i + 1)
                        .append(" для проверки оконного блока субтитров.\n");
            }
            String text = builder.toString().trim();
            view.setText(text);
            int widthSpec = View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY);
            int heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            view.measure(widthSpec, heightSpec);
            view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());

            view.setProgress(0f, -1, -1);
            assertEquals(0f, view.getTargetScrollOffset(), 0.01f);
            float height = view.getMeasuredHeight();
            assertTrue("block shows a bounded window for large text", height > 0);

            int middleWord = text.indexOf("номер 7");
            view.setProgress(middleWord + 2f, middleWord, middleWord + "номер".length());
            float middle = view.getTargetScrollOffset();
            assertTrue("block window advances with speech", middle > 0f);
            assertEquals(middleWord, view.getHighlightStart());
            assertEquals(middleWord + "номер".length(), view.getHighlightEnd());
            assertTrue("height stays bounded for large text",
                    view.getMeasuredHeight() <= height + 2);

            view.setProgress(text.length(), -1, -1);
            assertTrue("block reaches the final window", view.getTargetScrollOffset() > middle);
            assertEquals(-1, view.getHighlightStart());
        });
    }
}
