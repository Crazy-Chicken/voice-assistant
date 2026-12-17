package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

@RunWith(AndroidJUnit4.class)
public class ChatAgentDetailsUiTest {
    @Test
    public void agentDetailsGroupedWithAnswerCompactAndToggleable() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("opencode_voice", Context.MODE_PRIVATE);
        String oldCurrent = prefs.getString("currentSessionId", null);
        String oldSessionId = prefs.getString("sessionId", null);
        String oldStart = prefs.getString("startScreen", null);
        boolean hadVoiceMode = prefs.contains("voiceMode");
        boolean oldVoiceMode = prefs.getBoolean("voiceMode", true);
        boolean hadDetails = prefs.contains(ChatDisplayPreferences.PREF_AGENT_DETAILS);
        boolean oldDetails = prefs.getBoolean(ChatDisplayPreferences.PREF_AGENT_DETAILS, true);

        ChatStore chatStore = new ChatStore(context);
        ChatStore.Session session = chatStore.create("Тест деталей агента");
        chatStore.append(session.id, "user", "Мой вопрос");
        AgentRunStore runs = new AgentRunStore(context);
        AgentRunStore.Run run = runs.start(session.id, "Мой вопрос", AgentRunStore.MODE_AGENT);
        run.status = AgentRunStore.STATUS_DONE;
        run.steps = 2;
        runs.update(run);
        AppDatabase database = AppDatabase.get(context);
        database.appendRunEvent(run.id, "tool", "files.read {}", System.currentTimeMillis());
        database.appendRunEvent(run.id, "result", "прочитано 3 строки",
                System.currentTimeMillis());
        database.appendRunEvent(run.id, "assistant", "Ответ ассистента",
                System.currentTimeMillis());
        chatStore.append(session.id, "assistant", "Ответ ассистента", run.id);
        prefs.edit()
                .putString("currentSessionId", session.id)
                .putString("sessionId", session.id)
                .putString("startScreen", "chat")
                .putBoolean("voiceMode", false)
                .remove(ChatDisplayPreferences.PREF_AGENT_DETAILS)
                .commit();
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                try {
                    Field sessionField = MainActivity.class.getDeclaredField("currentSessionId");
                    sessionField.setAccessible(true);
                    sessionField.set(activity, session.id);
                    Field storeField = MainActivity.class.getDeclaredField("chatStore");
                    storeField.setAccessible(true);
                    ((ChatStore) storeField.get(activity)).reload();
                    Method setMode = MainActivity.class.getDeclaredMethod("setMode", boolean.class);
                    setMode.setAccessible(true);
                    setMode.invoke(activity, false);
                    Method render = MainActivity.class.getDeclaredMethod("renderChat");
                    render.setAccessible(true);
                    render.invoke(activity);

                    Field containerField = MainActivity.class.getDeclaredField("chatContainer");
                    containerField.setAccessible(true);
                    LinearLayout container = (LinearLayout) containerField.get(activity);
                    assertNotNull(container);

                    TextView userView = findText(container, "Мой вопрос");
                    TextView answerView = findText(container, "Ответ ассистента");
                    TextView header = findTextStartingWith(container, "Агент · готово");
                    assertNotNull("user message should be rendered", userView);
                    assertNotNull("assistant answer should be rendered", answerView);
                    assertNotNull("agent header should be rendered", header);

                    View group = commonAncestor(header, answerView, container);
                    assertNotNull("agent details and answer must share a group", group);
                    assertFalse("user message must stay outside the assistant group",
                            isDescendant(group, userView));
                    View userTop = topLevelChild(container, userView);
                    View groupTop = topLevelChild(container, group);
                    assertTrue("user message must come before the assistant group",
                            container.indexOfChild(userTop) < container.indexOfChild(groupTop));

                    // Collapsed default: one compact action line, no details sections.
                    assertNull("collapsed card must not show action details",
                            findText(container, "Действия"));
                    assertNull("collapsed card must not show collapse label",
                            findText(container, "Свернуть"));
                    TextView action = findText(container, "↳ прочитано 3 строки");
                    assertNotNull("collapsed card should show current action line", action);
                    assertEquals("action line must be single-line", 1, action.getMaxLines());

                    action.performClick();
                    assertNotNull("expanded card should list actions",
                            findText(container, "Действия"));
                    assertNotNull("expanded card should show collapse control",
                            findText(container, "Свернуть"));
                    assertNotNull("expanded card should show concrete tool text",
                            findTextContaining(container, "files.read"));

                    findText(container, "Свернуть").performClick();
                    assertNull("collapsed again must hide actions",
                            findText(container, "Действия"));

                    ChatDisplayPreferences.setShowAgentDetails(activity, false);
                    render.invoke(activity);
                    assertNull("disabled details must hide agent header",
                            findTextStartingWith(container, "Агент ·"));
                    assertNotNull("assistant answer remains without details",
                            findText(container, "Ответ ассистента"));
                    assertNotNull("user message remains without details",
                            findText(container, "Мой вопрос"));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        } finally {
            if (hadDetails) {
                prefs.edit().putBoolean(ChatDisplayPreferences.PREF_AGENT_DETAILS, oldDetails).commit();
            } else {
                prefs.edit().remove(ChatDisplayPreferences.PREF_AGENT_DETAILS).commit();
            }
            if (oldCurrent == null) prefs.edit().remove("currentSessionId").commit();
            else prefs.edit().putString("currentSessionId", oldCurrent).commit();
            if (oldSessionId == null) prefs.edit().remove("sessionId").commit();
            else prefs.edit().putString("sessionId", oldSessionId).commit();
            if (oldStart == null) prefs.edit().remove("startScreen").commit();
            else prefs.edit().putString("startScreen", oldStart).commit();
            if (hadVoiceMode) prefs.edit().putBoolean("voiceMode", oldVoiceMode).commit();
            else prefs.edit().remove("voiceMode").commit();
            ChatStore cleanupChat = new ChatStore(context);
            cleanupChat.delete(session.id);
            AppDatabase cleanupDb = AppDatabase.get(context);
            cleanupDb.clearRunData(run.id);
            AgentRunStore cleanupRuns = new AgentRunStore(context);
            List<AgentRunStore.Run> keep = new ArrayList<>();
            for (AgentRunStore.Run item : cleanupRuns.list()) {
                if (!run.id.equals(item.id)) keep.add(item);
            }
            cleanupDb.replaceRuns(keep);
        }
    }

    private static TextView findText(View root, String text) {
        if (root instanceof TextView) {
            CharSequence value = ((TextView) root).getText();
            if (value != null && text.contentEquals(value)) return (TextView) root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findText(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static TextView findTextContaining(View root, String part) {
        if (root instanceof TextView) {
            CharSequence value = ((TextView) root).getText();
            if (value != null && value.toString().contains(part)) return (TextView) root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findTextContaining(group.getChildAt(i), part);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static TextView findTextStartingWith(View root, String prefix) {
        if (root instanceof TextView) {
            CharSequence value = ((TextView) root).getText();
            if (value != null && value.toString().startsWith(prefix)) return (TextView) root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findTextStartingWith(group.getChildAt(i), prefix);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static View commonAncestor(View a, View b, View stopAt) {
        View current = a;
        while (current != null) {
            if (isDescendant(current, b)) return current;
            if (current == stopAt) break;
            current = current.getParent() instanceof View ? (View) current.getParent() : null;
        }
        return null;
    }

    private static boolean isDescendant(View ancestor, View view) {
        View current = view;
        while (current != null) {
            if (current == ancestor) return true;
            current = current.getParent() instanceof View ? (View) current.getParent() : null;
        }
        return false;
    }

    private static View topLevelChild(LinearLayout container, View descendant) {
        View current = descendant;
        while (current != null && current.getParent() != container) {
            current = current.getParent() instanceof View ? (View) current.getParent() : null;
        }
        return current;
    }
}
