package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

public class VoiceAnimationPreferencesTest {
    @Test
    public void exposesTenDistinctStylesAndFallsBackToDefault() {
        assertEquals(10, VoiceAnimationPreferences.IDS.length);
        assertEquals(10, VoiceAnimationPreferences.NAMES.length);
        assertEquals(10, VoiceAnimationPreferences.DESCRIPTIONS.length);
        assertEquals(5, VoiceAnimationPreferences.CLASSIC_COUNT);
        Set<String> ids = new HashSet<>();
        for (String id : VoiceAnimationPreferences.IDS) {
            assertTrue("duplicate style id: " + id, ids.add(id));
        }
        assertEquals("rings", VoiceAnimationPreferences.DEFAULT);
        assertEquals("rings", VoiceAnimationPreferences.normalize(null));
        assertEquals("rings", VoiceAnimationPreferences.normalize("unknown"));
        assertEquals("sonar", VoiceAnimationPreferences.normalize("sonar"));
        assertEquals("6/10 · Аврора",
                VoiceAnimationPreferences.displayName("aurora"));
        assertEquals("Классика", VoiceAnimationPreferences.groupLabel(0));
        assertEquals("Эксперимент", VoiceAnimationPreferences.groupLabel(5));
    }
}
