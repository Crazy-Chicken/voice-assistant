package com.opencode.voice;

/** One ordered permission rule: action + resource -> allow/ask/deny. */
public final class PermissionRule {
    public String action = "*";
    public String resource = "*";
    public String effect = PermissionManager.POLICY_ASK;

    public PermissionRule() {
    }

    public PermissionRule(String action, String resource, String effect) {
        this.action = action == null || action.isEmpty() ? "*" : action;
        this.resource = resource == null || resource.isEmpty() ? "*" : resource;
        this.effect = Effect.normalize(effect);
    }

    public boolean matches(String candidateAction, String candidateResource) {
        return Effect.wildcard(action, candidateAction)
                && Effect.wildcard(resource, candidateResource);
    }

    public static final class Effect {
        private Effect() {
        }

        public static String normalize(String effect) {
            if (PermissionManager.POLICY_ALLOW.equals(effect)) return PermissionManager.POLICY_ALLOW;
            if (PermissionManager.POLICY_DENY.equals(effect)) return PermissionManager.POLICY_DENY;
            return PermissionManager.POLICY_ASK;
        }

        public static boolean wildcard(String pattern, String value) {
            if (pattern == null || "*".equals(pattern)) return true;
            if (value == null) value = "";
            String p = pattern;
            String v = value;
            StringBuilder regex = new StringBuilder("^");
            for (int i = 0; i < p.length(); i++) {
                char c = p.charAt(i);
                if (c == '*') {
                    regex.append(".*");
                } else if (c == '?') {
                    regex.append('.');
                } else if ("\\.[]{}()+-^$|".indexOf(c) >= 0) {
                    regex.append('\\').append(c);
                } else {
                    regex.append(c);
                }
            }
            regex.append('$');
            try {
                return v.matches(regex.toString());
            } catch (Exception ignored) {
                return false;
            }
        }
    }
}
