package com.opencode.voice;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VoiceFeedbackTest {
    @Test
    public void startChimeRisesAndCancelChimeFalls() {
        short[] start = VoiceFeedback.buildChime(true);
        short[] cancel = VoiceFeedback.buildChime(false);
        int firstNoteSamples = (int) (VoiceFeedback.TONE_RATE * 0.065f);
        int lastNoteSamples = (int) (VoiceFeedback.TONE_RATE * 0.080f);
        float startFirst = estimateHz(start, 0, firstNoteSamples);
        float startLast = estimateHz(start, start.length - lastNoteSamples, lastNoteSamples);
        float cancelFirst = estimateHz(cancel, 0, firstNoteSamples);
        float cancelLast = estimateHz(cancel, cancel.length - lastNoteSamples, lastNoteSamples);
        assertTrue("start first note should be near E5: " + startFirst,
                startFirst > 560f && startFirst < 760f);
        assertTrue("start second note should be near A5: " + startLast,
                startLast > 780f && startLast < 1000f);
        assertTrue("start chime should rise", startLast > startFirst * 1.15f);
        assertTrue("cancel first note should be near A5: " + cancelFirst,
                cancelFirst > 780f && cancelFirst < 1000f);
        assertTrue("cancel second note should be near E5: " + cancelLast,
                cancelLast > 560f && cancelLast < 760f);
        assertTrue("cancel chime should fall", cancelLast < cancelFirst * 0.85f);
    }

    private static float estimateHz(short[] samples, int offset, int count) {
        int crossings = 0;
        for (int i = offset + 1; i < offset + count; i++) {
            if (samples[i - 1] <= 0 && samples[i] > 0) crossings++;
        }
        return crossings * (float) VoiceFeedback.TONE_RATE / count;
    }
}
