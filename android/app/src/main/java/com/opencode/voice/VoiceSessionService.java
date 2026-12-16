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

/**
 * Headless voice turn used when the phone is locked or the screen is off.
 * Recognition, provider request, history and Android TTS all run on the phone.
 */
public class VoiceSessionService extends Service
        implements PermissionManager.Prompt, QuestionManager.Prompt {
    public static final String ACTION_START = "com.opencode.voice.action.START_VOICE";
    public static final String ACTION_STOP = "com.opencode.voice.action.STOP_VOICE";

    private static final String CHANNEL_ID = "voice_assistant_session";
    private static final String APPROVAL_CHANNEL_ID = "agent_approval";
    private static final int NOTIFICATION_ID = 4101;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private ProviderStore providerStore;
    private ChatStore chatStore;
    private AgentRunStore agentRunStore;
    private String currentSessionId = "";
    private SpeechInput speechInput;
    private TtsManager tts;
    private PowerManager.WakeLock wakeLock;
    private volatile boolean busy = false;
    private boolean finished = false;
    private long speechStartedAt = 0;
    private int activeApprovalId = 0;
    private String activeApprovalRequestId = "";
    private int activeQuestionId = 0;
    private String activeQuestionRequestId = "";
    private SpeechInput approvalInput;
    private boolean approvalListening = false;
    private String approvalVoiceRequestId = "";

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("opencode_voice", MODE_PRIVATE);
        providerStore = new ProviderStore(this);
        LocalAsr.warmUp(this);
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
            public void onLoading(String message) {
                updateNotification(message);
            }

            @Override
            public void onReady() {
                VoiceFeedback.micStarted(VoiceSessionService.this);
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
        final String agentMode = agentModeName();
        final boolean useAgent = !AgentRunStore.MODE_CHAT.equals(agentMode);
        final String profileId = AgentRunStore.MODE_AGENT.equals(agentMode)
                ? prefs.getString("agentProfileId", AgentProfileStore.EXECUTOR) : "";
        final AgentRunStore.Run agentRun = useAgent
                ? agentRunStore.start(requestSession, text, agentMode, profileId) : null;
        AgentRuntime.UiListener listener = new AgentRuntime.UiListener() {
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

            @Override
            public void onFinished(ProviderClient.Result result, String error) {
                mainHandler.post(() -> finishTurn(result, error));
            }
        };
        boolean started = AgentRuntime.startVoiceHeadless(this, provider, messages,
                requestSession, prefs.getFloat("temperature", 0.3f),
                prefs.getInt("maxSteps", 6), agentRun, agentRunStore, chatStore,
                this, listener, durationMs);
        if (!started) {
            busy = false;
            fail("Уже выполняется другая задача");
        }
    }

    private void finishTurn(ProviderClient.Result result, String error) {
        busy = false;
        finished = true;
        if (result != null && result.cancelled) {
            updateNotification("Задача остановлена");
            stopSession();
            return;
        }
        if (error != null && !error.isEmpty()) {
            fail(error);
            return;
        }
        if (result == null || result.text == null || result.text.trim().isEmpty()) {
            fail("Пустой ответ");
            return;
        }
        updateNotification("Ответ: " + result.text);
        speakText(result.text);
    }

    private JSONArray buildMessages(String sessionId) {
        return ChatContextBuilder.build(this, chatStore, activeProvider(), sessionId,
                null, true);
    }

    private void handleSpeaking(boolean speaking) {
        if (speaking) {
            updateNotification("Отвечаю...");
        } else {
            if (!approvalVoiceRequestId.isEmpty() && !approvalListening) {
                startApprovalListening();
            }
            if (!busy && finished) {
                mainHandler.removeCallbacksAndMessages(null);
                mainHandler.postDelayed(this::stopSession, 900);
            }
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
            boolean voicePrompt = prefs.getBoolean(
                    PermissionManager.PREF_VOICE_PROMPT, false);
            if (voicePrompt) approvalVoiceRequestId = request.id;
            PermissionManager.register(request.id, (allow, remember) -> {
                cancelApprovalVoice();
                callback.resolve(allow, remember);
            });
            int notificationId = 4300 + ((request.id.hashCode() & 0x7fffffff) % 500);
            activeApprovalId = notificationId;
            activeApprovalRequestId = request.id;
            manager.notify(notificationId, buildApprovalNotification(request, notificationId));
            updateNotification("Ожидаю подтверждения: " + request.title);
            if (voicePrompt) {
                if (tts != null) {
                    tts.speak("Нужно подтверждение: " + request.title);
                    mainHandler.postDelayed(() -> {
                        if (request.id.equals(approvalVoiceRequestId)
                                && !approvalListening
                                && (tts == null || !tts.isSpeaking())) {
                            startApprovalListening();
                        }
                    }, 1500);
                } else {
                    startApprovalListening();
                }
            }
        });
    }

    @Override
    public void ask(QuestionManager.Request request, QuestionManager.Callback callback) {
        mainHandler.post(() -> {
            NotificationManagerCompat compat = NotificationManagerCompat.from(this);
            NotificationManager manager =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager == null || !compat.areNotificationsEnabled()) {
                callback.resolve("");
                return;
            }
            cancelQuestion();
            int notificationId = 4600 + ((request.id.hashCode() & 0x7fffffff) % 300);
            activeQuestionId = notificationId;
            activeQuestionRequestId = request.id;
            manager.notify(notificationId, buildQuestionNotification(request, notificationId));
            updateNotification("Вопрос: " + request.question);
            if (tts != null) tts.speak(request.question);
        });
    }

    @Override
    public void cancel(QuestionManager.Request request) {
        mainHandler.post(() -> {
            if (request == null) return;
            QuestionManager.unregister(request.id);
            if (request.id.equals(activeQuestionRequestId)) cancelQuestion();
        });
    }

    private void startApprovalListening() {
        if (approvalVoiceRequestId.isEmpty() || approvalListening) return;
        approvalListening = true;
        updateNotification("Слушаю: разрешить или запретить");
        approvalInput = SpeechInput.create(this, new SpeechInput.Listener() {
            @Override
            public void onReady() {
                VoiceFeedback.micStarted(VoiceSessionService.this);
            }

            @Override
            public void onBeginningOfSpeech() {
            }

            @Override
            public void onRmsChanged(float level) {
            }

            @Override
            public void onPartialResult(String text) {
            }

            @Override
            public void onEndOfSpeech() {
            }

            @Override
            public void onResult(String text, long durationMs) {
                handleApprovalAnswer(text);
            }

            @Override
            public void onError(String message) {
                approvalListening = false;
                destroyApprovalInput();
                updateNotification("Не расслышал ответ. Подтвердите кнопкой в уведомлении.");
            }

            @Override
            public void onCanceled() {
                approvalListening = false;
                destroyApprovalInput();
            }
        });
        try {
            approvalInput.start();
        } catch (Exception e) {
            approvalListening = false;
            destroyApprovalInput();
        }
    }

    private void handleApprovalAnswer(String text) {
        approvalListening = false;
        destroyApprovalInput();
        String value = text == null ? "" : text.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-zа-яё0-9 ]", " ").trim();
        String requestId = approvalVoiceRequestId;
        if (requestId.isEmpty()) return;
        if (value.contains("разреш") || value.contains("подтверж")
                || value.contains("можно") || value.equals("да")
                || value.contains("allow") || value.equals("yes")) {
            approvalVoiceRequestId = "";
            PermissionManager.resolve(requestId, true, false);
            updateNotification("Разрешаю...");
        } else if (value.contains("запрещ") || value.contains("нельзя")
                || value.contains("отмен") || value.equals("нет")
                || value.contains("deny") || value.equals("no")) {
            approvalVoiceRequestId = "";
            PermissionManager.resolve(requestId, false, false);
            updateNotification("Запрещаю...");
        } else {
            updateNotification("Не понял ответ. Скажите «разрешить» или «запретить».");
        }
    }

    private void cancelApprovalVoice() {
        boolean wasListening = approvalListening;
        approvalVoiceRequestId = "";
        approvalListening = false;
        destroyApprovalInput();
        if (wasListening) VoiceFeedback.micCanceled(this);
    }

    private void destroyApprovalInput() {
        if (approvalInput == null) return;
        try {
            approvalInput.cancel();
            approvalInput.destroy();
        } catch (Exception ignored) {
            // best effort
        }
        approvalInput = null;
    }

    private void cancelQuestion() {
        QuestionManager.unregister(activeQuestionRequestId);
        NotificationManager manager =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null && activeQuestionId != 0) {
            manager.cancel(activeQuestionId);
        }
        activeQuestionId = 0;
        activeQuestionRequestId = "";
    }

    private Notification buildQuestionNotification(QuestionManager.Request request,
                                                   int notificationId) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("open_session_id", currentSessionId);
        PendingIntent openIntent = PendingIntent.getActivity(
                this, 3, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(
                this, APPROVAL_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_mic)
                .setContentTitle("Агент спрашивает")
                .setContentText(request.question)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(request.question))
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE);
        int count = Math.min(3, request.options.size());
        for (int i = 0; i < count; i++) {
            String option = request.options.get(i);
            Intent answer = new Intent(this, PermissionApprovalReceiver.class)
                    .setAction(QuestionManager.ACTION_ANSWER)
                    .putExtra(QuestionManager.EXTRA_REQUEST_ID, request.id)
                    .putExtra(QuestionManager.EXTRA_ANSWER, option)
                    .putExtra(QuestionManager.EXTRA_NOTIFICATION_ID, notificationId);
            PendingIntent pending = PendingIntent.getBroadcast(this,
                    (request.id.hashCode() & 0x7fffffff) ^ (i * 104729),
                    answer, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(0, option.length() > 24
                    ? option.substring(0, 24) + "…" : option, pending);
        }
        if (request.options.isEmpty()) {
            builder.addAction(0, "Открыть приложение", openIntent);
        }
        return builder.build();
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
        cancelApprovalVoice();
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
            builder.addAction(0, "Всегда для ресурса", approvalAction(request, notificationId,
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
        if (busy) AgentRuntime.cancel();
        cancelApproval();
        cancelQuestion();
        cancelApprovalVoice();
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
        cancelQuestion();
        if (speechInput != null) {
            speechInput.cancel();
            speechInput.destroy();
            speechInput = null;
        }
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
