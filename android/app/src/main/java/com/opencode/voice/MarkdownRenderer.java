package com.opencode.voice;

import android.content.Context;
import android.widget.TextView;

import io.noties.markwon.Markwon;
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin;
import io.noties.markwon.ext.tables.TablePlugin;
import io.noties.markwon.linkify.LinkifyPlugin;

/** Shared Markwon instance for chat messages. */
public final class MarkdownRenderer {
    private static volatile Markwon instance;

    private MarkdownRenderer() {
    }

    public static void setMarkdown(TextView view, String markdown) {
        if (view == null) return;
        if (markdown == null || markdown.trim().isEmpty()) {
            view.setText("");
            return;
        }
        markdownView(view.getContext()).setMarkdown(view, markdown);
    }

    private static Markwon markdownView(Context context) {
        Markwon local = instance;
        if (local == null) {
            synchronized (MarkdownRenderer.class) {
                local = instance;
                if (local == null) {
                    local = Markwon.builder(context.getApplicationContext())
                            .usePlugin(StrikethroughPlugin.create())
                            .usePlugin(TablePlugin.create(context))
                            .usePlugin(LinkifyPlugin.create())
                            .build();
                    instance = local;
                }
            }
        }
        return local;
    }
}
