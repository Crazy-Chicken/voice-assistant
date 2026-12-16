package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

public class VoiceAnimationPreferencesTest {
    @Test
    public void exposesTenDistinctStylesWithPlasmaDefaultAndEqualizerSecond() {
        assertEquals(10, VoiceAnimationPreferences.IDS.length);
        assertEquals(10, VoiceAnimationPreferences.NAMES.length);
        assertEquals(10, VoiceAnimationPreferences.DESCRIPTIONS.length);
        Set<String> ids = new HashSet<>();
        for (String id : VoiceAnimationPreferences.IDS) {
            assertTrue("duplicate style id: " + id, ids.add(id));
        }
        assertEquals("plasma", VoiceAnimationPreferences.DEFAULT);
        assertEquals("plasma", VoiceAnimationPreferences.idAt(0));
        assertEquals("equalizer", VoiceAnimationPreferences.idAt(1));
        assertEquals("Плазма", VoiceAnimationPreferences.nameAt(0));
        assertEquals("Эквалайзер", VoiceAnimationPreferences.nameAt(1));
        assertEquals("plasma", VoiceAnimationPreferences.normalize(null));
        assertEquals("plasma", VoiceAnimationPreferences.normalize("unknown"));
        assertEquals("sonar", VoiceAnimationPreferences.normalize("sonar"));
        assertEquals("1/10 · Плазма",
                VoiceAnimationPreferences.displayName("plasma"));
        assertEquals("2/10 · Эквалайзер",
                VoiceAnimationPreferences.displayName("equalizer"));
    }
}
