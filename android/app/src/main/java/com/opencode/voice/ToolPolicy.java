package com.opencode.voice;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure policy that turns the user's preference into the effective model-facing
 * tool set. It is the single place where terminal precedence is applied.
 *
 * <p>LOW/MEDIUM are advisory. HIGH also removes tools whose whole capability is
 * a strict subset of the terminal. Only TERMINAL_ONLY is fully deterministic,
 * because all competing tools are absent from the list.</p>
 */
public final class ToolPolicy {
    /** Read-only device status tools that terminal_exec can reproduce exactly enough. */
    private static final Set<String> TERMINAL_STRICT_SUBSET = new LinkedHashSet<>();
    private static final String TERMINAL = "terminal_exec";
    private static final String ARTIFACT = "artifact_read";

    static {
        TERMINAL_STRICT_SUBSET.add("device_network_status");
        TERMINAL_STRICT_SUBSET.add("device_battery_status");
        TERMINAL_STRICT_SUBSET.add("device_current_time");
        TERMINAL_STRICT_SUBSET.add("device_snapshot");
    }

    private ToolPolicy() {
    }

    public static final class Result {
        public final List<ToolSpec> tools;
        public final String hint;

        private Result(List<ToolSpec> tools, String hint) {
            this.tools = tools;
            this.hint = hint == null ? "" : hint;
        }
    }

    public static Result resolve(ToolRegistry registry, ToolPreference preference,
                                 boolean terminalReady) {
        ToolPreference effective = preference == null ? ToolPreference.MEDIUM : preference;
        List<ToolSpec> all = registry.specs();
        List<ToolSpec> visible = new ArrayList<>();
        boolean terminalOnly = effective == ToolPreference.TERMINAL_ONLY;

        for (ToolSpec spec : all) {
            if (terminalOnly) {
                if (TERMINAL.equals(spec.name) || ARTIFACT.equals(spec.name)) {
                    visible.add(spec);
                }
                continue;
            }
            if (effective == ToolPreference.HIGH && terminalReady
                    && TERMINAL_STRICT_SUBSET.contains(spec.name)) {
                continue;
            }
            visible.add(spec);
        }

        if (effective != ToolPreference.LOW) {
            visible.sort((left, right) -> {
                int leftRank = TERMINAL.equals(left.name) ? 0 : 1;
                int rightRank = TERMINAL.equals(right.name) ? 0 : 1;
                return Integer.compare(leftRank, rightRank);
            });
        }

        return new Result(visible, hintFor(effective, terminalReady));
    }

    private static String hintFor(ToolPreference preference, boolean terminalReady) {
        if (preference == ToolPreference.LOW) return "";
        if (!terminalReady) {
            return "\n\n[ТЕРМИНАЛ]\nТерминал включён, но сейчас не готов: "
                    + "Shizuku не запущен или разрешение не выдано. Если задача требует shell, "
                    + "не подменяй её другим инструментом молча — сообщи пользователю, что нужно "
                    + "открыть Настройки → Разработчик → Терминал.";
        }
        switch (preference) {
            case HIGH:
                return "\n\n[ПРИОРИТЕТ ИНСТРУМЕНТОВ]\nТерминал имеет высокий приоритет. "
                        + "Для shell-диагностики, dumpsys, settings, pm, am, logcat, VPN и "
                        + "системных настроек используй terminal_exec. Простые device-status "
                        + "tools скрыты; SAF, медиа, MCP и точные специализированные действия "
                        + "остаются отдельными инструментами.";
            case TERMINAL_ONLY:
                return "\n\n[ТЕРМИНАЛ]\nДоступен только terminal_exec и внутреннее чтение "
                        + "артефактов. Не ищи другие инструменты: если команда не подходит, "
                        + "честно объясни ограничение.";
            case MEDIUM:
            default:
                return "\n\n[ПРИОРИТЕТ ИНСТРУМЕНТОВ]\nЕсли задача требует shell-диагностики, "
                        + "dumpsys, settings, pm, am или logcat, предпочитай terminal_exec. "
                        + "Для SAF, медиа, MCP и точных специализированных действий используй "
                        + "соответствующий инструмент, если shell не может обработать ресурс.";
        }
    }
}
