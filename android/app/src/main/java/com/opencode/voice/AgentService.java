package com.opencode.voice;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

/** Foreground service that keeps long agent runs alive in the background. */
public class AgentService extends Service {
    public static final String ACTION_START = "com.opencode.voice.action.AGENT_START";
    public static final String ACTION_STOP = "com.opencode.voice.action.AGENT_STOP";

    private static final String CHANNEL_ID = "agent_runs";
    private static final int NOTIFICATION_ID = 4201;
    private static volatile AgentService instance;
    private static volatile String currentText = "Агент работает...";
    private static volatile String currentSessionId = "";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wakeLock;

    public static void start(Context context, String sessionId, String goal) {
        currentSessionId = sessionId == null ? "" : sessionId;
        currentText = goal == null || goal.isEmpty()
                ? "Агент работает..." : "Агент: " + goal;
        try {
            Intent intent = new Intent(context, AgentService.class)
                    .setAction(ACTION_START);
            ContextCompat.startForegroundService(context, intent);
        } catch (Exception ignored) {
            // The task can still run in the foreground process.
        }
    }

    public static void update(String text) {
        if (text != null && !text.isEmpty()) currentText = text;
        AgentService service = instance;
        if (service != null) service.mainHandler.post(service::updateNotification);
    }

    public static void finish(String text) {
        if (text != null && !text.isEmpty()) currentText = text;
        AgentService service = instance;
        if (service != null) service.mainHandler.post(service::finishNotification);
    }

    public static void stop(Context context) {
        try {
            context.stopService(new Intent(context, AgentService.class));
        } catch (Exception ignored) {
            // already stopped
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        createChannel();
        acquireWakeLock();
        startForegroundCompat(buildNotification(currentText, true));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            currentText = "Останавливаю агента...";
            updateNotification();
            AgentRuntime.cancel();
            return START_NOT_STICKY;
        }
        startForegroundCompat(buildNotification(currentText, true));
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        instance = null;
        releaseWakeLock();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void updateNotification() {
        NotificationManager manager =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, buildNotification(currentText, true));
        }
    }

    private void finishNotification() {
        NotificationManager manager =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, buildNotification(currentText, false));
        }
        try {
            stopForeground(STOP_FOREGROUND_DETACH);
        } catch (Exception ignored) {
            // best effort
        }
        stopSelf();
    }

    private Notification buildNotification(String text, boolean ongoing) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("open_session_id", currentSessionId);
        PendingIntent openIntent = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stopIntent = PendingIntent.getService(
                this, 1, new Intent(this, AgentService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_mic)
                .setContentTitle("Voice Assistant · агент")
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openIntent)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE);
        if (ongoing) builder.addAction(0, "Стоп", stopIntent);
        return builder.build();
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Задачи агента", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Фоновое выполнение длинных задач агента");
        channel.setSound(null, null);
        manager.createNotificationChannel(channel);
    }

    private void acquireWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                    "VoiceAssistant:agent");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(10 * 60 * 1000L);
        } catch (Exception ignored) {
            // best effort
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {
            // already released
        }
        wakeLock = null;
    }
}
