package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AudioLevelMeterTest {
    @Test
    public void gateSuppressesNoiseAndSpeechDrivesWave() {
        assertEquals(0f, AudioLevelMeter.fromRms(300, 300), 0.001f);
        assertEquals(0f, AudioLevelMeter.fromRms(80, 150), 0.001f);
        float speech = AudioLevelMeter.fromRms(1200, 150);
        float loud = AudioLevelMeter.fromRms(3000, 150);
        assertTrue("speech should be clearly visible, got " + speech, speech > 0.6f);
        assertTrue("loud speech reaches the top", loud >= 0.95f);
        assertTrue(AudioLevelMeter.fromRms(0, 150) == 0f);
    }

    @Test
    public void noisyRoomStillSuppressesBackground() {
        assertEquals(0f, AudioLevelMeter.fromRms(500, 500), 0.001f);
        float speech = AudioLevelMeter.fromRms(2500, 500);
        assertTrue("speech above noisy gate should animate, got " + speech, speech > 0.5f);
    }
}
