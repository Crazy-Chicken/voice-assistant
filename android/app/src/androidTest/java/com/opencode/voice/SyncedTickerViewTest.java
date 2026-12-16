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
public class SyncedTickerViewTest {
    @Test
    public void tickerScrollsWithSpeechProgressAndHighlightsRange() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = ApplicationProvider.getApplicationContext();
            SyncedTickerView view = new SyncedTickerView(context);
            view.setTextSizeSp(15f);
            String text = "Это достаточно длинная фраза для проверки синхронной бегущей строки субтитров.";
            view.setText(text);
            int widthSpec = View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY);
            int heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            view.measure(widthSpec, heightSpec);
            view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());

            view.setProgress(0f, -1, -1);
            assertEquals(0f, view.getTargetScrollOffset(), 0.01f);

            int wordStart = text.indexOf("фраза");
            view.setProgress(wordStart + 1f, wordStart, wordStart + "фраза".length());
            assertEquals(wordStart, view.getHighlightStart());
            assertEquals(wordStart + "фраза".length(), view.getHighlightEnd());
            float middle = view.getTargetScrollOffset();
            assertTrue("ticker should scroll as speech reaches the anchor", middle > 0f);

            view.setProgress(text.length(), -1, -1);
            assertTrue(view.getTargetScrollOffset() > middle);
            assertEquals(-1, view.getHighlightStart());
        });
    }

    @Test
    public void newlinesAreNormalizedWithoutChangingOffsets() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = ApplicationProvider.getApplicationContext();
            SyncedTickerView view = new SyncedTickerView(context);
            String source = "Первая строка\nВторая строка";
            view.setText(source);
            assertEquals(source.length(), view.getText().length());
            int start = source.indexOf("Вторая");
            view.setProgress(start + 1f, start, start + "Вторая".length());
            assertEquals(start, view.getHighlightStart());
            assertEquals(start + "Вторая".length(), view.getHighlightEnd());
        });
    }
}
