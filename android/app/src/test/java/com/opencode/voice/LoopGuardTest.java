package com.opencode.voice;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LoopGuardTest {
    @Test
    public void stopsOnThirdIdenticalCall() {
        AgentEngine.LoopGuard guard = new AgentEngine.LoopGuard(3);
        String signature = "terminal_exec\u0000{\"command\":\"pwd\"}";

        assertFalse(guard.observe(signature));
        assertFalse(guard.observe(signature));
        assertTrue(guard.observe(signature));
    }

    @Test
    public void differentCallResetsCounter() {
        AgentEngine.LoopGuard guard = new AgentEngine.LoopGuard(3);
        String first = "terminal_exec\u0000{\"command\":\"pwd\"}";
        String second = "terminal_exec\u0000{\"command\":\"id\"}";

        assertFalse(guard.observe(first));
        assertFalse(guard.observe(first));
        assertFalse(guard.observe(second));
        assertFalse(guard.observe(second));
        assertTrue(guard.observe(second));
    }

    @Test
    public void detectsAlternatingLoopInSlidingWindow() {
        AgentEngine.LoopGuard guard = new AgentEngine.LoopGuard(3);
        String a = "terminal_exec\u0000{\"command\":\"a\"}";
        String b = "terminal_exec\u0000{\"command\":\"b\"}";

        assertFalse(guard.observe(a));
        assertFalse(guard.observe(b));
        assertFalse(guard.observe(a));
        assertFalse(guard.observe(b));
        assertTrue(guard.observe(a));
    }

    @Test
    public void idempotentToolCanUseHigherLimit() {
        AgentEngine.LoopGuard guard = new AgentEngine.LoopGuard(3);
        String signature = "device_battery_status\u0000{}";

        assertFalse(guard.observe(signature, 5));
        assertFalse(guard.observe(signature, 5));
        assertFalse(guard.observe(signature, 5));
        assertFalse(guard.observe(signature, 5));
        assertTrue(guard.observe(signature, 5));
    }
}
