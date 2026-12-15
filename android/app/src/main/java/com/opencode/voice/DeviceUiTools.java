package com.opencode.voice;

import android.content.ComponentName;
import android.content.Context;

import org.json.JSONObject;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Terminal-backed Android UI helpers. They use the same Shizuku shell as
 * terminal_exec: a compact UI hierarchy for observation and the bundled input
 * method for Unicode text entry.
 */
final class DeviceUiTools {
    private static final int MAX_ELEMENTS = 100;
    private static final int MAX_TEXT = 140;
    private static final Pattern BOUNDS =
            Pattern.compile("\\[(-?\\d+),(-?\\d+)\\]\\[(-?\\d+),(-?\\d+)\\]");

    private DeviceUiTools() {
    }

    static String dumpUi(Context context, TerminalManager terminal) {
        if (context == null) return "TOOL_ERROR: нет контекста";
        if (terminal == null) return "TOOL_ERROR: терминал недоступен";
        File dir = TerminalPreferences.workspace(context);
        File dump = new File(dir, "ui_" + System.nanoTime() + ".xml");
        String command = "uiautomator dump " + shellQuote(dump.getAbsolutePath())
                + " >/dev/null 2>&1";
        TerminalManager.ShellResult result = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            result = terminal.runAgentShell(command, "", 15_000);
            if (result.ok() && dump.exists() && dump.length() > 0) break;
            if (!result.completed()) break;
            try {
                Thread.sleep(150L * (attempt + 1));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        try {
            if (result == null) return "TOOL_ERROR: не удалось снять UI";
            if (!result.completed()) {
                return "TOOL_ERROR: " + result.error;
            }
            if (!dump.exists() || dump.length() == 0) {
                String detail = result.stderr.trim();
                if (detail.isEmpty()) detail = result.stdout.trim();
                return "TOOL_ERROR: uiautomator dump не создал файл"
                        + (detail.isEmpty() ? "" : ": " + detail);
            }
            String xml = readText(dump);
            if (xml == null || xml.isEmpty()) {
                return "TOOL_ERROR: пустой UI-дамп";
            }
            return parseHierarchy(xml);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            dump.delete();
        }
    }

    static String parseHierarchy(String xml) {
        if (xml == null || xml.trim().isEmpty()) {
            return "TOOL_ERROR: пустой UI-дамп";
        }
        Document document;
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            try {
                factory.setFeature(
                        "http://apache.org/xml/features/disallow-doctype-decl", true);
            } catch (Exception ignored) {
                // parser may not support the feature
            }
            document = factory.newDocumentBuilder()
                    .parse(new InputSource(new StringReader(xml)));
        } catch (Exception e) {
            return "TOOL_ERROR: не удалось разобрать UI-дамп: "
                    + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
        NodeList nodes = document.getElementsByTagName("node");
        String pkg = "";
        int screenWidth = 0;
        int screenHeight = 0;
        List<UiNode> parsed = new ArrayList<>();
        List<UiNode> editableNodes = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            if (!(nodes.item(i) instanceof Element)) continue;
            Element node = (Element) nodes.item(i);
            if (pkg.isEmpty()) {
                String nodePackage = node.getAttribute("package");
                if (nodePackage != null && !nodePackage.isEmpty()) pkg = nodePackage;
            }
            String cls = node.getAttribute("class");
            String bounds = node.getAttribute("bounds");
            Matcher matcher = BOUNDS.matcher(bounds == null ? "" : bounds);
            if (!matcher.matches()) continue;
            UiNode item = new UiNode();
            try {
                item.x1 = Integer.parseInt(matcher.group(1));
                item.y1 = Integer.parseInt(matcher.group(2));
                item.x2 = Integer.parseInt(matcher.group(3));
                item.y2 = Integer.parseInt(matcher.group(4));
            } catch (Exception ignored) {
                continue;
            }
            if (item.x2 <= item.x1 || item.y2 <= item.y1) continue;
            item.bounds = bounds;
            item.text = trimText(node.getAttribute("text"), MAX_TEXT);
            item.desc = trimText(node.getAttribute("content-desc"), MAX_TEXT);
            item.clickable = "true".equals(node.getAttribute("clickable"));
            item.editable = "true".equals(node.getAttribute("editable"))
                    || cls.endsWith("EditText");
            item.focused = "true".equals(node.getAttribute("focused"));
            item.focusable = "true".equals(node.getAttribute("focusable"));
            item.password = "true".equals(node.getAttribute("password"));
            item.selected = "true".equals(node.getAttribute("selected"));
            item.checked = "true".equals(node.getAttribute("checked"));
            item.scrollable = "true".equals(node.getAttribute("scrollable"));
            if (item.password) item.text = "";
            String shortClass = cls;
            int dot = shortClass.lastIndexOf('.');
            if (dot >= 0) shortClass = shortClass.substring(dot + 1);
            item.shortClass = shortClass.isEmpty() ? "Node" : shortClass;
            screenWidth = Math.max(screenWidth, item.x2);
            screenHeight = Math.max(screenHeight, item.y2);
            if (item.editable) editableNodes.add(item);
            if (item.text.isEmpty() && item.desc.isEmpty()
                    && !item.editable && !item.focused && !item.focusable) {
                continue;
            }
            parsed.add(item);
        }
        indexUnlabeledItems(parsed, screenWidth, screenHeight);
        parsed.sort(Comparator.comparingInt(DeviceUiTools::priority));
        int relevant = 0;
        int listItems = 0;
        List<String> lines = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (UiNode item : parsed) {
            String key = item.text + "\u0000" + item.desc + "\u0000"
                    + item.shortClass + "\u0000" + item.bounds;
            if (!seen.add(key)) continue;
            relevant++;
            if (item.itemIndex > listItems) listItems = item.itemIndex;
            if (lines.size() >= MAX_ELEMENTS) continue;
            StringBuilder line = new StringBuilder("- ");
            if (!item.text.isEmpty()) {
                line.append("text=\"").append(item.text).append("\" ");
            }
            if (!item.desc.isEmpty()) {
                line.append("desc=\"").append(item.desc).append("\" ");
            }
            if (item.itemIndex > 0) {
                line.append("item#").append(item.itemIndex).append(' ');
            }
            line.append(item.shortClass);
            if (item.password) line.append(" password");
            if (item.clickable) line.append(" clickable");
            if (item.editable) line.append(" editable");
            if (item.focused) line.append(" focused");
            if (item.focusable && item.itemIndex <= 0) line.append(" focusable");
            if (item.selected) line.append(" selected");
            if (item.checked) line.append(" checked");
            if (item.scrollable) line.append(" scrollable");
            int[] tap = tapPoint(item, editableNodes);
            line.append(" tap=").append(tap[0]).append(',').append(tap[1]);
            line.append(" bounds=").append(item.bounds);
            lines.add(line.toString());
        }
        StringBuilder out = new StringBuilder();
        out.append("UI: пакет ").append(pkg.isEmpty() ? "?" : pkg)
                .append(", экран ").append(screenWidth).append('x').append(screenHeight)
                .append(", элементов ").append(lines.size());
        if (relevant > lines.size()) {
            out.append(" из ").append(relevant);
        }
        if (listItems > 0) {
            out.append(", строк списка: ").append(listItems)
                    .append(" (item#1…item#").append(listItems).append(')');
        }
        out.append('\n');
        for (String line : lines) {
            out.append(line).append('\n');
        }
        if (lines.isEmpty()) {
            out.append("(значимых элементов с текстом или полем ввода нет)\n");
        }
        return out.toString().trim();
    }

