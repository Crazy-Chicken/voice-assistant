package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RunBudgetTest {
    @Test
    public void agentBudgetUsesAgentLimits() {
        RunLimits limits = new RunLimits();
        RunBudget budget = RunBudget.agent(limits);

        assertEquals("agent", budget.kind);
        assertEquals(1_000_000, budget.maxTokens);
        assertEquals(30L * 60_000L, budget.maxMs);
        assertEquals(1.00f, budget.maxCostUsd, 0.001f);
        assertEquals(3, budget.loopRepeatLimit);
        assertEquals(70, budget.contextCompactPercent);
        assertEquals(15_000, budget.contextRecentTokens);
    }

    @Test
    public void chatBudgetHasNoCostOrLoopLimit() {
        RunBudget budget = RunBudget.chat(new RunLimits());
        assertEquals("chat", budget.kind);
        assertEquals(0.0, budget.maxCostUsd, 0.001);
        assertEquals(0, budget.loopRepeatLimit);
        assertFalse(budget.exceeded(System.currentTimeMillis(), 1, 999));
    }

    @Test
    public void budgetExceededByTokensOrCost() {
        RunLimits limits = new RunLimits();
        RunBudget budget = RunBudget.agent(limits);
        long now = System.currentTimeMillis();

        assertFalse(budget.exceeded(now, 100, 0));
        assertTrue(budget.exceeded(now, 1_000_001, 0));
        assertTrue(budget.exceeded(now, 100, 2.00));
    }
}
