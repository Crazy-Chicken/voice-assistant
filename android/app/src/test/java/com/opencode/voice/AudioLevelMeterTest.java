package com.opencode.voice;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AudioLevelMeterTest {
    @Test
    public void speechRmsProducesLivelyLevel() {
        float quiet = AudioLevelMeter.fromRms(80);
        float background = AudioLevelMeter.fromRms(300);
        float speech = AudioLevelMeter.fromRms(900);
        float loud = AudioLevelMeter.fromRms(2500);
        assertTrue(background > quiet);
        assertTrue(speech > 0.65f);
        assertTrue(loud >= 0.95f);
        assertTrue(AudioLevelMeter.fromRms(0) == 0f);
    }
}
