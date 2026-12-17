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

    @Test
    public void sttSourceDefaultsPreserveProviderThenLocalThenAndroid() {
        assertEquals(SpeechInput.SOURCE_ANDROID,
                SpeechInput.resolveSelectedSource("", false, false));
        assertEquals(SpeechInput.SOURCE_LOCAL,
                SpeechInput.resolveSelectedSource("", false, true));
        assertEquals(SpeechInput.SOURCE_PROVIDER,
                SpeechInput.resolveSelectedSource("", true, false));
        assertEquals(SpeechInput.SOURCE_PROVIDER,
                SpeechInput.resolveSelectedSource("", true, true));
        assertEquals(SpeechInput.SOURCE_ANDROID,
                SpeechInput.resolveSelectedSource(SpeechInput.SOURCE_ANDROID, true, true));
        assertEquals(SpeechInput.SOURCE_LOCAL,
                SpeechInput.resolveSelectedSource(SpeechInput.SOURCE_LOCAL, true, true));
        assertEquals(SpeechInput.SOURCE_PROVIDER,
                SpeechInput.resolveSelectedSource(SpeechInput.SOURCE_PROVIDER, false, false));
        assertEquals(SpeechInput.SOURCE_ANDROID,
                SpeechInput.resolveSelectedSource(SpeechInput.SOURCE_LOCAL, false, false));
        assertEquals("", SpeechInput.normalizeSource("bogus"));
    }

    @Test
    public void effectiveSttSourceFallsBackWhenProviderOrModelsUnavailable() {
        assertEquals(SpeechInput.SOURCE_PROVIDER,
                SpeechInput.resolveEffectiveSource(SpeechInput.SOURCE_PROVIDER, true, false));
        assertEquals(SpeechInput.SOURCE_LOCAL,
                SpeechInput.resolveEffectiveSource(SpeechInput.SOURCE_PROVIDER, false, true));
        assertEquals(SpeechInput.SOURCE_ANDROID,
                SpeechInput.resolveEffectiveSource(SpeechInput.SOURCE_PROVIDER, false, false));
        assertEquals(SpeechInput.SOURCE_LOCAL,
                SpeechInput.resolveEffectiveSource(SpeechInput.SOURCE_LOCAL, false, true));
        assertEquals(SpeechInput.SOURCE_ANDROID,
                SpeechInput.resolveEffectiveSource(SpeechInput.SOURCE_LOCAL, true, false));
        assertEquals(SpeechInput.SOURCE_ANDROID,
                SpeechInput.resolveEffectiveSource(SpeechInput.SOURCE_ANDROID, true, true));
    }
}
