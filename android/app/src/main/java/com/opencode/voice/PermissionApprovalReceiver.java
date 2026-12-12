package com.opencode.voice;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Resolves agent permission requests from notification actions. */
public class PermissionApprovalReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (QuestionManager.ACTION_ANSWER.equals(action)) {
            String questionId = intent.getStringExtra(QuestionManager.EXTRA_REQUEST_ID);
            String answer = intent.getStringExtra(QuestionManager.EXTRA_ANSWER);
            QuestionManager.resolve(questionId, answer);
            int questionNotification = intent.getIntExtra(
                    QuestionManager.EXTRA_NOTIFICATION_ID, 0);
            if (questionNotification != 0) {
                NotificationManager manager = (NotificationManager)
                        context.getSystemService(Context.NOTIFICATION_SERVICE);
                if (manager != null) manager.cancel(questionNotification);
            }
            return;
        }
        String requestId = intent.getStringExtra(PermissionManager.EXTRA_REQUEST_ID);
        if (requestId == null || requestId.isEmpty()) return;

        if (PermissionManager.ACTION_SESSION.equals(action)) {
            PermissionManager.resolveForSession(requestId);
        } else {
            boolean allow = PermissionManager.ACTION_ALLOW.equals(action)
                    || PermissionManager.ACTION_ALWAYS.equals(action);
            boolean remember = PermissionManager.ACTION_ALWAYS.equals(action);
            PermissionManager.resolve(requestId, allow, remember);
        }

        int notificationId = intent.getIntExtra(
                PermissionManager.EXTRA_NOTIFICATION_ID, 0);
        if (notificationId != 0) {
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.cancel(notificationId);
        }
    }
}
