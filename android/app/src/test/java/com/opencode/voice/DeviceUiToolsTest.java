package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DeviceUiToolsTest {
    @Test
    public void parsesVisibleElementsWithCentersAndDeduplicates() {
        String xml = "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>"
                + "<hierarchy rotation=\"0\">"
                + "<node index=\"0\" text=\"\" resource-id=\"\" class=\"android.widget.FrameLayout\""
                + " package=\"org.telegram.messenger\" content-desc=\"\" clickable=\"false\""
                + " bounds=\"[0,0][1080,2520]\">"
                + "<node index=\"0\" text=\"Общее\" class=\"android.widget.TextView\""
                + " package=\"org.telegram.messenger\" content-desc=\"\" clickable=\"true\""
                + " bounds=\"[100,2300][300,2420]\"/>"
                + "<node index=\"1\" text=\"Общее\" class=\"android.widget.TextView\""
                + " package=\"org.telegram.messenger\" content-desc=\"\" clickable=\"true\""
                + " bounds=\"[100,2300][300,2420]\"/>"
                + "<node index=\"2\" text=\"\" class=\"android.widget.EditText\""
                + " package=\"org.telegram.messenger\" content-desc=\"Сообщение\""
                + " clickable=\"true\" editable=\"true\" focused=\"true\""
                + " bounds=\"[149,2197][916,2313]\"/>"
                + "<node index=\"3\" text=\"secret\" class=\"android.widget.EditText\""
                + " package=\"org.telegram.messenger\" content-desc=\"\" password=\"true\""
                + " editable=\"true\" bounds=\"[149,100][916,200]\"/>"
                + "<node index=\"4\" text=\"\" class=\"android.widget.ImageButton\""
                + " package=\"org.telegram.messenger\" content-desc=\"Отправить\""
                + " clickable=\"true\" bounds=\"[921,2200][1037,2316]\"/>"
                + "</node></hierarchy>";

        String result = DeviceUiTools.parseHierarchy(xml);

        assertTrue(result, result.startsWith("UI: пакет org.telegram.messenger"));
        assertTrue(result, result.contains("text=\"Общее\" TextView clickable tap=200,2360"));
        assertEquals("duplicate node must be shown once",
                1, count(result, "text=\"Общее\""));
        assertTrue(result, result.contains("desc=\"Сообщение\" EditText clickable editable focused"));
        assertTrue(result, result.contains("tap=532,2255"));
        assertTrue(result, result.contains("desc=\"Отправить\" ImageButton clickable tap=979,2258"));
        assertTrue(result, result.contains("EditText password editable"));
        assertFalse("password contents must not leak", result.contains("secret"));
    }

    @Test
    public void returnsHeaderWhenNothingRelevant() {
        String xml = "<hierarchy><node text=\"\" class=\"android.widget.FrameLayout\""
                + " package=\"test\" bounds=\"[0,0][100,100]\"/></hierarchy>";

        String result = DeviceUiTools.parseHierarchy(xml);

        assertTrue(result, result.contains("пакет test"));
        assertTrue(result, result.contains("значимых элементов"));
    }

    @Test
    public void clickableTapPointAvoidsOverlappingInputField() {
        String xml = "<hierarchy>"
                + "<node text=\"Привет\" class=\"android.widget.EditText\""
                + " package=\"org.telegram.messenger\" clickable=\"true\""
                + " editable=\"true\" focused=\"true\" bounds=\"[151,1446][939,1609]\"/>"
                + "<node text=\"\" class=\"android.view.View\""
                + " package=\"org.telegram.messenger\" content-desc=\"Отправить\""
                + " clickable=\"true\" bounds=\"[798,1497][1061,1613]\"/>"
                + "</hierarchy>";

        String result = DeviceUiTools.parseHierarchy(xml);

        assertTrue(result, result.contains("desc=\"Отправить\" View clickable tap=995,1555"));
        assertFalse("must not use center inside overlapping EditText",
                result.contains("desc=\"Отправить\" View clickable tap=929,1555"));
    }

    @Test
    public void unlabeledFocusableListItemsAreNumberedTopToBottom() {
        String xml = "<hierarchy>"
                + "<node text=\"\" class=\"android.widget.FrameLayout\""
                + " package=\"org.telegram.messenger\" bounds=\"[0,0][1000,2000]\"/>"
                + "<node text=\"\" class=\"android.view.ViewGroup\" focusable=\"true\""
                + " package=\"org.telegram.messenger\" bounds=\"[0,200][1000,350]\"/>"
                + "<node text=\"\" class=\"android.view.ViewGroup\" focusable=\"true\""
                + " package=\"org.telegram.messenger\" bounds=\"[0,350][1000,500]\"/>"
                + "<node text=\"Title\" class=\"android.widget.TextView\""
                + " package=\"org.telegram.messenger\" bounds=\"[0,0][1000,100]\"/>"
                + "</hierarchy>";

        String result = DeviceUiTools.parseHierarchy(xml);

        assertTrue(result, result.contains("item#1 ViewGroup tap=500,275 bounds=[0,200][1000,350]"));
        assertTrue(result, result.contains("item#2 ViewGroup tap=500,425 bounds=[0,350][1000,500]"));
        assertTrue(result, result.contains("строк списка: 2 (item#1…item#2)"));
        assertTrue("unlabeled list rows are listed before plain text",
                result.indexOf("item#1") < result.indexOf("text=\"Title\""));
    }

    @Test
    public void newTerminalToolsShareTerminalPermissionFamily() {
        assertEquals("terminal.exec", ToolCatalog.actionOf("device_ui_dump"));
        assertEquals("terminal.exec", ToolCatalog.actionOf("device_input_text"));
        assertEquals("shell", ToolCatalog.resourceOf("device_ui_dump", null));
        assertEquals(PermissionManager.RISK_CONFIRM, ToolCatalog.riskOf("device_ui_dump"));
        assertEquals(PermissionManager.RISK_CONFIRM, ToolCatalog.riskOf("device_input_text"));
    }

    private static int count(String text, String needle) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }
}
