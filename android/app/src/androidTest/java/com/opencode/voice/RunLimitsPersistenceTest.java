package com.opencode.voice;

import static org.junit.Assert.assertEquals;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class RunLimitsPersistenceTest {
    @Test
    public void savesAndReloadsLimits() {
        Context context = ApplicationProvider.getApplicationContext();
        RunLimits original = RunLimits.load(context);
        try {
            RunLimits limits = new RunLimits();
            limits.agentMaxTokens = 2_000_000;
            limits.chatMaxSteps = 9;
            limits.subagentMaxMinutes = 7;
            limits.subagentMaxCostUsd = 2.50f;
            limits.subagentLoopRepeatLimit = 4;
            limits.contextCompactPercent = 85;
            limits.contextRecentTokens = 12_500;
            limits.save(context);

            RunLimits loaded = RunLimits.load(context);
            assertEquals(2_000_000, loaded.agentMaxTokens);
            assertEquals(9, loaded.chatMaxSteps);
            assertEquals(7, loaded.subagentMaxMinutes);
            assertEquals(2.50f, loaded.subagentMaxCostUsd, 0.001f);
            assertEquals(4, loaded.subagentLoopRepeatLimit);
            assertEquals(85, loaded.contextCompactPercent);
            assertEquals(12_500, loaded.contextRecentTokens);
        } finally {
            original.save(context);
        }
    }
}
