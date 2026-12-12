package com.opencode.voice;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

/**
 * Shows a permission request over another foreground app. Notification actions
 * resolve the request directly through PermissionApprovalReceiver; the body
 * opens MainActivity where the full dialog is already attached.
 */
final class PermissionNotifications {
    static final String CHANNEL_ID = "agent_approval";
    private static final int BASE_ID = 4800;
    private static final int ID_RANGE = 500;

    private PermissionNotifications() {
    }

    static boolean show(Context context, PermissionManager.Request request) {
        if (context == null || request == null) return false;
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        NotificationManagerCompat compat = NotificationManagerCompat.from(context);
        if (!compat.areNotificationsEnabled()) return false;
        ensureChannel(context);
        int notificationId = idFor(request.id);

        Intent open = new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openIntent = PendingIntent.getActivity(context,
                notificationId, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(
                context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_mic)
                .setContentTitle("Агент просит разрешение")
                .setContentText(request.title)
                .setStyle(new NotificationCompat.BigTextStyle()
                        .bigText(request.title + "\n\n" + request.details))
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .addAction(0, "Разрешить", action(context, request, notificationId,
                        PermissionManager.ACTION_ALLOW, 0))
                .addAction(0, "Запретить", action(context, request, notificationId,
                        PermissionManager.ACTION_DENY, 2));
        if (!request.isDestructive()) {
            builder.addAction(0, "Всегда для ресурса",
                    action(context, request, notificationId,
                            PermissionManager.ACTION_ALWAYS, 1));
        } else if ("terminal_exec".equals(request.tool)) {
            builder.addAction(0, "Разрешить в сессии",
                    action(context, request, notificationId,
                            PermissionManager.ACTION_SESSION, 3));
        }
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return false;
        manager.notify(notificationId, builder.build());
        return true;
    }

    static void cancel(Context context, String requestId) {
        if (context == null || requestId == null || requestId.isEmpty()) return;
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) manager.cancel(idFor(requestId));
    }

    private static PendingIntent action(Context context,
                                        PermissionManager.Request request,
                                        int notificationId, String action, int index) {
        Intent intent = new Intent(context, PermissionApprovalReceiver.class)
                .setAction(action)
                .putExtra(PermissionManager.EXTRA_REQUEST_ID, request.id)
                .putExtra(PermissionManager.EXTRA_NOTIFICATION_ID, notificationId);
        int requestCode = (request.id.hashCode() & 0x7fffffff) ^ (index * 104729);
        return PendingIntent.getBroadcast(context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static int idFor(String requestId) {
        return BASE_ID + ((requestId == null ? 0 : requestId.hashCode())
                & 0x7fffffff) % ID_RANGE;
    }

    private static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Подтверждения агента",
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("Запросы на выполнение действий агента");
        channel.enableVibration(true);
        manager.createNotificationChannel(channel);
    }
}
