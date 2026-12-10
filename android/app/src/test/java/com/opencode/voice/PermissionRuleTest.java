package com.opencode.voice;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PermissionRuleTest {
    @Test
    public void wildcardMatchesPrefixesAndSingleCharacters() {
        assertTrue(PermissionRule.Effect.wildcard("*", "files.write"));
        assertTrue(PermissionRule.Effect.wildcard("files.*", "files.write"));
        assertTrue(PermissionRule.Effect.wildcard("files.?ead", "files.read"));
        assertTrue(PermissionRule.Effect.wildcard("mcp.*", "mcp.server.tool"));
        assertFalse(PermissionRule.Effect.wildcard("files.write", "files.read"));
    }

    @Test
    public void ruleUsesActionAndResource() {
        PermissionRule rule = new PermissionRule("files.write", "/Documents/*",
                PermissionManager.POLICY_ALLOW);
        assertTrue(rule.matches("files.write", "/Documents/a.txt"));
        assertFalse(rule.matches("files.write", "/Download/a.txt"));
        assertFalse(rule.matches("files.read", "/Documents/a.txt"));
    }
}
