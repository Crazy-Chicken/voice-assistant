package com.opencode.voice;

import static org.junit.Assert.assertTrue;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class TerminalScriptTest {
    @Test
    public void agentScriptSupportsChainsPipesNewlinesAndPersistentCwd() {
        TerminalManager terminal = TerminalManager.get(
                ApplicationProvider.getApplicationContext());
        Assume.assumeTrue(terminal.canUse());
        Assume.assumeFalse(terminal.isManualActive());

        try {
            String command = "printf 'alpha\\n'\n"
                    + "printf 'beta\\n' | tr a-z A-Z\n"
                    + "echo done";
            String output = terminal.runAgentBlocking(command, "", 15_000);

            assertTrue(output, output.contains("alpha"));
            assertTrue(output, output.contains("BETA"));
            assertTrue(output, output.contains("done"));
            assertTrue(output, output.contains("exitCode=0"));

            terminal.runAgentBlocking("cd /sdcard && pwd", "", 15_000);
            String second = terminal.runAgentBlocking("pwd", "", 15_000);
            assertTrue(second, second.contains("/sdcard"));
        } finally {
            terminal.closeAgentShell();
        }
    }
}
