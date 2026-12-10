package com.opencode.voice;

import static org.junit.Assert.assertEquals;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class AgentRuntimeRecreationTest {
    @Test
    public void activityRecreationKeepsSinglePersistentListener() throws Exception {
        AgentRuntime.clearPersistentListenersForTest();
        try (ActivityScenario<MainActivity> scenario =
                     ActivityScenario.launch(MainActivity.class)) {
            assertEquals(1, AgentRuntime.persistentListenerCountForTest());
            scenario.recreate();
            assertEquals(1, AgentRuntime.persistentListenerCountForTest());
        }
        for (int i = 0; i < 30 && AgentRuntime.persistentListenerCountForTest() > 0; i++) {
            Thread.sleep(100);
        }
        assertEquals(0, AgentRuntime.persistentListenerCountForTest());
    }
}
