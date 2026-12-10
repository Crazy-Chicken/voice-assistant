package com.opencode.voice;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AgentProfileStoreTest {
    @Test
    public void assistantCannotSpawnOrWrite() {
        AgentProfile assistant = AgentProfileStore.get(AgentProfileStore.ASSISTANT);
        assertFalse(assistant.allows("agent_spawn"));
        assertFalse(assistant.allows("agent_spawn_batch"));
        assertFalse(assistant.allows("device_file_write"));
    }

    @Test
    public void plannerCanSpawnOnlyReadOnlyHelpers() {
        AgentProfile planner = AgentProfileStore.get(AgentProfileStore.PLANNER);
        assertTrue(planner.allows("agent_spawn"));
        assertTrue(planner.allows("agent_subagent_status"));
        assertFalse(planner.allows("device_file_write"));
        assertFalse(planner.allows("device_file_delete"));
        for (String type : new String[]{
                AgentProfileStore.EXPLORE, AgentProfileStore.RESEARCHER,
                AgentProfileStore.REVIEWER}) {
            AgentProfile child = AgentProfileStore.get(type);
            for (String tool : child.allowedTools) {
                assertTrue(type + " requires " + tool, planner.allowedTools.contains(tool));
            }
        }
    }

    @Test
    public void writerNeedsToolsPlannerDoesNotHave() {
        AgentProfile planner = AgentProfileStore.get(AgentProfileStore.PLANNER);
        AgentProfile writer = AgentProfileStore.get(AgentProfileStore.WRITER);
        boolean missing = false;
        for (String tool : writer.allowedTools) {
            if (!planner.allowedTools.contains(tool)) missing = true;
        }
        assertTrue("writer must not be a subset of planner", missing);
    }
}
