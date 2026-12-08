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
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Headless voice turn used when the phone is locked or the screen is off.
 * Recognition, OpenCode request, history and Android TTS all run on the phone.
 */
public class VoiceSessionService extends Service {
    public static final String ACTION_START = "com.opencode.voice.action.START_VOICE";
    public static final String ACTION_STOP = "com.opencode.voice.action.STOP_VOICE";

    private static final String CHANNEL_ID = "voice_assistant_session";
    private static final int NOTIFICATION_ID = 4101;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private ChatStore chatStore;
    private String currentSessionId = "";
    private SpeechInput speechInput;
    private TtsManager tts;
    private PowerManager.WakeLock wakeLock;
    private volatile boolean busy = false;
    private boolean finished = false;
    private long speechStartedAt = 0;

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("opencode_voice", MODE_PRIVATE);
        chatStore = new ChatStore(this);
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
        if (apiKey().isEmpty()) {
            fail("Укажите ключ OpenCode в настройках");
            return START_NOT_STICKY;
        }
        if (tts != null) tts.stop();
        ensureSession();
        updateNotification("Слушаю...");
        speechStartedAt = System.currentTimeMillis();
        speechInput = new SpeechInput(this, new SpeechInput.Listener() {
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
        final String selectedModel = model();
        executor.execute(() -> {
            try {
                OpenCodeClient.Result result = AgentEngine.run(
                        this, apiKey(), baseUrl(), selectedModel, messages, requestSession,
                        prefs.getFloat("temperature", 0.3f), prefs.getInt("maxSteps", 6),
                        status -> mainHandler.post(() -> updateNotification(status)));
                mainHandler.post(() -> {
                    chatStore = new ChatStore(this);
                    chatStore.append(requestSession, "assistant", result.text);
                    LocalStats.record(this, true, selectedModel, result, durationMs, true);
                    busy = false;
                    finished = true;
                    updateNotification("Ответ: " + result.text);
                    speakText(result.text);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    LocalStats.record(this, true, selectedModel, null, durationMs, false);
                    fail(OpenCodeClient.friendlyError(e));
                });
            }
        });
    }

    private JSONArray buildMessages(String sessionId) {
        ChatStore.Session session = chatStore.get(sessionId);
        if (session == null) return null;
        try {
            JSONArray messages = new JSONArray();
            JSONObject system = new JSONObject();
            system.put("role", "system");
            system.put("content", Prompts.systemPrompt(
                    prefs.getString("responseStyle", "default"),
                    prefs.getString("customInstruction", ""),
                    true));
            messages.put(system);
            int start = Math.max(0, session.messages.size() - 16);
            for (int i = start; i < session.messages.size(); i++) {
                ChatStore.Message item = session.messages.get(i);
                if (!"user".equals(item.role) && !"assistant".equals(item.role)) continue;
                JSONObject message = new JSONObject();
                message.put("role", item.role);
                message.put("content", item.content == null ? "" : item.content);
                messages.put(message);
            }
            return messages;
        } catch (Exception e) {
            return null;
        }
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
    }

    private String apiKey() {
        return prefs.getString("apiKey", "").trim();
    }

    private String baseUrl() {
        return OpenCodeClient.normalizeBaseUrl(
                prefs.getString("apiBaseUrl", OpenCodeClient.DEFAULT_BASE_URL));
    }

    private String model() {
        return OpenCodeClient.displayModel(
                prefs.getString("model", OpenCodeClient.DEFAULT_MODEL));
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
