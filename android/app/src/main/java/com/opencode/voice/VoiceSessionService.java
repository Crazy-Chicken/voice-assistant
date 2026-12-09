package com.opencode.voice;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Headless voice turn used when the phone is locked or the screen is off.
 * Recognition, provider request, history and Android TTS all run on the phone.
 */
public class VoiceSessionService extends Service implements PermissionManager.Prompt {
    public static final String ACTION_START = "com.opencode.voice.action.START_VOICE";
    public static final String ACTION_STOP = "com.opencode.voice.action.STOP_VOICE";

    private static final String CHANNEL_ID = "voice_assistant_session";
    private static final String APPROVAL_CHANNEL_ID = "agent_approval";
    private static final int NOTIFICATION_ID = 4101;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private ProviderStore providerStore;
    private ChatStore chatStore;
    private AgentRunStore agentRunStore;
    private final AtomicBoolean agentCancelFlag = new AtomicBoolean(false);
    private String currentSessionId = "";
    private SpeechInput speechInput;
    private TtsManager tts;
    private PowerManager.WakeLock wakeLock;
    private volatile boolean busy = false;
    private boolean finished = false;
    private long speechStartedAt = 0;
    private int activeApprovalId = 0;
    private String activeApprovalRequestId = "";

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("opencode_voice", MODE_PRIVATE);
        providerStore = new ProviderStore(this);
        chatStore = new ChatStore(this);
        agentRunStore = new AgentRunStore(this);
        currentSessionId = prefs.getString("currentSessionId", "");
        if (currentSessionId.isEmpty()) {
            currentSessionId = prefs.getString("sessionId", "");
            if (!currentSessionId.isEmpty()) {
                prefs.edit().putString("currentSessionId", currentSessionId).apply();
            }
        }
        ensureSession();
        createChannel();
        tts = new TtsManager(this, new TtsManager.Listener() {
            @Override
            public void onTtsStateChanged() {
            }

            @Override
            public void onSpeakingChanged(boolean speaking) {
                handleSpeaking(speaking);
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSession();
            return START_NOT_STICKY;
        }

        mainHandler.removeCallbacksAndMessages(null);
        try {
            startForegroundCompat(buildNotification("Подготовка микрофона..."));
        } catch (Exception e) {
            stopSelf();
            return START_NOT_STICKY;
        }
        acquireWakeLock();
        finished = false;

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            fail("Нет разрешения на микрофон");
            return START_NOT_STICKY;
        }
        if (speechInput != null || busy) {
            return START_NOT_STICKY;
        }
        ProviderStore.Provider provider = activeProvider();
        if (provider == null || provider.key == null || provider.key.trim().isEmpty()
                || ProviderClient.normalizeBaseUrl(provider.baseUrl).isEmpty()
                || ProviderClient.apiModel(provider).isEmpty()) {
            fail("Настройте провайдера в настройках");
            return START_NOT_STICKY;
        }
        if (tts != null) tts.stop();
        ensureSession();
        updateNotification("Слушаю...");
        speechStartedAt = System.currentTimeMillis();
        speechInput = SpeechInput.create(this, new SpeechInput.Listener() {
            @Override
            public void onReady() {
                updateNotification("Слушаю...");
            }

            @Override
            public void onBeginningOfSpeech() {
                updateNotification("Слушаю...");
            }

            @Override
            public void onRmsChanged(float level) {
                // no waveform in headless mode
            }

            @Override
            public void onPartialResult(String text) {
                if (text != null && !text.isEmpty()) {
                    updateNotification("Слышу: " + text);
                }
            }

            @Override
            public void onEndOfSpeech() {
                updateNotification("Распознаю...");
            }

            @Override
            public void onResult(String text, long durationMs) {
                speechInput = null;
                if (text == null || text.trim().isEmpty()) {
                    fail("Речь не распознана");
                } else {
                    sendTranscript(text, durationMs);
                }
            }

            @Override
            public void onError(String message) {
                speechInput = null;
                fail(message);
            }

            @Override
            public void onCanceled() {
                speechInput = null;
            }
        });
        speechInput.start();
        mainHandler.postDelayed(this::stopSession, 120_000);
        return START_NOT_STICKY;
    }

    private void ensureSession() {
        ChatStore.Session session = chatStore.get(currentSessionId);
        if (session == null) {
            List<ChatStore.Session> sessions = chatStore.list();
            session = sessions.isEmpty()
                    ? chatStore.create(ChatStore.DEFAULT_TITLE)
                    : sessions.get(0);
            currentSessionId = session.id;
            prefs.edit().putString("currentSessionId", currentSessionId).apply();
        }
    }

