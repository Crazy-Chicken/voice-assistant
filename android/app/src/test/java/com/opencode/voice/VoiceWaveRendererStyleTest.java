package com.opencode.voice;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class VoiceWaveRendererStyleTest {
    @Test
    public void preferenceIdsMapToTheirOwnRendererStylesNotDisplayIndex() {
        assertEquals(0, VoiceWaveRenderer.styleIndexForId("rings"));
        assertEquals(1, VoiceWaveRenderer.styleIndexForId("halo"));
        assertEquals(2, VoiceWaveRenderer.styleIndexForId("ripple"));
        assertEquals(3, VoiceWaveRenderer.styleIndexForId("orbit"));
        assertEquals(4, VoiceWaveRenderer.styleIndexForId("pulse"));
        assertEquals(5, VoiceWaveRenderer.styleIndexForId("aurora"));
        assertEquals(6, VoiceWaveRenderer.styleIndexForId("plasma"));
        assertEquals(7, VoiceWaveRenderer.styleIndexForId("equalizer"));
        assertEquals(8, VoiceWaveRenderer.styleIndexForId("sonar"));
        assertEquals(9, VoiceWaveRenderer.styleIndexForId("particles"));
        // Display order puts plasma first and equalizer second, but they must
        // still render as plasma/equalizer instead of rings/halo.
        assertEquals("plasma", VoiceAnimationPreferences.idAt(0));
        assertEquals("equalizer", VoiceAnimationPreferences.idAt(1));
        assertEquals(6, VoiceWaveRenderer.styleIndexForId(VoiceAnimationPreferences.idAt(0)));
        assertEquals(7, VoiceWaveRenderer.styleIndexForId(VoiceAnimationPreferences.idAt(1)));
        assertEquals(0, VoiceWaveRenderer.styleIndexForId(null));
        assertEquals(0, VoiceWaveRenderer.styleIndexForId("unknown"));
    }
}
