package com.opencode.voice;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Declarative agent profile. Phase 1 exposes built-ins; user overrides come later. */
public final class AgentProfile {
    public final String id;
    public final String name;
    public final String mode;
    public final String description;
    public final String systemPrompt;
    public final String model;
    public final int steps;
    public final Set<String> allowedTools;
    public final boolean voiceAllowed;

    public AgentProfile(String id, String name, String mode, String description,
                        String systemPrompt, String model, int steps,
                        Set<String> allowedTools, boolean voiceAllowed) {
        this.id = id;
        this.name = name;
        this.mode = mode;
        this.description = description == null ? "" : description;
        this.systemPrompt = systemPrompt == null ? "" : systemPrompt;
        this.model = model == null ? "" : model;
        this.steps = steps;
        this.allowedTools = allowedTools == null ? null
                : Collections.unmodifiableSet(new LinkedHashSet<>(allowedTools));
        this.voiceAllowed = voiceAllowed;
    }

    public boolean allows(String tool) {
        return allowedTools == null || allowedTools.contains(tool);
    }
}