    private void sendTranscript(String text, long durationMs) {
        busy = true;
        finished = false;
        updateNotification("Думаю...");
        chatStore = new ChatStore(this);
        ChatStore.Session session = chatStore.get(currentSessionId);
        if (session == null) {
            ensureSession();
            session = chatStore.get(currentSessionId);
        }
        if (session == null) {
            fail("Не удалось открыть диалог");
            return;
        }
        chatStore.append(session.id, "user", text);
        final String requestSession = session.id;
        final JSONArray messages = buildMessages(requestSession);
        if (messages == null) {
            fail("Не удалось собрать историю");
            return;
        }
        final ProviderStore.Provider provider = activeProvider();
        final String selectedModel = ProviderClient.displayModel(provider);
        final String agentMode = agentModeName();
        final boolean useAgent = !AgentRunStore.MODE_CHAT.equals(agentMode);
        final AgentRunStore.Run agentRun = useAgent
                ? agentRunStore.start(requestSession, text, agentMode) : null;
        if (useAgent) agentCancelFlag.set(false);
        AgentEngine.Listener listener = new AgentEngine.Listener() {
            @Override
            public void onStatus(String text) {
                mainHandler.post(() -> updateNotification(text));
            }

            @Override
            public void onRunChanged(AgentRunStore.Run run) {
                if (run == null) return;
                mainHandler.post(() -> {
                    if (run.isActive()) updateNotification("Агент: " + run.steps + " шаг.");
                });
            }
        };
        executor.execute(() -> {
            try {
                ProviderClient.Result result = useAgent
                        ? AgentEngine.runAgent(this, provider, messages, requestSession,
                        prefs.getFloat("temperature", 0.3f), prefs.getInt("maxSteps", 6),
                        agentRun, agentRunStore, this, listener, agentCancelFlag)
                        : AgentEngine.run(this, provider, messages, requestSession,
                        prefs.getFloat("temperature", 0.3f), prefs.getInt("maxSteps", 6),
                        listener);
                if (result.cancelled || (useAgent && agentCancelFlag.get())) {
                    mainHandler.post(() -> {
                        if (useAgent && agentRun != null) {
                            chatStore.append(requestSession, "assistant",
                                    "Задача остановлена.", agentRun.id);
                        }
                        busy = false;
                        finished = true;
                        updateNotification("Задача остановлена");
                        stopSession();
                    });
                    return;
                }
                mainHandler.post(() -> {
                    chatStore = new ChatStore(this);
                    if (result.attachments != null) {
                        for (ChatAttachment attachment : result.attachments) {
                            chatStore.appendAttachment(requestSession, "user",
                                    "📎 " + attachment.name, attachment);
                        }
                    }
                    chatStore.append(requestSession, "assistant", result.text,
                            agentRun != null ? agentRun.id : "");
                    SessionSummaryManager.maybeSummarize(this, chatStore, requestSession);
                    LocalStats.record(this, true, selectedModel, result, durationMs, true);
                    busy = false;
                    finished = true;
                    updateNotification("Ответ: " + result.text);
                    speakText(result.text);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    LocalStats.record(this, true, selectedModel, null, durationMs, false);
                    String error = ProviderClient.friendlyError(e, provider.name);
                    if (useAgent && agentRun != null) {
                        chatStore.append(requestSession, "assistant",
                                "Не удалось выполнить задачу: " + error, agentRun.id);
                    }
                    fail(error);
                });
            }
        });
    }

    private JSONArray buildMessages(String sessionId) {
        return ChatContextBuilder.build(this, chatStore, activeProvider(), sessionId,
                null, true);
    }

    private void handleSpeaking(boolean speaking) {
        if (speaking) {
            updateNotification("Отвечаю...");
        } else if (!busy && finished) {
            mainHandler.removeCallbacksAndMessages(null);
            mainHandler.postDelayed(this::stopSession, 900);
        }
    }

    private void speakText(String text) {
        if (text == null || text.isEmpty()) {
            fail("Пустой ответ");
            return;
        }
        if (tts != null) tts.speak(text);
    }

    private void fail(String message) {
        busy = false;
        finished = true;
        updateNotification("Ошибка: " + message);
        releaseWakeLock();
        mainHandler.postDelayed(this::stopSession, 5_000);
    }