    /**
     * Some apps (notably Telegram chat lists) draw list rows themselves and
     * expose them only as unlabeled focusable containers. Number those rows
     * top-to-bottom so a screenshot can be mapped to exact tap coordinates.
     */
    private static void indexUnlabeledItems(List<UiNode> nodes,
                                            int screenWidth, int screenHeight) {
        List<UiNode> items = new ArrayList<>();
        for (UiNode node : nodes) {
            if (node.clickable || node.editable
                    || !node.text.isEmpty() || !node.desc.isEmpty()) {
                continue;
            }
            if (!node.focusable) continue;
            int width = node.x2 - node.x1;
            int height = node.y2 - node.y1;
            if (screenWidth > 0 && width < screenWidth / 2) continue;
            if (screenHeight > 0 && height > screenHeight / 3) continue;
            items.add(node);
        }
        items.sort(Comparator.comparingInt(node -> node.y1));
        for (int i = 0; i < items.size(); i++) {
            items.get(i).itemIndex = i + 1;
        }
    }

    /** Focused/editable controls, clickable elements and list rows come first. */
    private static int priority(UiNode node) {
        if (node.focused || node.editable) return 0;
        if (node.clickable || node.itemIndex > 0) return 1;
        if (!node.text.isEmpty() || !node.desc.isEmpty()) return 2;
        return 3;
    }

