package com.opencode.voice;

import android.Manifest;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.switchmaterial.SwitchMaterial;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private static final int REQ_AUDIO = 100;
    private static final int REQ_FILE = 200;
    private static final int REQ_LOCATION = 301;
    private static final long MAX_ATTACHMENT_BYTES = 5L * 1024L * 1024L;
    private static final String PREFS = "opencode_voice";

    private SharedPreferences prefs;
    private ChatStore chatStore;
    private String currentSessionId = "";

    private boolean voiceMode = true;
    private boolean busy = false;
    private boolean listening = false;
    private String appliedTheme = "";

    private FrameLayout root;
    private LinearLayout mainScreen;
    private LinearLayout menuScreen;
    private LinearLayout chatContainer;
    private LinearLayout sessionsContainer;
    private LinearLayout inputBar;
    private LinearLayout attachmentBar;
    private TextView attachmentText;
    private LinearLayout voiceView;
    private ScrollView chatScroll;
    private ScrollView menuScroll;

    private TextView statusText;
    private TextView voiceHint;
    private TextView audioRouteText;
    private TextView subtitleUser;
    private TextView subtitleAssistant;
    private MaterialCardView subtitleCard;
    private MaterialButton modeButton;
    private SwitchMaterial continuousSwitch;
    private EditText input;
    private VoiceOrbView orb;

    private SpeechInput speechInput;
    private TtsManager tts;
    private AudioManager audioManager;
    private boolean voiceTurn = false;
    private int voiceGeneration = 0;
    private boolean manualStop = false;
    private Runnable autoListenRunnable;
    private SpeechInput bargeInInput;
    private Runnable bargeInStartRunnable;
    private Runnable continuousTimeoutRunnable;
    private String speakingText = "";
    private byte[] attachmentBytes;
    private String attachmentName = "";
    private String attachmentMime = "";
    private long attachmentSize = 0;
    private PowerManager.WakeLock wakeLock;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private interface JsonCallback {
        void onSuccess(JSONObject json) throws Exception;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeManager.themeRes(this));
        super.onCreate(savedInstanceState);
        appliedTheme = ThemeManager.current(this);
        setShowWhenLocked(true);
        setTurnScreenOn(false);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!prefs.contains("startScreen")) {
            prefs.edit().putString("startScreen",
                    prefs.getBoolean("voiceMode", true) ? "voice" : "chat").apply();
        }
        if (savedInstanceState == null) {
            voiceMode = !"chat".equals(prefs.getString("startScreen", "voice"));
        } else {
            voiceMode = prefs.getBoolean("voiceMode", true);
        }
        chatStore = new ChatStore(this);
        currentSessionId = prefs.getString("currentSessionId", "");
        if (currentSessionId.isEmpty()) {
            currentSessionId = prefs.getString("sessionId", "");
            if (!currentSessionId.isEmpty()) {
                prefs.edit().putString("currentSessionId", currentSessionId).apply();
            }
        }
        String requestedSession = getIntent().getStringExtra("open_session_id");
        if (requestedSession != null && !requestedSession.isEmpty()) {
            getIntent().removeExtra("open_session_id");
            currentSessionId = requestedSession;
            voiceMode = false;
            prefs.edit()
                    .putString("currentSessionId", currentSessionId)
                    .putBoolean("voiceMode", false)
                    .apply();
        } else if (savedInstanceState == null
                && "new".equals(prefs.getString("sessionOpenMode", "last"))) {
            currentSessionId = "";
        }
        if (getIntent().getBooleanExtra("force_voice", false)) {
            getIntent().removeExtra("force_voice");
            voiceMode = true;
        }
        ensureCurrentSession();
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);

        buildUi();
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (menuScreen != null && menuScreen.getVisibility() == View.VISIBLE) {
                    closeMenu();
                } else if (listening || voiceTurn) {
                    cancelVoiceTurn();
                } else if (tts != null && tts.isSpeaking()) {
                    stopSpeaking();
                } else {
                    if (tts != null) tts.stop();
                    finish();
                }
            }
        });
        tts = new TtsManager(this, new TtsManager.Listener() {
            @Override
            public void onTtsStateChanged() {
                updateAudioRoute();
            }

            @Override
            public void onSpeakingChanged(boolean speaking) {
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    onTtsSpeakingChanged(speaking);
                });
            }
        });
        applyModeUi();
        renderChat();
        if (apiKey().isEmpty()) {
            setStatus("Укажите ключ OpenCode в настройках");
        }
        orb.postDelayed(this::maybeOfferAssistantRole, 1200);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 300);
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION
            }, REQ_LOCATION);
        }

        if (getIntent().getBooleanExtra("start_listening", false)) {
            getIntent().removeExtra("start_listening");
            setMode(true);
            orb.postDelayed(this::startListening, 500);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String requestedSession = intent.getStringExtra("open_session_id");
        if (requestedSession != null && !requestedSession.isEmpty()) {
            intent.removeExtra("open_session_id");
            currentSessionId = requestedSession;
            prefs.edit().putString("currentSessionId", currentSessionId).apply();
            chatStore.reload();
            ensureCurrentSession();
            setMode(false);
            renderChat();
        }
        if (intent.getBooleanExtra("force_voice", false)) {
            intent.removeExtra("force_voice");
            setMode(true);
        }
        if (intent.getBooleanExtra("start_listening", false)) {
            intent.removeExtra("start_listening");
            setMode(true);
            orb.postDelayed(this::startListening, 300);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!appliedTheme.equals(ThemeManager.current(this))) {
            recreate();
            return;
        }
        if (tts != null) tts.refresh();
        String savedSession = prefs.getString("currentSessionId", "");
        if (!savedSession.isEmpty()) currentSessionId = savedSession;
        chatStore.reload();
        ensureCurrentSession();
        if (!voiceMode) renderChat();
        updateAudioRoute();
        if (!busy && !listening && !voiceTurn && (tts == null || !tts.isSpeaking())) {
            setStatus(apiKey().isEmpty() ? "Укажите ключ OpenCode в настройках" : "Готов");
        }
        if (menuScreen != null && menuScreen.getVisibility() == View.VISIBLE) {
            refreshMenu();
        }
        if (voiceMode && prefs.getBoolean("continuousVoice", false)) {
            scheduleAutoListen();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        cancelAutoListen();
        cancelBargeIn();
        cancelContinuousTimeout();
        if (listening || voiceTurn) {
            cancelVoiceTurn();
        }
    }

    private void ensureCurrentSession() {
        ChatStore.Session session = chatStore.get(currentSessionId);
        if (session != null) return;
        List<ChatStore.Session> sessions = chatStore.list();
        session = sessions.isEmpty() ? chatStore.create(ChatStore.DEFAULT_TITLE) : sessions.get(0);
        currentSessionId = session.id;
        prefs.edit().putString("currentSessionId", currentSessionId).apply();
    }

    private ChatStore.Session currentSession() {
        ChatStore.Session session = chatStore.get(currentSessionId);
        if (session == null) {
            ensureCurrentSession();
            session = chatStore.get(currentSessionId);
        }
        return session;
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackground(ThemeManager.background(this));

        buildMainScreen();
        buildMenuScreen();
        root.addView(mainScreen, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(menuScreen, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        menuScreen.setVisibility(View.GONE);

        setContentView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(0, bars.top, 0, Math.max(bars.bottom, ime.bottom));
            return insets;
        });
    }

    private void buildMainScreen() {
        mainScreen = new LinearLayout(this);
        mainScreen.setOrientation(LinearLayout.VERTICAL);

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(8), dp(14), dp(6));

        MaterialButton menuButton = iconButton(R.drawable.ic_menu);
        menuButton.setContentDescription("Диалоги");
        menuButton.setOnClickListener(v -> openMenu());
        topBar.addView(menuButton, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout titleBlock = new LinearLayout(this);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        titleBlock.setPadding(dp(8), 0, dp(8), 0);
        TextView title = new TextView(this);
        title.setText("Voice Assistant");
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ThemeManager.color(this, R.color.text));
        titleBlock.addView(title);
        statusText = new TextView(this);
        statusText.setText("Готов");
        statusText.setTextSize(11);
        statusText.setTextColor(ThemeManager.color(this, R.color.primary));
        statusText.setMaxLines(2);
        titleBlock.addView(statusText);
        topBar.addView(titleBlock, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        modeButton = smallButton("Чат", R.drawable.ic_chat);
        modeButton.setOnClickListener(v -> setMode(!voiceMode));
        topBar.addView(modeButton);
        mainScreen.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout content = new FrameLayout(this);
        mainScreen.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        chatScroll = new ScrollView(this);
        chatScroll.setFillViewport(true);
        chatScroll.setClipToPadding(false);
        chatContainer = new LinearLayout(this);
        chatContainer.setOrientation(LinearLayout.VERTICAL);
        chatContainer.setPadding(dp(16), dp(8), dp(16), dp(16));
        chatScroll.addView(chatContainer, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(chatScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        voiceView = new LinearLayout(this);
        voiceView.setOrientation(LinearLayout.VERTICAL);
        voiceView.setGravity(Gravity.CENTER_HORIZONTAL);
        voiceView.setPadding(dp(18), dp(4), dp(18), dp(12));

        FrameLayout orbArea = new FrameLayout(this);
        voiceView.addView(orbArea, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        orb = new VoiceOrbView(this);
        orb.setContentDescription("Начать голосовой запрос");
        orb.setOnClickListener(v -> handleOrbClick());
        FrameLayout.LayoutParams orbLp = new FrameLayout.LayoutParams(dp(272), dp(272));
        orbLp.gravity = Gravity.CENTER;
        orbArea.addView(orb, orbLp);

        voiceHint = new TextView(this);
        voiceHint.setText("Нажмите на сферу, чтобы говорить");
        voiceHint.setTextSize(15);
        voiceHint.setTextColor(ThemeManager.color(this, R.color.text_muted));
        voiceHint.setGravity(Gravity.CENTER);
        voiceHint.setPadding(dp(12), 0, dp(12), dp(12));
        voiceView.addView(voiceHint);

        subtitleCard = new MaterialCardView(this);
        subtitleCard.setCardBackgroundColor(ThemeManager.color(this, R.color.surface_high));
        subtitleCard.setRadius(dp(20));
        subtitleCard.setStrokeColor(ThemeManager.color(this, R.color.outline));
        subtitleCard.setStrokeWidth(dp(1));
        subtitleCard.setCardElevation(0);
        subtitleCard.setVisibility(View.GONE);
        LinearLayout subtitleContent = new LinearLayout(this);
        subtitleContent.setOrientation(LinearLayout.VERTICAL);
        subtitleContent.setPadding(dp(16), dp(13), dp(16), dp(13));
        subtitleUser = new TextView(this);
        subtitleUser.setTextSize(12);
        subtitleUser.setTextColor(ThemeManager.color(this, R.color.primary));
        subtitleUser.setMaxLines(2);
        subtitleUser.setEllipsize(android.text.TextUtils.TruncateAt.END);
        subtitleUser.setVisibility(View.GONE);
        subtitleContent.addView(subtitleUser);
        subtitleAssistant = new TextView(this);
        subtitleAssistant.setTextSize(15);
        subtitleAssistant.setTextColor(ThemeManager.color(this, R.color.text));
        subtitleAssistant.setLineSpacing(dp(2), 1f);
        subtitleAssistant.setMaxLines(5);
        subtitleAssistant.setEllipsize(android.text.TextUtils.TruncateAt.END);
        subtitleAssistant.setPadding(0, dp(4), 0, 0);
        subtitleContent.addView(subtitleAssistant);
        subtitleCard.addView(subtitleContent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams subtitleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subtitleLp.topMargin = dp(4);
        voiceView.addView(subtitleCard, subtitleLp);

        continuousSwitch = new SwitchMaterial(this);
        continuousSwitch.setText("Непрерывный диалог");
        continuousSwitch.setTextSize(13);
        continuousSwitch.setTextColor(ThemeManager.color(this, R.color.text_muted));
        continuousSwitch.setChecked(prefs.getBoolean("continuousVoice", false));
        continuousSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            prefs.edit().putBoolean("continuousVoice", checked).apply();
            if (!checked) {
                cancelAutoListen();
                cancelBargeIn();
                cancelContinuousTimeout();
                if (listening || voiceTurn) cancelVoiceTurn();
                setStatus("Непрерывный диалог выключен");
            } else {
                setStatus("Непрерывный диалог включён");
                if (voiceMode && !busy && !listening && !voiceTurn) {
                    if (tts != null && tts.isSpeaking()) {
                        scheduleBargeIn();
                    } else {
                        orb.postDelayed(this::startListening, 350);
                    }
                }
            }
        });
        LinearLayout.LayoutParams continuousLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        continuousLp.gravity = Gravity.CENTER;
        continuousLp.topMargin = dp(4);
        voiceView.addView(continuousSwitch, continuousLp);

        audioRouteText = new TextView(this);
        audioRouteText.setTextSize(11);
        audioRouteText.setTextColor(ThemeManager.color(this, R.color.text_muted));
        audioRouteText.setGravity(Gravity.CENTER);
        audioRouteText.setPadding(dp(12), dp(10), dp(12), 0);
        voiceView.addView(audioRouteText);

        content.addView(voiceView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        attachmentBar = new LinearLayout(this);
        attachmentBar.setOrientation(LinearLayout.HORIZONTAL);
        attachmentBar.setGravity(Gravity.CENTER_VERTICAL);
        attachmentBar.setPadding(dp(14), dp(7), dp(6), dp(7));
        attachmentBar.setBackground(roundedBg(ThemeManager.color(this, R.color.surface_high), 18, ThemeManager.color(this, R.color.outline)));
        attachmentBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams attachmentBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        attachmentBarLp.leftMargin = dp(12);
        attachmentBarLp.rightMargin = dp(12);
        attachmentBarLp.topMargin = dp(4);
        mainScreen.addView(attachmentBar, attachmentBarLp);

        attachmentText = new TextView(this);
        attachmentText.setTextSize(12);
        attachmentText.setTextColor(ThemeManager.color(this, R.color.text_muted));
        attachmentText.setMaxLines(1);
        attachmentText.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        attachmentBar.addView(attachmentText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageButton removeAttachment = new ImageButton(this);
        removeAttachment.setImageResource(R.drawable.ic_close);
        removeAttachment.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        removeAttachment.setBackgroundColor(0x00000000);
        removeAttachment.setColorFilter(ThemeManager.color(this, R.color.text_muted));
        removeAttachment.setPadding(dp(8), dp(8), dp(8), dp(8));
        removeAttachment.setContentDescription("Убрать вложение");
        removeAttachment.setOnClickListener(v -> clearAttachment());
        attachmentBar.addView(removeAttachment, new LinearLayout.LayoutParams(dp(36), dp(36)));

        inputBar = new LinearLayout(this);
        inputBar.setOrientation(LinearLayout.HORIZONTAL);
        inputBar.setGravity(Gravity.CENTER_VERTICAL);
        inputBar.setPadding(dp(12), dp(8), dp(12), dp(10));

        LinearLayout inputShell = new LinearLayout(this);
        inputShell.setOrientation(LinearLayout.HORIZONTAL);
        inputShell.setGravity(Gravity.CENTER_VERTICAL);
        inputShell.setPadding(dp(4), dp(4), dp(4), dp(4));
        inputShell.setBackground(roundedBg(
                ThemeManager.color(this, R.color.surface_high), 26,
                ThemeManager.color(this, R.color.outline)));
        inputBar.addView(inputShell, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ImageButton attach = new ImageButton(this);
        attach.setImageResource(R.drawable.ic_menu_attachment);
        attach.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        attach.setBackgroundColor(0x00000000);
        attach.setColorFilter(ThemeManager.color(this, R.color.text));
        attach.setPadding(dp(8), dp(8), dp(8), dp(8));
        attach.setMinimumWidth(0);
        attach.setMinimumHeight(0);
        attach.setContentDescription("Прикрепить файл или фото");
        attach.setOnClickListener(v -> pickFile());
        inputShell.addView(attach, new LinearLayout.LayoutParams(dp(44), dp(44)));

        input = new EditText(this);
        input.setHint("Сообщение");
        input.setTextSize(15);
        input.setTextColor(ThemeManager.color(this, R.color.text));
        input.setHintTextColor(ThemeManager.color(this, R.color.text_muted));
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMaxLines(4);
        input.setMinHeight(dp(44));
        input.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        input.setPadding(dp(8), dp(8), dp(8), dp(8));
        input.setBackgroundColor(0x00000000);
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        inputShell.addView(input, inputLp);

        ImageButton send = new ImageButton(this);
        send.setImageResource(R.drawable.ic_send);
        send.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        send.setBackground(roundedBg(ThemeManager.color(this, R.color.primary), 22, 0));
        send.setColorFilter(ThemeManager.color(this, R.color.on_primary));
        send.setPadding(dp(10), dp(10), dp(10), dp(10));
        send.setContentDescription("Отправить");
        send.setOnClickListener(v -> sendText());
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        sendLp.leftMargin = dp(2);
        inputShell.addView(send, sendLp);

        mainScreen.addView(inputBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void buildMenuScreen() {
        menuScreen = new LinearLayout(this);
        menuScreen.setOrientation(LinearLayout.VERTICAL);
        menuScreen.setBackground(ThemeManager.background(this));
        menuScreen.setPadding(dp(20), dp(10), dp(20), dp(16));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Диалоги");
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ThemeManager.color(this, R.color.text));
        top.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        MaterialButton close = iconButton(R.drawable.ic_close);
        close.setContentDescription("Закрыть меню");
        close.setOnClickListener(v -> closeMenu());
        top.addView(close, new LinearLayout.LayoutParams(dp(44), dp(44)));
        menuScreen.addView(top);

        MaterialButton newChat = primaryButton("Новый диалог", R.drawable.ic_add);
        newChat.setOnClickListener(v -> createNewSession());
        menuScreen.addView(newChat);

        TextView hint = new TextView(this);
        hint.setText("Недавние сессии. Долгое нажатие — переименовать или удалить.");
        hint.setTextSize(12);
        hint.setTextColor(ThemeManager.color(this, R.color.text_muted));
        hint.setPadding(0, dp(8), 0, dp(6));
        menuScreen.addView(hint);

        menuScroll = new ScrollView(this);
        menuScroll.setFillViewport(true);
        menuScroll.setClipToPadding(false);
        sessionsContainer = new LinearLayout(this);
        sessionsContainer.setOrientation(LinearLayout.VERTICAL);
        sessionsContainer.setPadding(0, 0, 0, dp(8));
        menuScroll.addView(sessionsContainer, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        menuScreen.addView(menuScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        MaterialButton settings = primaryButton("Настройки", R.drawable.ic_settings);
        settings.setBackgroundTintList(ColorStateList.valueOf(ThemeManager.color(this, R.color.surface_high)));
        settings.setTextColor(ThemeManager.color(this, R.color.text));
        settings.setIconTint(ColorStateList.valueOf(ThemeManager.color(this, R.color.text)));
        settings.setStrokeColor(ColorStateList.valueOf(ThemeManager.color(this, R.color.outline)));
        settings.setStrokeWidth(dp(1));
        settings.setOnClickListener(v -> openSettings());
        menuScreen.addView(settings);
    }

    private void openMenu() {
        hideKeyboard();
        refreshMenu();
        menuScreen.setVisibility(View.VISIBLE);
        mainScreen.setVisibility(View.GONE);
    }

    private void closeMenu() {
        menuScreen.setVisibility(View.GONE);
        mainScreen.setVisibility(View.VISIBLE);
    }

    private void refreshMenu() {
        if (sessionsContainer == null) return;
        sessionsContainer.removeAllViews();
        List<ChatStore.Session> sessions = chatStore.list();
        if (sessions.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Пока нет диалогов");
            empty.setTextSize(14);
            empty.setTextColor(ThemeManager.color(this, R.color.text_muted));
            empty.setPadding(dp(4), dp(20), dp(4), dp(4));
            sessionsContainer.addView(empty);
            return;
        }
        for (ChatStore.Session session : sessions) {
            sessionsContainer.addView(sessionCard(session));
        }
    }

    private MaterialCardView sessionCard(ChatStore.Session session) {
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(ThemeManager.color(this, R.color.surface));
        card.setRadius(dp(18));
        card.setStrokeWidth(dp(1));
        card.setStrokeColor(getColor(session.id.equals(currentSessionId) ? R.color.primary : R.color.outline));
        card.setCardElevation(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        card.setLayoutParams(lp);
        card.setClickable(true);
        card.setFocusable(true);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(13), dp(16), dp(13));
        TextView title = new TextView(this);
        title.setText(session.title == null || session.title.isEmpty()
                ? ChatStore.DEFAULT_TITLE : session.title);
        title.setTextSize(15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ThemeManager.color(this, R.color.text));
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        content.addView(title);

        TextView preview = new TextView(this);
        preview.setText(session.preview == null || session.preview.isEmpty()
                ? (session.messageCount == 0 ? "Пустой диалог" : "История загрузится при открытии")
                : session.preview);
        preview.setTextSize(12);
        preview.setTextColor(ThemeManager.color(this, R.color.text_muted));
        preview.setMaxLines(2);
        preview.setPadding(0, dp(3), 0, dp(3));
        content.addView(preview);

        TextView time = new TextView(this);
        time.setText(formatSessionTime(session.updatedAt));
        time.setTextSize(11);
        time.setTextColor(ThemeManager.color(this, R.color.primary));
        content.addView(time);

        card.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.setOnClickListener(v -> openSession(session.id));
        card.setOnLongClickListener(v -> {
            showSessionOptions(session);
            return true;
        });
        return card;
    }

    private String formatSessionTime(long value) {
        if (value <= 0) return "";
        Date date = new Date(value);
        Date now = new Date();
        SimpleDateFormat day = new SimpleDateFormat("dd.MM", Locale.getDefault());
        SimpleDateFormat time = new SimpleDateFormat("HH:mm", Locale.getDefault());
        if (day.format(now).equals(day.format(date))) {
            return "Сегодня, " + time.format(date);
        }
        return day.format(date) + ", " + time.format(date);
    }

    private void openSession(String id) {
        currentSessionId = id;
        prefs.edit().putString("currentSessionId", id).apply();
        clearAttachment();
        closeMenu();
        setMode(false);
        renderChat();
        setStatus("Готов");
    }

    private void createNewSession() {
        clearAttachment();
        ChatStore.Session session = chatStore.create(ChatStore.DEFAULT_TITLE);
        currentSessionId = session.id;
        prefs.edit().putString("currentSessionId", currentSessionId).apply();
        hideSubtitles();
        renderChat();
        refreshMenu();
        closeMenu();
        setStatus("Новый диалог");
    }

    private void showSessionOptions(ChatStore.Session session) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(session.title)
                .setItems(new String[]{"Переименовать", "Удалить"}, (dialog, which) -> {
                    if (which == 0) showRenameDialog(session);
                    else confirmDeleteSession(session);
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showRenameDialog(ChatStore.Session session) {
        EditText edit = new EditText(this);
        edit.setText(session.title);
        edit.setSingleLine(true);
        edit.setTextColor(ThemeManager.color(this, R.color.text));
        edit.setHintTextColor(ThemeManager.color(this, R.color.text_muted));
        edit.setPadding(dp(20), dp(10), dp(20), dp(10));
        new MaterialAlertDialogBuilder(this)
                .setTitle("Переименовать диалог")
                .setView(edit)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    String title = edit.getText() == null ? "" : edit.getText().toString().trim();
                    if (title.isEmpty()) return;
                    chatStore.rename(session.id, title);
                    refreshMenu();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void confirmDeleteSession(ChatStore.Session session) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Удалить диалог?")
                .setMessage(session.title)
                .setPositiveButton("Удалить", (dialog, which) -> {
                    chatStore.delete(session.id);
                    if (session.id.equals(currentSessionId)) {
                        List<ChatStore.Session> sessions = chatStore.list();
                        if (sessions.isEmpty()) {
                            currentSessionId = chatStore.create(ChatStore.DEFAULT_TITLE).id;
                        } else {
                            currentSessionId = sessions.get(0).id;
                        }
                        prefs.edit().putString("currentSessionId", currentSessionId).apply();
                        renderChat();
                    }
                    refreshMenu();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void openSettings() {
        closeMenu();
        if (tts != null) tts.stop();
        startActivity(new Intent(this, SettingsActivity.class));
    }

    private void setMode(boolean voice) {
        if (!voice) {
            cancelAutoListen();
            cancelBargeIn();
            cancelContinuousTimeout();
            if (listening || voiceTurn) cancelVoiceTurn();
        }
        voiceMode = voice;
        prefs.edit().putBoolean("voiceMode", voice).apply();
        applyModeUi();
    }

    private void applyModeUi() {
        if (chatScroll == null) return;
        chatScroll.setVisibility(voiceMode ? View.GONE : View.VISIBLE);
        voiceView.setVisibility(voiceMode ? View.VISIBLE : View.GONE);
        inputBar.setVisibility(voiceMode ? View.GONE : View.VISIBLE);
        if (attachmentBar != null) {
            attachmentBar.setVisibility(voiceMode || attachmentBytes == null ? View.GONE : View.VISIBLE);
        }
        if (modeButton != null) {
            modeButton.setText(voiceMode ? "Чат" : "Голос");
            modeButton.setIconResource(voiceMode ? R.drawable.ic_chat : R.drawable.ic_mic);
        }
        if (voiceMode) {
            hideKeyboard();
            setOrbIdle();
            if (prefs.getBoolean("continuousVoice", false)) {
                scheduleAutoListen();
            }
        } else {
            if (tts != null) tts.stop();
            hideSubtitles();
            renderChat();
            hideKeyboard();
        }
        updateAudioRoute();
    }

    private void renderChat() {
        if (chatContainer == null) return;
        chatContainer.removeAllViews();
        ChatStore.Session session = currentSession();
        if (session == null || session.messages.isEmpty()) {
            MaterialCardView welcome = new MaterialCardView(this);
            welcome.setCardBackgroundColor(ThemeManager.color(this, R.color.surface));
            welcome.setRadius(dp(22));
            welcome.setStrokeColor(ThemeManager.color(this, R.color.outline));
            welcome.setStrokeWidth(dp(1));
            welcome.setCardElevation(0);
            LinearLayout content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(dp(20), dp(18), dp(20), dp(18));
            TextView title = new TextView(this);
            title.setText("Чем помочь?");
            title.setTextSize(19);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setTextColor(ThemeManager.color(this, R.color.text));
            content.addView(title);
            TextView text = new TextView(this);
            text.setText("Напишите сообщение или переключитесь в голосовой режим.");
            text.setTextSize(14);
            text.setTextColor(ThemeManager.color(this, R.color.text_muted));
            text.setLineSpacing(dp(2), 1f);
            text.setPadding(0, dp(6), 0, 0);
            content.addView(text);
            welcome.addView(content, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            chatContainer.addView(welcome, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            for (ChatStore.Message message : session.messages) {
                addBubble(message.role, message.content);
            }
        }
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void addBubble(String role, String text) {
        if (text == null || text.trim().isEmpty()) return;
        boolean user = "user".equals(role);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(user ? Gravity.END : Gravity.START);

        TextView bubble = new TextView(this);
        bubble.setText(text);
        bubble.setTextSize(15);
        bubble.setTextIsSelectable(true);
        bubble.setLineSpacing(dp(2), 1f);
        bubble.setPadding(dp(14), dp(10), dp(14), dp(10));
        bubble.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.82f));
        if (user) {
            bubble.setTextColor(ThemeManager.color(this, R.color.on_primary));
            bubble.setBackground(roundedBg(ThemeManager.color(this, R.color.primary), 18, 0));
        } else {
            bubble.setTextColor(ThemeManager.color(this, R.color.text));
            bubble.setBackground(roundedBg(ThemeManager.color(this, R.color.surface_high), 18, ThemeManager.color(this, R.color.outline)));
        }
        row.addView(bubble);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        chatContainer.addView(row, lp);
    }

    private void sendText() {
        if (busy) {
            toast("Дождитесь ответа");
            return;
        }
        if (apiKey().isEmpty()) {
            setStatus("Укажите ключ OpenCode в настройках");
            toast("Сначала вставьте ключ OpenCode в настройках → Связь");
            return;
        }
        String text = input.getText() == null ? "" : input.getText().toString().trim();
        boolean hasAttachment = attachmentBytes != null && !attachmentName.isEmpty();
        if (text.isEmpty() && !hasAttachment) return;

        String promptText = text.isEmpty() ? "Посмотри прикреплённый файл." : text;
        String displayText = text;
        if (hasAttachment) {
            displayText = (displayText.isEmpty() ? "" : displayText + "\n") + "📎 " + attachmentName;
        }
        input.setText("");
        ChatStore.Session session = currentSession();
        chatStore.append(session.id, "user", displayText);
        renderChat();
        acquireWakeLock();
        setStatus(hasAttachment ? "Отправляю вложение..." : "Думаю...");
        busy = true;

        final String requestSession = session.id;
        final String selectedModel = model();
        final Object userContent;
        try {
            userContent = hasAttachment
                    ? buildUserContent(promptText, attachmentName, attachmentMime, attachmentBytes)
                    : promptText;
        } catch (Exception e) {
            busy = false;
            releaseWakeLock();
            setStatus("Ошибка: " + e.getMessage());
            return;
        }
        final JSONArray messages = buildMessages(requestSession, userContent);
        if (messages == null) {
            busy = false;
            releaseWakeLock();
            setStatus("Не удалось собрать историю");
            return;
        }
        clearAttachment();

        executor.execute(() -> {
            try {
                OpenCodeClient.Result result = AgentEngine.run(
                        this, apiKey(), baseUrl(), selectedModel, messages, requestSession,
                        prefs.getFloat("temperature", 0.3f), prefs.getInt("maxSteps", 6),
                        status -> runOnUiThread(() -> setStatus(status)));
                runOnUiThread(() -> {
                    chatStore.append(requestSession, "assistant", result.text);
                    LocalStats.record(this, false, selectedModel, result, 0, true);
                    busy = false;
                    if (requestSession.equals(currentSessionId)) renderChat();
                    setStatus("Готов");
                    releaseWakeLock();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    LocalStats.record(this, false, selectedModel, null, 0, false);
                    busy = false;
                    setStatus("Ошибка: " + OpenCodeClient.friendlyError(e));
                    releaseWakeLock();
                });
            }
        });
    }

    private void pickFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "image/*", "text/*", "application/json", "application/xml",
                "text/csv", "text/markdown", "application/pdf"
        });
        try {
            startActivityForResult(intent, REQ_FILE);
        } catch (Exception e) {
            toast("Не удалось открыть выбор файла");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_FILE || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri != null) readAttachment(uri);
    }

    private void readAttachment(Uri uri) {
        try {
            String name = "file";
            long size = -1;
            try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
                    if (nameIndex >= 0) name = cursor.getString(nameIndex);
                    if (sizeIndex >= 0) size = cursor.getLong(sizeIndex);
                }
            }
            if (size > MAX_ATTACHMENT_BYTES) {
                toast("Файл больше 5 МБ");
                return;
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                if (is == null) throw new IllegalStateException("cannot open file");
                byte[] buffer = new byte[16 * 1024];
                int read;
                long total = 0;
                while ((read = is.read(buffer)) > 0) {
                    total += read;
                    if (total > MAX_ATTACHMENT_BYTES) {
                        toast("Файл больше 5 МБ");
                        clearAttachment();
                        return;
                    }
                    out.write(buffer, 0, read);
                }
            }
            attachmentBytes = out.toByteArray();
            attachmentName = name == null || name.isEmpty() ? "file" : name;
            attachmentMime = getContentResolver().getType(uri);
            if (attachmentMime == null || attachmentMime.isEmpty()) attachmentMime = "application/octet-stream";
            attachmentSize = attachmentBytes.length;
            showAttachmentBar();
            setStatus("Вложение готово: " + attachmentName);
        } catch (Exception e) {
            clearAttachment();
            toast("Не удалось прочитать файл: " + e.getMessage());
        }
    }

    private void showAttachmentBar() {
        if (attachmentBar == null) return;
        attachmentText.setText("📎 " + attachmentName + " · " + humanSize(attachmentSize));
        attachmentBar.setVisibility(voiceMode ? View.GONE : View.VISIBLE);
    }

    private void clearAttachment() {
        attachmentBytes = null;
        attachmentName = "";
        attachmentMime = "";
        attachmentSize = 0;
        if (attachmentBar != null) attachmentBar.setVisibility(View.GONE);
    }

    private String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " Б";
        if (bytes < 1024 * 1024) return String.format(Locale.getDefault(), "%.1f КБ", bytes / 1024.0);
        return String.format(Locale.getDefault(), "%.1f МБ", bytes / (1024.0 * 1024.0));
    }

    private void handleOrbClick() {
        if (tts != null && tts.isSpeaking()) {
            boolean continuous = prefs.getBoolean("continuousVoice", false);
            stopSpeaking();
            if (continuous) {
                manualStop = false;
                orb.postDelayed(this::startListening, 250);
            }
            return;
        }
        if (listening || voiceTurn) {
            cancelVoiceTurn();
            return;
        }
        startListening();
    }

    private void startListening() {
        cancelAutoListen();
        cancelBargeIn();
        manualStop = false;
        if (menuScreen != null && menuScreen.getVisibility() == View.VISIBLE) closeMenu();
        if (!voiceMode) setMode(true);
        if (busy) {
            toast("Дождитесь ответа");
            return;
        }
        if (tts != null && tts.isSpeaking()) {
            stopSpeaking();
            return;
        }
        if (!hasAudioPermissions()) {
            requestAudioPermissions();
            return;
        }
        if (apiKey().isEmpty()) {
            setStatus("Укажите ключ OpenCode в настройках");
            toast("Сначала вставьте ключ OpenCode в настройках → Связь");
            return;
        }
        if (speechInput != null) speechInput.destroy();
        acquireWakeLock();
        hideSubtitles();
        if (orb != null) orb.setLevel(0);
        listening = true;
        voiceTurn = true;
        final int generation = ++voiceGeneration;
        setStatus("Слушаю...");
        setOrb(VoiceOrbView.State.LISTENING, "Говорите...");
        updateAudioRoute();

        speechInput = new SpeechInput(this, new SpeechInput.Listener() {
            @Override
            public void onReady() {
                if (generation != voiceGeneration) return;
                setStatus("Говорите...");
                setOrb(VoiceOrbView.State.LISTENING, "Говорите...");
            }

            @Override
            public void onBeginningOfSpeech() {
                if (generation != voiceGeneration) return;
                cancelContinuousTimeout();
                setOrb(VoiceOrbView.State.LISTENING, "Слушаю...");
            }

            @Override
            public void onRmsChanged(float level) {
                if (generation == voiceGeneration && orb != null && listening) {
                    orb.setLevel(level);
                }
            }

            @Override
            public void onPartialResult(String text) {
                if (generation != voiceGeneration) return;
                if (text != null && !text.isEmpty()) {
                    cancelContinuousTimeout();
                    setStatus("Слышу: " + text);
                }
            }

            @Override
            public void onEndOfSpeech() {
                if (generation != voiceGeneration) return;
                cancelContinuousTimeout();
                setStatus("Распознаю...");
                setOrb(VoiceOrbView.State.THINKING, "Распознаю...");
            }

            @Override
            public void onResult(String text, long durationMs) {
                if (generation != voiceGeneration) return;
                cancelContinuousTimeout();
                listening = false;
                speechInput = null;
                if (orb != null) orb.setLevel(0);
                sendTranscript(text, durationMs, generation);
            }

            @Override
            public void onError(String message) {
                if (generation != voiceGeneration) return;
                cancelContinuousTimeout();
                listening = false;
                voiceTurn = false;
                busy = false;
                speechInput = null;
                releaseWakeLock();
                if (orb != null) orb.setLevel(0);
                if (isNoSpeechError(message)
                        && prefs.getBoolean("continuousVoice", false)) {
                    disableContinuousOnTimeout();
                    return;
                }
                setOrb(VoiceOrbView.State.ERROR, "Не получилось");
                setStatus(message);
                updateAudioRoute();
            }

            @Override
            public void onCanceled() {
                if (generation != voiceGeneration) return;
                cancelContinuousTimeout();
                listening = false;
                voiceTurn = false;
                speechInput = null;
                releaseWakeLock();
                if (orb != null) orb.setLevel(0);
                setOrbIdle();
                setStatus("Отменено");
            }
        });
        if (prefs.getBoolean("continuousVoice", false)) {
            scheduleContinuousTimeout();
            speechInput.startContinuous(continuousTimeoutMs());
        } else {
            cancelContinuousTimeout();
            speechInput.start();
        }
    }

    private void scheduleContinuousTimeout() {
        cancelContinuousTimeout();
        continuousTimeoutRunnable = () -> {
            continuousTimeoutRunnable = null;
            if (!listening || manualStop
                    || !prefs.getBoolean("continuousVoice", false)) {
                return;
            }
            cancelVoiceTurn();
            disableContinuousOnTimeout();
        };
        mainHandler.postDelayed(continuousTimeoutRunnable, continuousTimeoutMs() + 1000L);
    }

    private void cancelContinuousTimeout() {
        if (continuousTimeoutRunnable != null) {
            mainHandler.removeCallbacks(continuousTimeoutRunnable);
            continuousTimeoutRunnable = null;
        }
    }

    private long continuousTimeoutMs() {
        // Android SpeechRecognizer caps its own no-speech timeout; this is a
        // safety fallback and the requested intent hint for engines that
        // support longer silence windows.
        return 30_000L;
    }

    private void cancelVoiceTurn() {
        manualStop = true;
        cancelAutoListen();
        cancelBargeIn();
        cancelContinuousTimeout();
        voiceGeneration++;
        if (speechInput != null) {
            speechInput.cancel();
            speechInput.destroy();
            speechInput = null;
        }
        listening = false;
        voiceTurn = false;
        busy = false;
        releaseWakeLock();
        if (orb != null) orb.setLevel(0);
        setOrbIdle();
        setStatus("Отменено");
    }

    private void stopSpeaking() {
        manualStop = true;
        cancelAutoListen();
        cancelBargeIn();
        cancelContinuousTimeout();
        if (tts != null) tts.stop();
        if (orb != null) orb.setLevel(0);
        setOrbIdle();
        setStatus("Готов");
        releaseWakeLock();
    }

    private boolean isNoSpeechError(String message) {
        String value = message == null ? "" : message.toLowerCase(Locale.ROOT);
        return value.contains("речь не распознана")
                || value.contains("ни слова")
                || value.contains("no speech");
    }

    private void disableContinuousOnTimeout() {
        cancelContinuousTimeout();
        prefs.edit().putBoolean("continuousVoice", false).apply();
        if (continuousSwitch != null && continuousSwitch.isChecked()) {
            continuousSwitch.setChecked(false);
        }
        setOrbIdle();
        setStatus("Тишина — непрерывный диалог выключен");
    }

    private void scheduleAutoListen() {
        if (!voiceMode || manualStop || busy || listening || voiceTurn) return;
        if (apiKey().isEmpty()) return;
        if (!prefs.getBoolean("continuousVoice", false)) return;
        if (tts != null && tts.isSpeaking()) return;
        cancelAutoListen();
        autoListenRunnable = () -> {
            autoListenRunnable = null;
            if (!voiceMode || manualStop || busy || listening || voiceTurn) return;
            if (!prefs.getBoolean("continuousVoice", false)) return;
            if (tts != null && tts.isSpeaking()) {
                scheduleAutoListen();
                return;
            }
            startListening();
        };
        mainHandler.postDelayed(autoListenRunnable, 650);
    }

    private void cancelAutoListen() {
        if (autoListenRunnable != null) {
            mainHandler.removeCallbacks(autoListenRunnable);
            autoListenRunnable = null;
        }
    }

    private void scheduleBargeIn() {
        if (!voiceMode || manualStop || busy || listening || voiceTurn) return;
        if (!prefs.getBoolean("continuousVoice", false)) return;
        if (!hasHeadsetOutput()) return;
        if (tts == null || !tts.isSpeaking()) return;
        cancelBargeIn();
        bargeInStartRunnable = this::startBargeIn;
        mainHandler.postDelayed(bargeInStartRunnable, 700);
    }

    private void startBargeIn() {
        bargeInStartRunnable = null;
        if (!voiceMode || manualStop || busy || listening || voiceTurn) return;
        if (!prefs.getBoolean("continuousVoice", false)) return;
        if (tts == null || !tts.isSpeaking()) return;
        final int generation = ++voiceGeneration;
        bargeInInput = new SpeechInput(this, new SpeechInput.Listener() {
            private boolean promoted = false;

            @Override
            public void onReady() {
                // wait for actual words; TTS audio is filtered below
            }

            @Override
            public void onBeginningOfSpeech() {
                // do not promote on onset alone: speaker echo also triggers it
            }

            @Override
            public void onRmsChanged(float level) {
                if (promoted && orb != null) orb.setLevel(level);
            }

            @Override
            public void onPartialResult(String text) {
                if (generation != voiceGeneration || promoted) return;
                if (looksLikeEcho(text)) return;
                promoted = true;
                promoteBargeIn(generation);
            }

            @Override
            public void onEndOfSpeech() {
                if (promoted) {
                    setStatus("Распознаю...");
                    setOrb(VoiceOrbView.State.THINKING, "Распознаю...");
                }
            }

            @Override
            public void onResult(String text, long durationMs) {
                if (generation != voiceGeneration) return;
                if (!promoted) {
                    boolean ttsFinished = tts == null || !tts.isSpeaking();
                    if (ttsFinished && text != null && !text.isEmpty()
                            && !looksLikeEcho(text)) {
                        bargeInInput = null;
                        listening = false;
                        speechInput = null;
                        sendTranscript(text, durationMs, generation);
                    } else {
                        cancelBargeIn();
                    }
                    return;
                }
                listening = false;
                speechInput = null;
                if (orb != null) orb.setLevel(0);
                sendTranscript(text, durationMs, generation);
            }

            @Override
            public void onError(String message) {
                if (generation != voiceGeneration) return;
                if (!promoted) {
                    boolean timeout = isNoSpeechError(message)
                            && prefs.getBoolean("continuousVoice", false);
                    cancelContinuousTimeout();
                    cancelBargeIn();
                    if (timeout) {
                        disableContinuousOnTimeout();
                    }
                    return;
                }
                cancelContinuousTimeout();
                listening = false;
                voiceTurn = false;
                busy = false;
                speechInput = null;
                releaseWakeLock();
                if (orb != null) orb.setLevel(0);
                if (isNoSpeechError(message)
                        && prefs.getBoolean("continuousVoice", false)) {
                    disableContinuousOnTimeout();
                    return;
                }
                setOrb(VoiceOrbView.State.ERROR, "Не получилось");
                setStatus(message);
                updateAudioRoute();
            }

            @Override
            public void onCanceled() {
                // handled by cancelBargeIn / promote
            }
        });
        bargeInInput.startForBargeIn(continuousTimeoutMs());
    }

    private void promoteBargeIn(int generation) {
        if (generation != voiceGeneration || bargeInInput == null) return;
        cancelAutoListen();
        SpeechInput input = bargeInInput;
        bargeInInput = null;
        speechInput = input;
        listening = true;
        voiceTurn = true;
        manualStop = false;
        setStatus("Слушаю...");
        setOrb(VoiceOrbView.State.LISTENING, "Слушаю...");
        if (tts != null) tts.stop();
        if (prefs.getBoolean("continuousVoice", false)) {
            scheduleContinuousTimeout();
        }
    }

    private void cancelBargeIn() {
        if (bargeInStartRunnable != null) {
            mainHandler.removeCallbacks(bargeInStartRunnable);
            bargeInStartRunnable = null;
        }
        if (bargeInInput != null) {
            bargeInInput.cancel();
            bargeInInput.destroy();
            bargeInInput = null;
            voiceGeneration++;
        }
    }

    private boolean hasHeadsetOutput() {
        if (audioManager == null) return false;
        try {
            for (AudioDeviceInfo device : audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                int type = device.getType();
                if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                        || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                        || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                        || type == AudioDeviceInfo.TYPE_USB_HEADSET) {
                    return true;
                }
            }
        } catch (Exception ignored) {
            // no route information
        }
        return false;
    }

    private boolean looksLikeEcho(String text) {
        String candidate = normalizeSpeech(text);
        String source = normalizeSpeech(speakingText);
        if (candidate.length() < 3 || source.isEmpty()) return false;
        if (source.contains(candidate) || candidate.contains(source)) return true;
        String[] words = candidate.split(" ");
        if (words.length == 0) return false;
        int matches = 0;
        for (String word : words) {
            if (word.length() >= 3 && source.contains(word)) matches++;
        }
        return matches * 3 >= words.length * 2;
    }

    private String normalizeSpeech(String value) {
        if (value == null) return "";
        return value.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-zа-яё0-9 ]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private void sendTranscript(String text, long durationMs, int generation) {
        if (text == null || text.trim().isEmpty()) {
            voiceTurn = false;
            busy = false;
            releaseWakeLock();
            setOrb(VoiceOrbView.State.ERROR, "Речь не распознана");
            setStatus("Речь не распознана");
            return;
        }
        if (generation != voiceGeneration) return;
        ChatStore.Session session = currentSession();
        chatStore.append(session.id, "user", text);
        renderChat();
        showSubtitles(text, "");
        busy = true;
        voiceTurn = true;
        setStatus("Думаю...");
        setOrb(VoiceOrbView.State.THINKING, "Думаю...");
        final String requestSession = session.id;
        final JSONArray messages = buildMessages(requestSession, null);
        if (messages == null) {
            busy = false;
            voiceTurn = false;
            releaseWakeLock();
            setOrb(VoiceOrbView.State.ERROR, "Ошибка");
            setStatus("Не удалось собрать историю");
            return;
        }
        final String selectedModel = model();
        executor.execute(() -> {
            try {
                OpenCodeClient.Result result = AgentEngine.run(
                        this, apiKey(), baseUrl(), selectedModel, messages, requestSession,
                        prefs.getFloat("temperature", 0.3f), prefs.getInt("maxSteps", 6),
                        status -> runOnUiThread(() -> {
                            if (generation == voiceGeneration) setStatus(status);
                        }));
                runOnUiThread(() -> {
                    if (generation != voiceGeneration) return;
                    chatStore.append(requestSession, "assistant", result.text);
                    LocalStats.record(this, true, selectedModel, result, durationMs, true);
                    busy = false;
                    voiceTurn = false;
                    renderChat();
                    showSubtitles(text, result.text);
                    setStatus("Готов");
                    if (voiceMode) {
                        setOrb(VoiceOrbView.State.SPEAKING, "Отвечаю...");
                        speakText(result.text);
                    } else {
                        setOrbIdle();
                        releaseWakeLock();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (generation != voiceGeneration) return;
                    LocalStats.record(this, true, selectedModel, null, durationMs, false);
                    busy = false;
                    voiceTurn = false;
                    releaseWakeLock();
                    setOrb(VoiceOrbView.State.ERROR, "Не получилось");
                    setStatus("Ошибка: " + OpenCodeClient.friendlyError(e));
                    updateAudioRoute();
                });
            }
        });
    }

    private JSONArray buildMessages(String sessionId, Object lastUserContent) {
        ChatStore.Session session = chatStore.get(sessionId);
        if (session == null) return null;
        JSONArray messages = new JSONArray();
        try {
            JSONObject system = new JSONObject();
            system.put("role", "system");
            system.put("content", Prompts.systemPrompt(
                    prefs.getString("responseStyle", "default"),
                    prefs.getString("customInstruction", ""),
                    voiceMode));
            messages.put(system);
            List<ChatStore.Message> history = session.messages;
            int start = Math.max(0, history.size() - 16);
            for (int i = start; i < history.size(); i++) {
                ChatStore.Message item = history.get(i);
                if (!"user".equals(item.role) && !"assistant".equals(item.role)) continue;
                JSONObject message = new JSONObject();
                message.put("role", item.role);
                if (lastUserContent != null && i == history.size() - 1
                        && "user".equals(item.role)) {
                    message.put("content", lastUserContent);
                } else {
                    message.put("content", item.content == null ? "" : item.content);
                }
                messages.put(message);
            }
        } catch (Exception e) {
            return null;
        }
        return messages;
    }

    private Object buildUserContent(String text, String attachmentName,
                                    String mimeType, byte[] bytes) throws Exception {
        String prompt = text == null ? "" : text;
        if (bytes == null || bytes.length == 0 || attachmentName == null || attachmentName.isEmpty()) {
            return prompt;
        }
        String mime = mimeType == null ? "application/octet-stream" : mimeType;
        String lower = mime.toLowerCase(Locale.ROOT);
        if (lower.startsWith("image/")) {
            JSONArray content = new JSONArray();
            JSONObject textPart = new JSONObject();
            textPart.put("type", "text");
            textPart.put("text", prompt.isEmpty() ? "Посмотри прикреплённое изображение." : prompt);
            content.put(textPart);
            JSONObject imagePart = new JSONObject();
            imagePart.put("type", "image_url");
            JSONObject imageUrl = new JSONObject();
            imageUrl.put("url", "data:" + mime + ";base64,"
                    + Base64.encodeToString(bytes, Base64.NO_WRAP));
            imagePart.put("image_url", imageUrl);
            content.put(imagePart);
            return content;
        }
        if (lower.startsWith("text/") || lower.contains("json") || lower.contains("xml")
                || lower.contains("csv") || lower.contains("yaml") || lower.contains("markdown")) {
            String fileText = new String(bytes, StandardCharsets.UTF_8);
            if (fileText.length() > 24_000) fileText = fileText.substring(0, 24_000) + "\n…";
            prompt = (prompt.isEmpty() ? "" : prompt + "\n\n")
                    + "[Файл: " + attachmentName + "]\n" + fileText;
            return prompt;
        }
        return (prompt.isEmpty() ? "" : prompt + "\n\n")
                + "[Приложен файл: " + attachmentName + ", " + mime + ", "
                + bytes.length + " байт. Бинарный формат не читается напрямую.]";
    }

    private void speakText(String text) {
        if (text == null || text.isEmpty()) return;
        speakingText = text;
        if (tts != null) tts.speak(text);
    }

    private void onTtsSpeakingChanged(boolean speaking) {
        if (!voiceMode) return;
        if (speaking) {
            cancelAutoListen();
            setOrb(VoiceOrbView.State.SPEAKING, "Отвечаю...");
            setStatus("Отвечаю...");
            scheduleBargeIn();
        } else {
            // On a headset the barge-in recognizer is already listening. Keep
            // that session instead of stopping and starting a new one, so the
            // dialog has no extra start/stop sound between the answer and the
            // next sentence.
            if (!manualStop && bargeInInput != null && !listening
                    && prefs.getBoolean("continuousVoice", false)) {
                speakingText = "";
                setOrb(VoiceOrbView.State.LISTENING, "Слушаю...");
                setStatus("Слушаю...");
                return;
            }
            cancelBargeIn();
            if (!busy && !listening) {
                setOrbIdle();
                setStatus("Готов");
                releaseWakeLock();
                scheduleAutoListen();
            }
        }
    }

    private void showSubtitles(String user, String assistant) {
        if (subtitleCard == null) return;
        if (user != null && !user.isEmpty()) {
            subtitleUser.setText("Вы: " + user);
            subtitleUser.setVisibility(View.VISIBLE);
        } else {
            subtitleUser.setVisibility(View.GONE);
        }
        subtitleAssistant.setText(assistant == null ? "" : assistant);
        subtitleCard.setVisibility(View.VISIBLE);
    }

    private void hideSubtitles() {
        if (subtitleCard == null) return;
        subtitleCard.setVisibility(View.GONE);
        subtitleUser.setText("");
        subtitleAssistant.setText("");
    }

    private void setOrb(VoiceOrbView.State state, String hint) {
        if (orb != null) {
            orb.setState(state);
            orb.setContentDescription(hint);
        }
        if (voiceHint != null) voiceHint.setText(hint);
    }

    private void setOrbIdle() {
        setOrb(VoiceOrbView.State.IDLE, "Нажмите на сферу, чтобы говорить");
    }

    private void maybeOfferAssistantRole() {
        if (listening || busy) return;
        if (prefs.getBoolean("assistantRolePrompted", false)) return;
        RoleManager roleManager = getSystemService(RoleManager.class);
        if (roleManager == null || !roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) return;
        if (roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)) return;
        prefs.edit().putBoolean("assistantRolePrompted", true).apply();
        new MaterialAlertDialogBuilder(this)
                .setTitle("Сделать Voice Assistant ассистентом?")
                .setMessage("Android будет открывать это приложение кнопкой или жестом вызова ассистента, а наушники смогут запускать его стандартной командой.")
                .setPositiveButton("Назначить", (dialog, which) -> {
                    try {
                        startActivity(roleManager.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT));
                    } catch (Exception e) {
                        toast("Не удалось запросить роль ассистента");
                    }
                })
                .setNegativeButton("Позже", null)
                .show();
    }

    private void updateAudioRoute() {
        if (audioRouteText == null) return;
        if (audioManager == null) {
            audioRouteText.setText("Ввод и вывод: активное устройство системы");
            return;
        }
        boolean headsetInput = false;
        boolean headphoneOutput = false;
        try {
            for (AudioDeviceInfo device : audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                int type = device.getType();
                if (type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                        || type == AudioDeviceInfo.TYPE_USB_HEADSET) {
                    headsetInput = true;
                }
            }
            for (AudioDeviceInfo device : audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                int type = device.getType();
                if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                        || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                        || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                        || type == AudioDeviceInfo.TYPE_USB_HEADSET) {
                    headphoneOutput = true;
                }
            }
        } catch (Exception ignored) {
            // use the generic label
        }
        audioRouteText.setText("Ввод: " + (headsetInput
                        ? "микрофон наушников" : "микрофон телефона")
                + " · Вывод: " + (headphoneOutput ? "наушники" : "динамик телефона"));
    }

    private boolean hasAudioPermissions() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        return Build.VERSION.SDK_INT < 31
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestAudioPermissions() {
        ArrayList<String> permissions = new ArrayList<>();
        permissions.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 31) {
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        requestPermissions(permissions.toArray(new String[0]), REQ_AUDIO);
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

    private String enc(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return value;
        }
    }

    private static String readAll(InputStream is) throws IOException {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        }
        return sb.toString();
    }

    private MaterialButton iconButton(int icon) {
        MaterialButton button = new MaterialButton(this);
        button.setIconResource(icon);
        button.setIconTint(ColorStateList.valueOf(ThemeManager.color(this, R.color.text)));
        button.setBackgroundTintList(ColorStateList.valueOf(0x00000000));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setPadding(0, 0, 0, 0);
        button.setMinWidth(0);
        button.setMinHeight(0);
        return button;
    }

    private MaterialButton smallButton(String text, int icon) {
        MaterialButton button = new MaterialButton(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setIconResource(icon);
        button.setIconGravity(MaterialButton.ICON_GRAVITY_START);
        button.setIconSize(dp(17));
        button.setIconPadding(dp(4));
        button.setIconTint(ColorStateList.valueOf(ThemeManager.color(this, R.color.text)));
        button.setBackgroundTintList(ColorStateList.valueOf(ThemeManager.color(this, R.color.surface_high)));
        button.setTextColor(ThemeManager.color(this, R.color.text));
        button.setStrokeColor(ColorStateList.valueOf(ThemeManager.color(this, R.color.outline)));
        button.setStrokeWidth(dp(1));
        button.setCornerRadius(dp(16));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setPadding(dp(10), 0, dp(12), 0);
        button.setMinWidth(0);
        return button;
    }

    private MaterialButton primaryButton(String text, int icon) {
        MaterialButton button = new MaterialButton(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setIconResource(icon);
        button.setIconGravity(MaterialButton.ICON_GRAVITY_START);
        button.setIconSize(dp(20));
        button.setIconPadding(dp(8));
        button.setIconTint(ColorStateList.valueOf(ThemeManager.color(this, R.color.on_primary)));
        button.setBackgroundTintList(ColorStateList.valueOf(ThemeManager.color(this, R.color.primary)));
        button.setTextColor(ThemeManager.color(this, R.color.on_primary));
        button.setCornerRadius(dp(16));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        button.setLayoutParams(lp);
        return button;
    }

    private GradientDrawable roundedBg(int color, int radiusDp, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) {
            drawable.setStroke(dp(1), strokeColor);
        }
        return drawable;
    }

    private void setStatus(String value) {
        runOnUiThread(() -> {
            if (statusText != null) statusText.setText(value);
        });
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoiceAssistant:request");
                wakeLock.setReferenceCounted(false);
            }
            if (!wakeLock.isHeld()) {
                wakeLock.acquire(120_000);
            }
        } catch (Exception ignored) {
            // the request still works while the screen is on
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

    private void toast(String value) {
        Toast.makeText(this, value, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO) {
            boolean granted = grantResults.length > 0;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    granted = false;
                    break;
                }
            }
            if (granted) startListening();
            else setStatus("Нужны разрешения на микрофон и Bluetooth");
        } else if (requestCode == REQ_LOCATION) {
            boolean granted = grantResults.length > 0;
            for (int result : grantResults) {
                if (result == PackageManager.PERMISSION_GRANTED) {
                    granted = true;
                    break;
                }
            }
            setStatus(granted ? "Геоданные доступны" : "Геоданные: разрешение не выдано");
        }
    }

    @Override
    protected void onDestroy() {
        cancelAutoListen();
        cancelBargeIn();
        cancelContinuousTimeout();
        if (speechInput != null) {
            speechInput.destroy();
            speechInput = null;
        }
        executor.shutdownNow();
        releaseWakeLock();
        if (tts != null) {
            tts.shutdown();
            tts = null;
        }
        super.onDestroy();
    }
}
