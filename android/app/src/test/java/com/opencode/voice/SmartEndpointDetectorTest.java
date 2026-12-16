package com.opencode.voice;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SmartEndpointDetectorTest {
    private static SmartEndpointDetector calibratedDetector(long start) {
        SmartEndpointDetector detector = new SmartEndpointDetector(start);
        detector.onFrame(start + 100, 100);
        detector.onFrame(start + 200, 100);
        return detector;
    }

    @Test
    public void completePhraseEndsAfterAboutOneSecondOfSilence() {
        long start = 10_000L;
        SmartEndpointDetector detector = calibratedDetector(start);
        assertTrue(detector.onFrame(start + 300, 1800));
        detector.onText(start + 400, "какая сегодня погода", false);
        assertTrue(detector.onFrame(start + 500, 1700));
        detector.onText(start + 500, "какая сегодня погода", false);
        long lastEvidence = start + 500;
        assertFalse(detector.shouldFinish(lastEvidence + 1_000, true, 8_000));
        assertTrue(detector.shouldFinish(lastEvidence + 1_100, true, 8_000));
        assertTrue("complete phrase is not incomplete",
                !SmartEndpointDetector.looksIncomplete("какая сегодня погода"));
    }

    @Test
    public void incompleteEndingGetsLongerThinkingWindow() {
        long start = 20_000L;
        SmartEndpointDetector detector = calibratedDetector(start);
        detector.onFrame(start + 300, 1600);
        detector.onText(start + 400, "включи музыку и", false);
        detector.onFrame(start + 400, 1600);
        long evidence = start + 400;
        assertTrue(SmartEndpointDetector.looksIncomplete("включи музыку и"));
        assertFalse(detector.shouldFinish(evidence + 1_500, true, 8_000));
        assertFalse(detector.shouldFinish(evidence + 2_300, true, 8_000));
        assertTrue(detector.shouldFinish(evidence + 2_400, true, 8_000));
    }

    @Test
    public void endpointCallbackShortensWaitAndResumedSpeechCancelsIt() {
        long start = 30_000L;
        SmartEndpointDetector detector = calibratedDetector(start);
        detector.onFrame(start + 300, 2000);
        detector.onText(start + 300, "открой заметки", true);
        assertFalse(detector.shouldFinish(start + 600, true, 8_000));
        assertTrue(detector.shouldFinish(start + 660, true, 8_000));

        SmartEndpointDetector resumed = calibratedDetector(start);
        resumed.onFrame(start + 300, 2000);
        resumed.onText(start + 300, "открой", true);
        assertFalse(resumed.shouldFinish(start + 400, true, 8_000));
        resumed.onFrame(start + 450, 1900);
        resumed.onText(start + 500, "открой заметки", false);
        assertFalse(resumed.shouldFinish(start + 560, true, 8_000));
    }

    @Test
    public void noiseFloorAdaptsAndFiltersBackgroundSound() {
        long start = 40_000L;
        SmartEndpointDetector detector = new SmartEndpointDetector(start);
        detector.onFrame(start + 100, 300);
        detector.onFrame(start + 200, 300);
        double threshold = SmartEndpointDetector.thresholdFor(detector.getNoiseFloor());
        assertTrue(threshold > 800);
        assertFalse("steady room noise must not start speech",
                detector.onFrame(start + 300, 500));
        assertFalse(detector.isSpeechStarted());
        assertTrue("voice above adapted threshold starts speech",
                detector.onFrame(start + 400, 2000));
        assertTrue(detector.isSpeechStarted());
    }

    @Test
    public void manualModeUsesConfiguredFixedSilence() {
        long start = 50_000L;
        SmartEndpointDetector detector = calibratedDetector(start);
        detector.onFrame(start + 300, 1800);
        detector.onText(start + 300, "привет", false);
        assertFalse(detector.shouldFinish(start + 4_000, false, 8_000));
        assertTrue(detector.shouldFinish(start + 8_300, false, 8_000));
        assertTrue("smart off falls back to manual timeout",
                !SmartEndpointDetector.looksIncomplete("привет"));
    }

    @Test
    public void voiceNoteDetectorStartsReadyWithoutCalibration() {
        SmartEndpointDetector detector = new SmartEndpointDetector(60_000L, false);
        assertFalse(detector.isSpeechStarted());
        assertTrue("immediate speech must start the voice note",
                detector.onFrame(60_050L, 1_200));
        assertTrue(detector.isSpeechStarted());
        SmartEndpointDetector quiet = new SmartEndpointDetector(60_000L, false);
        assertFalse(quiet.onFrame(60_050L, 250));
        assertFalse(quiet.isSpeechStarted());
    }

    @Test
    public void punctuationAndIncompleteWordsAreRecognized() {
        assertTrue(SmartEndpointDetector.looksIncomplete("я хочу,"));
        assertTrue(SmartEndpointDetector.looksIncomplete("посмотри в"));
        assertTrue(SmartEndpointDetector.looksIncomplete("скажи пожалуйста как"));
        assertFalse(SmartEndpointDetector.looksIncomplete("да"));
        assertFalse(SmartEndpointDetector.looksIncomplete("нет"));
        assertFalse(SmartEndpointDetector.looksIncomplete("открой заметки"));
        assertFalse(SmartEndpointDetector.looksIncomplete(""));
    }
}
