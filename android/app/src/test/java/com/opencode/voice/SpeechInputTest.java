package com.opencode.voice;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class SpeechInputTest {
    @Test
    public void localDecoderFallsBackToHighQualityByDefault() {
        assertEquals(SpeechInput.LOCAL_DECODER_GIGAAM,
                SpeechInput.normalizeLocalDecoder(null));
        assertEquals(SpeechInput.LOCAL_DECODER_GIGAAM,
                SpeechInput.normalizeLocalDecoder("unknown"));
        assertEquals(SpeechInput.LOCAL_DECODER_GIGAAM,
                SpeechInput.normalizeLocalDecoder(SpeechInput.LOCAL_DECODER_GIGAAM));
        assertEquals(SpeechInput.LOCAL_DECODER_VOSK,
                SpeechInput.normalizeLocalDecoder(SpeechInput.LOCAL_DECODER_VOSK));
    }
}