    @Override
    public void ask(PermissionManager.Request request, PermissionManager.Callback callback) {
        mainHandler.post(() -> {
            NotificationManagerCompat compat = NotificationManagerCompat.from(this);
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager == null || !compat.areNotificationsEnabled()) {
                callback.resolve(false, false);
                updateNotification("Нет разрешения на уведомления — действие отклонено");
                return;
            }
            cancelApproval();
            PermissionManager.register(request.id, callback);
            int notificationId = 4300 + ((request.id.hashCode() & 0x7fffffff) % 500);
            activeApprovalId = notificationId;
            activeApprovalRequestId = request.id;
            manager.notify(notificationId, buildApprovalNotification(request, notificationId));
            updateNotification("Ожидаю подтверждения: " + request.title);
        });
    }

    @Override
    public void cancel(PermissionManager.Request request) {
        mainHandler.post(() -> {
            if (request == null) return;
            PermissionManager.unregister(request.id);
            if (request.id.equals(activeApprovalRequestId)) {
                NotificationManager manager =
                        (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (manager != null && activeApprovalId != 0) {
                    manager.cancel(activeApprovalId);
                }
                activeApprovalId = 0;
                activeApprovalRequestId = "";
            }
        });
    }

    private void cancelApproval() {
        PermissionManager.unregister(activeApprovalRequestId);
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null && activeApprovalId != 0) {
            manager.cancel(activeApprovalId);
        }
        activeApprovalId = 0;
        activeApprovalRequestId = "";
    }

    private Notification buildApprovalNotification(PermissionManager.Request request,
                                                   int notificationId) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("open_session_id", currentSessionId);
        PendingIntent openIntent = PendingIntent.getActivity(
                this, 2, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(
                this, APPROVAL_CHANNEL_ID)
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
                .addAction(0, "Разрешить", approvalAction(request, notificationId,
                        PermissionManager.ACTION_ALLOW, 0))
                .addAction(0, "Запретить", approvalAction(request, notificationId,
                        PermissionManager.ACTION_DENY, 2));
        if (!request.isDestructive()) {
            builder.addAction(0, "Всегда", approvalAction(request, notificationId,
                    PermissionManager.ACTION_ALWAYS, 1));
        }
        return builder.build();
    }

    private PendingIntent approvalAction(PermissionManager.Request request,
                                         int notificationId, String action, int index) {
        Intent intent = new Intent(this, PermissionApprovalReceiver.class)
                .setAction(action)
                .putExtra(PermissionManager.EXTRA_REQUEST_ID, request.id)
                .putExtra(PermissionManager.EXTRA_NOTIFICATION_ID, notificationId);
        int requestCode = (request.id.hashCode() & 0x7fffffff) ^ (index * 7919);
        return PendingIntent.getBroadcast(this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("open_session_id", currentSessionId);
        PendingIntent openIntent = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stopIntent = PendingIntent.getService(
                this, 1, new Intent(this, VoiceSessionService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_mic)
                .setContentTitle("Voice Assistant")
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openIntent)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .addAction(0, "Стоп", stopIntent)
                .build();
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void updateNotification(String text) {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification(text));
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Голосовые сессии", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Запись, распознавание и ответ ассистента");
        channel.setSound(null, null);
        manager.createNotificationChannel(channel);

        NotificationChannel approval = new NotificationChannel(
                APPROVAL_CHANNEL_ID, "Подтверждения агента",
                NotificationManager.IMPORTANCE_HIGH);
        approval.setDescription("Запросы на выполнение действий агента");
        approval.enableVibration(true);
        manager.createNotificationChannel(approval);
    }

    private ProviderStore.Provider activeProvider() {
        return providerStore == null ? new ProviderStore(this).active() : providerStore.active();
    }

    private String agentModeName() {
        String value = prefs.getString("agentModeName", "");
        if (!value.isEmpty()) return value;
        String migrated = prefs.getBoolean("agentMode", true)
                ? AgentRunStore.MODE_AGENT : AgentRunStore.MODE_CHAT;
        prefs.edit().putString("agentModeName", migrated).apply();
        return migrated;
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoiceAssistant:session");
                wakeLock.setReferenceCounted(false);
            }
            if (!wakeLock.isHeld()) {
                wakeLock.acquire(120_000);
            }
        } catch (Exception ignored) {
            // best effort
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {
            // already released
        }
    }

    private void stopSession() {
        agentCancelFlag.set(true);
        cancelApproval();
        if (speechInput != null) {
            speechInput.cancel();
            speechInput.destroy();
            speechInput = null;
        }
        mainHandler.removeCallbacksAndMessages(null);
        releaseWakeLock();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        cancelApproval();
        if (speechInput != null) {
            speechInput.cancel();
            speechInput.destroy();
            speechInput = null;
        }
        executor.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        releaseWakeLock();
        if (tts != null) {
            tts.shutdown();
            tts = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
