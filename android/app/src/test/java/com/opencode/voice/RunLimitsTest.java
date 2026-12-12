package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RunLimitsTest {
    @Test
    public void defaultsMatchDocumentedSafetyNets() {
        RunLimits limits = new RunLimits();
        assertEquals(1_000_000, limits.agentMaxTokens);
        assertEquals(30, limits.agentMaxMinutes);
        assertEquals(1.00f, limits.agentMaxCostUsd, 0.001f);
        assertEquals(3, limits.loopRepeatLimit);
        assertEquals(6, limits.chatMaxSteps);
        assertEquals(200_000, limits.chatMaxTokens);
        assertEquals(10, limits.chatMaxMinutes);
        assertEquals(180_000, limits.subagentMaxTokens);
        assertEquals(4, limits.subagentMaxMinutes);
        assertEquals(1.00f, limits.subagentMaxCostUsd, 0.001f);
        assertEquals(3, limits.subagentLoopRepeatLimit);
        assertEquals(70, limits.contextCompactPercent);
        assertEquals(15_000, limits.contextRecentTokens);
    }

    @Test
    public void normalizeClampsUnsafeValues() {
        RunLimits limits = new RunLimits();
        limits.agentMaxTokens = 1;
        limits.agentMaxMinutes = 0;
        limits.agentMaxCostUsd = -5f;
        limits.loopRepeatLimit = 100;
        limits.chatMaxSteps = 0;
        limits.chatMaxTokens = 1;
        limits.chatMaxMinutes = 0;
        limits.subagentMaxTokens = 1;
        limits.subagentMaxMinutes = 0;
        limits.subagentMaxCostUsd = -1f;
        limits.subagentLoopRepeatLimit = 100;
        limits.contextCompactPercent = 1;
        limits.contextRecentTokens = 1;

        limits.normalize();

        assertTrue(limits.agentMaxTokens >= 10_000);
        assertTrue(limits.agentMaxMinutes >= 1);
        assertTrue(limits.agentMaxCostUsd >= 0.01f);
        assertTrue(limits.loopRepeatLimit <= 10);
        assertTrue(limits.chatMaxSteps >= 1);
        assertTrue(limits.chatMaxTokens >= 10_000);
        assertTrue(limits.chatMaxMinutes >= 1);
        assertTrue(limits.subagentMaxTokens >= 10_000);
        assertTrue(limits.subagentMaxMinutes >= 1);
        assertTrue(limits.subagentMaxCostUsd >= 0.01f);
        assertTrue(limits.subagentLoopRepeatLimit <= 10);
        assertTrue(limits.contextCompactPercent >= 50);
        assertTrue(limits.contextRecentTokens >= 4_000);
    }
}