    private static int[] tapPoint(UiNode node, List<UiNode> editableNodes) {
        int cx = (node.x1 + node.x2) / 2;
        int cy = (node.y1 + node.y2) / 2;
        if (!node.clickable || node.editable || editableNodes.isEmpty()) {
            return new int[]{cx, cy};
        }
        if (!insideEditable(cx, cy, node, editableNodes)) {
            return new int[]{cx, cy};
        }
        double[] ys = {0.5, 0.25, 0.75, 0.1, 0.9};
        double[] xs = {0.5, 0.75, 0.25, 0.9, 0.1};
        for (double fy : ys) {
            for (double fx : xs) {
                int px = node.x1 + (int) Math.round((node.x2 - node.x1) * fx);
                int py = node.y1 + (int) Math.round((node.y2 - node.y1) * fy);
                if (!insideEditable(px, py, node, editableNodes)) {
                    return new int[]{px, py};
                }
            }
        }
        return new int[]{cx, cy};
    }

    private static boolean insideEditable(int x, int y, UiNode node,
                                          List<UiNode> editableNodes) {
        for (UiNode editable : editableNodes) {
            if (editable == node) continue;
            if (x >= editable.x1 && x <= editable.x2
                    && y >= editable.y1 && y <= editable.y2) {
                return true;
            }
        }
        return false;
    }

    private static final class UiNode {
        String text = "";
        String desc = "";
        String shortClass = "Node";
        String bounds = "";
        int x1;
        int y1;
        int x2;
        int y2;
        boolean clickable;
        boolean editable;
        boolean focused;
        boolean focusable;
        boolean password;
        boolean selected;
        boolean checked;
        boolean scrollable;
        int itemIndex;
    }

    static String inputText(Context context, TerminalManager terminal, JSONObject args) {
        if (context == null) return "TOOL_ERROR: нет контекста";
        if (terminal == null) return "TOOL_ERROR: терминал недоступен";
        String text = args == null ? "" : args.optString("text", "");
        if (text.isEmpty()) return "TOOL_ERROR: укажите text";
        if (text.length() > 8_000) {
            return "TOOL_ERROR: текст слишком длинный (максимум 8000 символов)";
        }
        String component = new ComponentName(context, AgentInputMethodService.class)
                .flattenToShortString();
        TerminalManager.ShellResult current = terminal.runAgentShell(
                "settings get secure default_input_method", "", 5_000);
        if (!current.completed()) {
            return "TOOL_ERROR: " + current.error;
        }
        String previous = firstLine(current.stdout);
        boolean switched = false;
        try {
            if (!component.equals(previous)) {
                TerminalManager.ShellResult enable = terminal.runAgentShell(
                        "ime enable " + shellQuote(component)
                                + "; ime set " + shellQuote(component), "", 8_000);
                if (!enable.completed()) {
                    return "TOOL_ERROR: " + enable.error;
                }
                if (enable.exitCode != 0) {
                    String detail = !enable.stderr.trim().isEmpty()
                            ? enable.stderr.trim() : enable.stdout.trim();
                    return "TOOL_ERROR: не удалось включить встроенную клавиатуру"
                            + (detail.isEmpty() ? "" : ": " + detail);
                }
                switched = true;
                if (!AgentInputMethodService.waitForConnection(2_500L)) {
                    return "TOOL_ERROR: нет активного поля ввода. Сначала нажми на поле "
                            + "(terminal_exec: input tap X Y), затем повтори ввод текста.";
                }
            } else if (!AgentInputMethodService.waitForConnection(1_500L)) {
                return "TOOL_ERROR: нет активного поля ввода. Сначала нажми на поле "
                        + "(terminal_exec: input tap X Y), затем повтори ввод текста.";
            }
            if (!AgentInputMethodService.commitText(text)) {
                return "TOOL_ERROR: не удалось вставить текст в активное поле";
            }
            try {
                Thread.sleep(120L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            String preview = text.length() > 80 ? text.substring(0, 80) + "…" : text;
            return "Текст введён в активное поле (" + text.length()
                    + " симв.): «" + preview + "». Клавиатура возвращена.";
        } finally {
            if (switched) {
                String restore = previous == null ? "" : previous.trim();
                String command = restore.isEmpty()
                        ? "ime disable " + shellQuote(component)
                        : "ime set " + shellQuote(restore)
                        + "; ime disable " + shellQuote(component);
                terminal.runAgentShell(command, "", 8_000);
            }
        }
    }

    private static String readText(File file) {
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String trimText(String value, int max) {
        if (value == null) return "";
        String text = value.replaceAll("\\s+", " ").trim().replace('"', '\'');
        if (text.length() <= max) return text;
        return text.substring(0, max) + "…";
    }

    private static String firstLine(String value) {
        if (value == null) return "";
        String[] lines = value.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) return trimmed;
        }
        return "";
    }

    private static String shellQuote(String value) {
        if (value == null) return "''";
        return "'" + value.replace("'", "'\\''") + "'";
    }
}
