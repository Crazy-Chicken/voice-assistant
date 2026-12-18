package com.opencode.voice;

import android.Manifest;
import android.app.role.RoleManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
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
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends AppCompatActivity
        implements PermissionManager.Prompt, QuestionManager.Prompt,
        AgentRuntime.UiListener {
    private static final int REQ_AUDIO = 100;
    private static final int REQ_FILE = 200;
    private static final int ATTACH_PHOTOS_VIDEOS = 1;
    private static final int ATTACH_DOCUMENTS = 2;
    private static final int ATTACH_AUDIO = 3;
    private static final int ATTACH_ALL_FILES = 4;
    private static final long MAX_ATTACHMENT_BYTES = 5L * 1024L * 1024L;
    private static final String PREFS = "opencode_voice";

    private SharedPreferences prefs;
    private ProviderStore providerStore;
    private ChatStore chatStore;
    private PromptCommandStore commandStore;
    private AgentRunStore agentRunStore;
    private final AtomicBoolean agentCancelFlag = new AtomicBoolean(false);
    private final Set<String> expandedAgentRuns = new LinkedHashSet<>();
    private final SimpleDateFormat agentTimeFormat =
            new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
    private LinearLayout activeAgentHolder;
    private String activeAgentRunId = "";
    private AlertDialog permissionDialog;
    private String permissionRequestId = "";
    private PermissionManager.Callback permissionCallback;
    private PermissionManager.Request permissionRequest;
    private boolean activityResumed;
    private AlertDialog questionDialog;
    private String questionRequestId = "";
    private QuestionManager.Callback questionCallback;
    private SpeechInput approvalInput;
    private boolean approvalListening = false;
    private String approvalVoiceRequestId = "";
    private String currentSessionId = "";

    private boolean voiceMode = true;
    private boolean busy = false;
    private boolean listening = false;
    private String appliedTheme = "";
    private String appliedAnimationStyle = "";

    private FrameLayout root;
    private LinearLayout mainScreen;
    private LinearLayout menuScreen;
    private LinearLayout chatContainer;
    private LinearLayout liveHolder;
    private TextView liveBubble;
    private String liveText = "";
    private LinearLayout sessionsContainer;
    private LinearLayout inputBar;
    private LinearLayout attachmentBar;
    private LinearLayout attachmentChips;
    private final List<PendingAttachment> pendingAttachments = new ArrayList<>();
    private HorizontalScrollView commandSuggestionsScroll;
    private LinearLayout commandSuggestions;
    private LinearLayout voiceView;
    private ScrollView chatScroll;
    private ScrollView menuScroll;

    private TextView statusText;
    private TextView voiceHint;
    private TextView audioRouteText;
    private TextView subtitleUser;
    private SyncedTickerView subtitleAssistant;
    private BlockSubtitleView subtitleBlock;
    private String appliedSubtitleStyle = "";
    private MaterialCardView subtitleCard;
    private MaterialButton modeButton;
    private MaterialButton agentModeButton;
    private MaterialButton agentProfileButton;
    private SwitchMaterial continuousSwitch;
    private EditText input;
    private VoiceOrbView orb;
    private LinearLayout chatInputShell;
    private ImageButton chatAttachButton;
    private ImageButton chatSendButton;
    private LinearLayout chatRecordInfo;
    private TextView chatRecordTimer;
    private TextView chatRecordCancelHint;
    private FrameLayout chatMicContainer;
    private VoiceWaveRingView chatRecordWave;

    private SpeechInput speechInput;
    private SpeechInput chatVoiceInput;
    private boolean chatRecording;
    private boolean chatStopping;
    private boolean chatCancelArmed;
    private boolean chatVoiceTouchActive;
    private boolean chatVoicePermissionPending;
    private boolean chatVoiceMicStarted;
    private float chatVoiceDownX;
    private long chatVoiceStartedAt;
    private int chatVoiceGeneration;
    private Runnable chatRecordTimerRunnable;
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
        providerStore = new ProviderStore(this);
        LocalAsr.warmUp(this);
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
        commandStore = new PromptCommandStore(this);
        agentRunStore = new AgentRunStore(this);
        if (!AgentRuntime.isRunning()) {
            agentRunStore.markInterrupted();
        }
        currentSessionId = prefs.getString("currentSessionId", "");        if (currentSessionId.isEmpty()) {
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
        recoverMissingAgentReplies();
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);

        buildUi();
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (menuScreen != null && menuScreen.getVisibility() == View.VISIBLE) {
                    closeMenu();
                } else if (chatRecording || chatStopping) {
                    cancelChatVoiceNoteInternal(null, false);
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

            @Override
            public void onSpeechProgress(String text, float charPosition,
                                         int rangeStart, int rangeEnd) {
                if (isFinishing() || isDestroyed()) return;
                if (subtitleCard == null || subtitleCard.getVisibility() != View.VISIBLE) return;
                if (speakingText == null || speakingText.isEmpty()
                        || !speakingText.equals(text)) {
                    return;
                }
                if (subtitleAssistant != null) {
                    subtitleAssistant.setProgress(charPosition, rangeStart, rangeEnd);
                }
                if (subtitleBlock != null) {
                    subtitleBlock.setProgress(charPosition, rangeStart, rangeEnd);
                }
            }

            @Override
            public void onAudioLevel(float level) {
                if (orb != null && voiceMode
                        && orb.getState() == VoiceOrbView.State.SPEAKING) {
                    orb.setLevel(level);
                }
            }
        });
        applySubtitleStyle();
        applyAnimationStyle();
        applyModeUi();
        renderChat();
        if (!providerReady()) {
            setStatus(providerStatusMessage());
        }
        orb.postDelayed(this::maybeOfferAssistantRole, 1200);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 300);
        }

        AgentRuntime.setUiListener(this);
        if (AgentRuntime.isRunning()) {
            busy = true;
            setStatus("Агент работает...");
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
        activityResumed = true;
        if (permissionRequest != null) {
            PermissionNotifications.cancel(this, permissionRequest.id);
        }
        if (!appliedTheme.equals(ThemeManager.current(this))) {
            recreate();
            return;
        }
        if (providerStore != null) providerStore.reload();
        if (tts != null) tts.refresh();
        String subtitleStyle = SubtitlePreferences.get(this);
        if (!subtitleStyle.equals(appliedSubtitleStyle)) {
            applySubtitleStyle();
        }
        String savedSession = prefs.getString("currentSessionId", "");
        if (!savedSession.isEmpty()) currentSessionId = savedSession;
        chatStore.reload();
        agentRunStore.reload();
        ensureCurrentSession();
        recoverMissingAgentReplies();
        if (commandStore != null) commandStore.reload();
        updateCommandHint();
        applyAnimationStyle();
        updateChatSendButton();
        chatRecordWave.post(this::positionChatRecordWave);
        if (!voiceMode) renderChat(true);
        updateAudioRoute();
        if (!busy && !listening && !voiceTurn && (tts == null || !tts.isSpeaking())) {
            setStatus(providerReady() ? "Готов" : providerStatusMessage());
        }
        if (menuScreen != null && menuScreen.getVisibility() == View.VISIBLE) {
            refreshMenu();
        }
        if (voiceMode && prefs.getBoolean("continuousVoice", false)) {
            scheduleAutoListen();
        }
        updateKeepScreenOn();
    }

    @Override
    protected void onPause() {
        super.onPause();
        activityResumed = false;
        updateKeepScreenOn();
        if (permissionRequest != null) {
            PermissionNotifications.show(this, permissionRequest);
        }
        cancelAutoListen();
        cancelBargeIn();
        cancelContinuousTimeout();
        if (chatRecording || chatStopping || chatVoiceInput != null) {
            cancelChatVoiceNoteInternal(null, false);
        }
        // Leaving the screen should not throw away a request that is already
        // being processed. Finish the current utterance and let its result be
        // saved; the foreground agent run can still complete in background.
        if (listening && speechInput != null) {
            speechInput.stop();
        }
    }

    private void recoverMissingAgentReplies() {
        long cutoff = System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L;
        for (AgentRunStore.Run run : agentRunStore.list()) {
            if (run.isSubagent() || !AgentRunStore.STATUS_DONE.equals(run.status)) continue;
            if (run.updatedAt < cutoff) continue;
            if (run.sessionId == null || run.sessionId.isEmpty()) continue;
            if (run.lastText == null || run.lastText.trim().isEmpty()) continue;
            if (chatStore.get(run.sessionId) == null) continue;
            if (chatStore.hasAssistantForRun(run.sessionId, run.id)) continue;
            if (chatStore.hasAssistantNear(run.sessionId,
                    run.lastText.trim(), run.updatedAt)) continue;
            chatStore.insertMessage(run.sessionId, "assistant",
                    run.lastText.trim(), run.id, run.updatedAt);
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
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.setBackground(ThemeManager.background(this));

        buildMainScreen();
        buildMenuScreen();
        root.addView(mainScreen, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(menuScreen, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        menuScreen.setVisibility(View.GONE);

        // The recording wave lives in the root overlay, so its rings can freely
        // extend far outside the input bar while staying centered on the button.
        chatRecordWave = new VoiceWaveRingView(this);
        chatRecordWave.setCoreRadiusDp(42f);
        chatRecordWave.setReach(3.0f);
        FrameLayout.LayoutParams waveLp =
                new FrameLayout.LayoutParams(dp(260), dp(260));
        waveLp.gravity = Gravity.TOP | Gravity.START;
        root.addView(chatRecordWave, waveLp);
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                positionChatRecordWave());
        chatMicContainer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                positionChatRecordWave());
        chatRecordWave.post(this::positionChatRecordWave);
        updateChatSendButton();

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
        mainScreen.setClipChildren(false);
        mainScreen.setClipToPadding(false);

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

        LinearLayout chatArea = new LinearLayout(this);
        chatArea.setOrientation(LinearLayout.VERTICAL);
        chatArea.addView(chatScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        content.addView(chatArea, new FrameLayout.LayoutParams(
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
        subtitleUser.setVisibility(View.GONE);
        configureMarquee(subtitleUser);
        subtitleContent.addView(subtitleUser, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        subtitleAssistant = new SyncedTickerView(this);
        subtitleAssistant.setTextSizeSp(15f);
        subtitleAssistant.setTextColor(ThemeManager.color(this, R.color.text));
        subtitleAssistant.setHighlightColor(ThemeManager.color(this, R.color.primary));
        subtitleAssistant.setFadeColor(ThemeManager.color(this, R.color.surface_high));
        subtitleAssistant.setPadding(0, dp(4), 0, dp(4));
        subtitleContent.addView(subtitleAssistant, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        subtitleBlock = new BlockSubtitleView(this);
        subtitleBlock.setTextSizeSp(15f);
        subtitleBlock.setTextColor(ThemeManager.color(this, R.color.text));
        subtitleBlock.setHighlightColor(ThemeManager.color(this, R.color.primary));
        subtitleBlock.setFadeColor(ThemeManager.color(this, R.color.surface_high));
        subtitleBlock.setPadding(0, dp(4), 0, dp(4));
        subtitleBlock.setVisibility(View.GONE);
        subtitleContent.addView(subtitleBlock, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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
        attachmentBar.setPadding(dp(6), dp(6), dp(6), dp(6));
        attachmentBar.setBackground(roundedBg(ThemeManager.color(this, R.color.surface_high), 18, ThemeManager.color(this, R.color.outline)));
        attachmentBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams attachmentBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        attachmentBarLp.leftMargin = dp(12);
        attachmentBarLp.rightMargin = dp(12);
        attachmentBarLp.topMargin = dp(4);
        mainScreen.addView(attachmentBar, attachmentBarLp);
        HorizontalScrollView attachmentScroll = new HorizontalScrollView(this);
        attachmentScroll.setHorizontalScrollBarEnabled(false);
        attachmentBar.addView(attachmentScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        attachmentChips = new LinearLayout(this);
        attachmentChips.setOrientation(LinearLayout.HORIZONTAL);
        attachmentChips.setGravity(Gravity.CENTER_VERTICAL);
        attachmentScroll.addView(attachmentChips, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        commandSuggestionsScroll = new HorizontalScrollView(this);
        commandSuggestionsScroll.setHorizontalScrollBarEnabled(false);
        commandSuggestionsScroll.setVisibility(View.GONE);
        LinearLayout.LayoutParams suggestionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        suggestionsLp.leftMargin = dp(12);
        suggestionsLp.rightMargin = dp(12);
        suggestionsLp.topMargin = dp(4);
        mainScreen.addView(commandSuggestionsScroll, suggestionsLp);
        commandSuggestions = new LinearLayout(this);
        commandSuggestions.setOrientation(LinearLayout.HORIZONTAL);
        commandSuggestions.setPadding(dp(2), 0, dp(2), 0);
        commandSuggestionsScroll.addView(commandSuggestions, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        inputBar = new LinearLayout(this);
        inputBar.setOrientation(LinearLayout.HORIZONTAL);
        inputBar.setGravity(Gravity.CENTER_VERTICAL);
        inputBar.setClipChildren(false);
        inputBar.setClipToPadding(false);
        inputBar.setPadding(dp(12), dp(8), dp(12), dp(10));

        chatInputShell = new LinearLayout(this);
        chatInputShell.setOrientation(LinearLayout.HORIZONTAL);
        chatInputShell.setGravity(Gravity.CENTER_VERTICAL);
        chatInputShell.setClipChildren(false);
        chatInputShell.setClipToPadding(false);
        chatInputShell.setPadding(dp(4), dp(2), dp(4), dp(2));
        chatInputShell.setBackground(roundedBg(
                ThemeManager.color(this, R.color.surface_high), 26,
                ThemeManager.color(this, R.color.outline)));
        inputBar.addView(chatInputShell, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        chatAttachButton = new ImageButton(this);
        chatAttachButton.setImageResource(R.drawable.ic_menu_attachment);
        chatAttachButton.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        chatAttachButton.setBackgroundColor(0x00000000);
        chatAttachButton.setColorFilter(ThemeManager.color(this, R.color.text));
        chatAttachButton.setPadding(dp(8), dp(8), dp(8), dp(8));
        chatAttachButton.setMinimumWidth(0);
        chatAttachButton.setMinimumHeight(0);
        chatAttachButton.setContentDescription("Прикрепить файл или фото");
        chatAttachButton.setOnClickListener(v -> {
            if (chatRecording || chatStopping) return;
            showAttachMenu();
        });
        chatInputShell.addView(chatAttachButton, new LinearLayout.LayoutParams(dp(44), dp(44)));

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
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateCommandSuggestions(s == null ? "" : s.toString());
                updateChatSendButton();
            }
        });
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        chatInputShell.addView(input, inputLp);

        chatRecordInfo = new LinearLayout(this);
        chatRecordInfo.setOrientation(LinearLayout.HORIZONTAL);
        chatRecordInfo.setGravity(Gravity.CENTER_VERTICAL);
        chatRecordInfo.setPadding(dp(6), 0, dp(4), 0);
        chatRecordInfo.setVisibility(View.GONE);
        chatRecordTimer = new TextView(this);
        chatRecordTimer.setText("0:00");
        chatRecordTimer.setTextSize(15);
        chatRecordTimer.setTypeface(Typeface.DEFAULT_BOLD);
        chatRecordTimer.setTextColor(ThemeManager.color(this, R.color.text));
        chatRecordInfo.addView(chatRecordTimer);
        chatRecordCancelHint = new TextView(this);
        chatRecordCancelHint.setText("← смахните влево · отмена");
        chatRecordCancelHint.setTextSize(11);
        chatRecordCancelHint.setTextColor(ThemeManager.color(this, R.color.text_muted));
        chatRecordCancelHint.setSingleLine(true);
        chatRecordCancelHint.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams cancelHintLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cancelHintLp.leftMargin = dp(10);
        chatRecordInfo.addView(chatRecordCancelHint, cancelHintLp);
        chatInputShell.addView(chatRecordInfo, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        chatMicContainer = new FrameLayout(this);
        chatMicContainer.setClipChildren(false);
        chatMicContainer.setClipToPadding(false);

        chatSendButton = new ImageButton(this);
        chatSendButton.setImageResource(R.drawable.ic_mic_send);
        chatSendButton.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        chatSendButton.setBackground(roundedBg(ThemeManager.color(this, R.color.primary), 22, 0));
        chatSendButton.setColorFilter(ThemeManager.color(this, R.color.on_primary));
        chatSendButton.setPadding(dp(10), dp(10), dp(10), dp(10));
        chatSendButton.setContentDescription("Удерживайте для голосового сообщения");
        chatSendButton.setOnClickListener(v -> sendText());
        chatSendButton.setOnTouchListener((v, event) -> handleChatSendTouch(event));
        FrameLayout.LayoutParams sendLp = new FrameLayout.LayoutParams(dp(44), dp(44));
        sendLp.gravity = Gravity.CENTER;
        chatMicContainer.addView(chatSendButton, sendLp);
        LinearLayout.LayoutParams micContainerLp =
                new LinearLayout.LayoutParams(dp(62), dp(62));
        micContainerLp.leftMargin = dp(2);
        chatInputShell.addView(chatMicContainer, micContainerLp);

        mainScreen.addView(inputBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        updateCommandHint();
        updateChatSendButton();
    }

    private void updateChatSendButton() {
        if (chatSendButton == null || input == null) return;
        String trimmed = input.getText() == null ? "" : input.getText().toString().trim();
        if (chatRecording || chatStopping) {
            chatSendButton.setImageResource(R.drawable.ic_mic_send);
            chatSendButton.setContentDescription(chatStopping
                    ? "Распознаю голосовое сообщение"
                    : "Идёт запись. Отпустите для отправки, смахните влево для отмены");
        } else {
            if (!trimmed.isEmpty()) {
                chatSendButton.setImageResource(R.drawable.ic_send);
                chatSendButton.setContentDescription("Отправить");
            } else {
                chatSendButton.setImageResource(R.drawable.ic_mic_send);
                chatSendButton.setContentDescription("Удерживайте для голосового сообщения");
            }
        }
        chatSendButton.setColorFilter(ThemeManager.color(this, R.color.on_primary));
        if (chatRecordWave != null) {
            // In chat the wave appears only while the record button is held.
            chatRecordWave.setIdleVisible(false);
        }
    }

    private boolean handleChatSendTouch(MotionEvent event) {
        if (voiceMode) return false;
        String text = input.getText() == null ? "" : input.getText().toString().trim();
        if (!text.isEmpty() && !chatRecording && !chatStopping) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                chatVoiceTouchActive = true;
                beginChatVoiceNote(event.getRawX());
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!chatVoiceTouchActive) return false;
                updateChatVoiceSwipe(event.getRawX());
                return true;
            case MotionEvent.ACTION_UP:
                if (!chatVoiceTouchActive) return false;
                chatVoiceTouchActive = false;
                finishChatVoiceGesture(event.getRawX());
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (!chatVoiceTouchActive) return false;
                chatVoiceTouchActive = false;
                cancelChatVoiceNoteInternal(null, false, true);
                return true;
            default:
                return true;
        }
    }

    private void beginChatVoiceNote(float rawX) {
        if (voiceMode || chatRecording || chatStopping) return;
        if (busy || AgentRuntime.isRunning()) {
            toast("Дождитесь ответа");
            return;
        }
        if (!providerReady()) {
            setStatus(providerStatusMessage());
            toast("Настройте провайдера в настройках → Модель, ключ — на вкладке Связь");
            return;
        }
        if (!hasAudioPermissions()) {
            chatVoicePermissionPending = true;
            requestAudioPermissions();
            toast("Разрешите доступ к микрофону и удерживайте кнопку снова");
            return;
        }
        hideKeyboard();
        input.clearFocus();
        chatVoiceDownX = rawX;
        chatCancelArmed = false;
        chatVoiceStartedAt = System.currentTimeMillis();
        chatVoiceMicStarted = false;
        chatRecording = true;
        chatStopping = false;
        final int generation = ++chatVoiceGeneration;
        if (input.getText() != null && input.getText().length() > 0) {
            input.setText("");
        }
        enterChatRecordingUi();
        if (chatVoiceInput != null) {
            chatVoiceInput.destroy();
            chatVoiceInput = null;
        }
        chatVoiceInput = SpeechInput.create(this, new SpeechInput.Listener() {
            @Override
            public void onLoading(String message) {
                if (generation != chatVoiceGeneration) return;
                if (chatRecording && message != null && !message.isEmpty()) {
                    setStatus(message);
                }
            }

            @Override
            public void onReady() {
                if (generation != chatVoiceGeneration) return;
                if (chatRecording) {
                    setStatus("Запись голосового...");
                    if (!chatVoiceMicStarted) {
                        chatVoiceMicStarted = true;
                        VoiceFeedback.micStarted(MainActivity.this);
                    }
                }
            }

            @Override
            public void onBeginningOfSpeech() {
                if (generation != chatVoiceGeneration) return;
                if (chatRecording) setStatus("Слушаю...");
            }

            @Override
            public void onRmsChanged(float level) {
                if (generation == chatVoiceGeneration && chatRecording
                        && chatRecordWave != null) {
                    chatRecordWave.setLevel(level);
                }
            }

            @Override
            public void onPartialResult(String text) {
                // Partial text is used only inside the recognizer; the final
                // transcript is sent as a normal chat message.
            }

            @Override
            public void onEndOfSpeech() {
                if (generation != chatVoiceGeneration) return;
                if (chatRecording) {
                    long elapsed = System.currentTimeMillis() - chatVoiceStartedAt;
                    chatRecording = false;
                    chatStopping = true;
                    enterChatRecognizingUi(elapsed);
                    updateChatSendButton();
                }
            }

            @Override
            public void onResult(String text, long durationMs) {
                if (generation != chatVoiceGeneration) return;
                chatVoiceInput = null;
                chatRecording = false;
                chatStopping = false;
                exitChatRecordingUi();
                String decoded = text == null ? "" : text.trim();
                if (decoded.isEmpty()) {
                    setStatus("Речь не распознана");
                    toast("Речь не распознана");
                    return;
                }
                if (voiceMode) return;
                if (busy || AgentRuntime.isRunning()) {
                    input.setText(decoded);
                    input.setSelection(input.getText().length());
                    updateChatSendButton();
                    setStatus("Текст готов, но сейчас идёт ответ — вставлен в поле ввода");
                    return;
                }
                input.setText(decoded);
                input.setSelection(input.getText().length());
                updateChatSendButton();
                sendText();
            }

            @Override
            public void onError(String message) {
                if (generation != chatVoiceGeneration) return;
                chatVoiceInput = null;
                chatRecording = false;
                chatStopping = false;
                exitChatRecordingUi();
                String error = message == null || message.trim().isEmpty()
                        ? "Речь не распознана" : message;
                setStatus(error);
                toast(error);
            }

            @Override
            public void onCanceled() {
                if (generation != chatVoiceGeneration) return;
                chatVoiceInput = null;
                chatRecording = false;
                chatStopping = false;
                exitChatRecordingUi();
                setStatus("Запись отменена");
            }
        });
        chatVoiceInput.startVoiceNote();
        setStatus("Запись голосового...");
    }

    private void enterChatRecordingUi() {
        if (input != null) input.setVisibility(View.GONE);
        if (chatRecordInfo != null) chatRecordInfo.setVisibility(View.VISIBLE);
        if (chatRecordTimer != null) {
            chatRecordTimer.setText("0:00");
            chatRecordTimer.setTextColor(ThemeManager.color(this, R.color.text));
        }
        if (chatRecordCancelHint != null) {
            chatRecordCancelHint.setText("← смахните влево · отмена");
            chatRecordCancelHint.setTextColor(ThemeManager.color(this, R.color.text_muted));
        }
        if (chatInputShell != null) {
            chatInputShell.setBackground(roundedBg(
                    ThemeManager.color(this, R.color.surface_high), 26,
                    ThemeManager.color(this, R.color.outline)));
        }
        if (chatAttachButton != null) {
            chatAttachButton.setImageResource(R.drawable.ic_record_dot);
            chatAttachButton.setColorFilter(null);
            chatAttachButton.setContentDescription("Идёт запись голосового сообщения");
        }
        if (commandSuggestionsScroll != null) {
            commandSuggestionsScroll.setVisibility(View.GONE);
        }
        if (chatMicContainer != null) {
            chatMicContainer.animate().translationX(0f).setDuration(120L).start();
        }
        positionChatRecordWave();
        if (chatRecordWave != null) {
            chatRecordWave.setAccentColor(ThemeManager.color(this, R.color.primary));
            chatRecordWave.setLevel(0f);
            chatRecordWave.setActive(true);
        }
        if (chatSendButton != null) {
            chatSendButton.setPressed(true);
            // Enlarged beyond the input bar height so the button stays visible
            // around the finger while recording.
            chatSendButton.animate().scaleX(1.78f).scaleY(1.78f)
                    .setDuration(170L).start();
        }
        startChatRecordTimer();
        updateChatSendButton();
    }

    private void enterChatRecognizingUi(long elapsedMs) {
        stopChatRecordTimer();
        if (chatMicContainer != null) {
            chatMicContainer.animate().translationX(0f).setDuration(120L).start();
        }
        positionChatRecordWave();
        if (chatRecordWave != null) {
            chatRecordWave.setActive(false);
            chatRecordWave.setAccentColor(ThemeManager.color(this, R.color.primary));
        }
        if (chatSendButton != null) {
            chatSendButton.setPressed(false);
            chatSendButton.animate().scaleX(1f).scaleY(1f)
                    .setDuration(140L).start();
        }
        if (chatRecordTimer != null) {
            chatRecordTimer.setText(formatRecordDuration(elapsedMs));
            chatRecordTimer.setTextColor(ThemeManager.color(this, R.color.text));
        }
        if (chatRecordCancelHint != null) {
            chatRecordCancelHint.setText("Распознаю…");
            chatRecordCancelHint.setTextColor(ThemeManager.color(this, R.color.primary));
        }
        if (chatInputShell != null) {
            chatInputShell.setBackground(roundedBg(
                    ThemeManager.color(this, R.color.surface_high), 26,
                    ThemeManager.color(this, R.color.outline)));
        }
        if (chatMicContainer != null) chatMicContainer.setTranslationX(0f);
        updateChatSendButton();
        setStatus("Распознаю...");
    }

    private void exitChatRecordingUi() {
        stopChatRecordTimer();
        if (chatInputShell != null) {
            chatInputShell.setBackground(roundedBg(
                    ThemeManager.color(this, R.color.surface_high), 26,
                    ThemeManager.color(this, R.color.outline)));
        }
        if (chatAttachButton != null) {
            chatAttachButton.setImageResource(R.drawable.ic_menu_attachment);
            chatAttachButton.setColorFilter(ThemeManager.color(this, R.color.text));
            chatAttachButton.setContentDescription("Прикрепить файл или фото");
        }
        if (chatRecordInfo != null) chatRecordInfo.setVisibility(View.GONE);
        if (input != null) input.setVisibility(View.VISIBLE);
        if (chatRecordWave != null) {
            chatRecordWave.setActive(false);
            chatRecordWave.setLevel(0f);
            chatRecordWave.setAccentColor(ThemeManager.color(this, R.color.primary));
        }
        if (chatMicContainer != null) {
            chatMicContainer.animate().translationX(0f).setDuration(120L).start();
            chatMicContainer.setTranslationX(0f);
        }
        positionChatRecordWave();
        if (chatSendButton != null) {
            chatSendButton.setPressed(false);
            chatSendButton.animate().scaleX(1f).scaleY(1f)
                    .setDuration(140L).start();
        }
        chatCancelArmed = false;
        chatVoiceMicStarted = false;
        updateChatSendButton();
    }

    private void positionChatRecordWave() {
        if (root == null || chatRecordWave == null || chatMicContainer == null) return;
        if (chatRecordWave.getWidth() <= 0 || chatMicContainer.getWidth() <= 0) return;
        int[] micLoc = new int[2];
        int[] rootLoc = new int[2];
        chatMicContainer.getLocationInWindow(micLoc);
        root.getLocationInWindow(rootLoc);
        float centerX = micLoc[0] - rootLoc[0] + chatMicContainer.getWidth() / 2f;
        float centerY = micLoc[1] - rootLoc[1] + chatMicContainer.getHeight() / 2f;
        chatRecordWave.setX(centerX - chatRecordWave.getWidth() / 2f);
        chatRecordWave.setY(centerY - chatRecordWave.getHeight() / 2f);
    }

    private void startChatRecordTimer() {
        stopChatRecordTimer();
        chatRecordTimerRunnable = new Runnable() {
            @Override
            public void run() {
                if (!chatRecording) return;
                if (chatRecordTimer != null) {
                    chatRecordTimer.setText(formatRecordDuration(
                            System.currentTimeMillis() - chatVoiceStartedAt));
                }
                mainHandler.postDelayed(this, 200L);
            }
        };
        mainHandler.post(chatRecordTimerRunnable);
    }

    private void stopChatRecordTimer() {
        if (chatRecordTimerRunnable != null) {
            mainHandler.removeCallbacks(chatRecordTimerRunnable);
            chatRecordTimerRunnable = null;
        }
    }

    private String formatRecordDuration(long milliseconds) {
        long seconds = Math.max(0L, milliseconds) / 1000L;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60L, seconds % 60L);
    }

    private void updateChatVoiceSwipe(float rawX) {
        if (!chatRecording || chatStopping) return;
        float threshold = dp(84);
        float dx = rawX - chatVoiceDownX;
        float shift = Math.max(-threshold * 1.02f, Math.min(0f, dx * 0.85f));
        if (chatMicContainer != null) chatMicContainer.setTranslationX(shift);
        positionChatRecordWave();
        boolean armed = dx <= -threshold;
        if (armed == chatCancelArmed) return;
        chatCancelArmed = armed;
        if (armed) {
            if (chatSendButton != null) {
                chatSendButton.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }
            if (chatRecordWave != null) {
                chatRecordWave.setAccentColor(ThemeManager.color(this, R.color.error));
            }
            if (chatRecordCancelHint != null) {
                chatRecordCancelHint.setText("Отпустите — отмена");
                chatRecordCancelHint.setTextColor(ThemeManager.color(this, R.color.error));
            }
            if (chatRecordTimer != null) {
                chatRecordTimer.setTextColor(ThemeManager.color(this, R.color.error));
            }
            if (chatInputShell != null) {
                chatInputShell.setBackground(roundedBg(
                        ThemeManager.color(this, R.color.surface_high), 26,
                        ThemeManager.color(this, R.color.error)));
            }
        } else {
            if (chatRecordWave != null) {
                chatRecordWave.setAccentColor(ThemeManager.color(this, R.color.primary));
            }
            if (chatRecordCancelHint != null) {
                chatRecordCancelHint.setText("← смахните влево · отмена");
                chatRecordCancelHint.setTextColor(ThemeManager.color(this, R.color.text_muted));
            }
            if (chatRecordTimer != null) {
                chatRecordTimer.setTextColor(ThemeManager.color(this, R.color.text));
            }
            if (chatInputShell != null) {
                chatInputShell.setBackground(roundedBg(
                        ThemeManager.color(this, R.color.surface_high), 26,
                        ThemeManager.color(this, R.color.outline)));
            }
        }
    }

    private void finishChatVoiceGesture(float rawX) {
        updateChatVoiceSwipe(rawX);
        if (chatCancelArmed) {
            cancelChatVoiceNoteInternal("Запись отменена", true, true);
            return;
        }
        if (!chatRecording) {
            if (chatMicContainer != null) {
                chatMicContainer.animate().translationX(0f).setDuration(120L).start();
            }
            return;
        }
        long elapsed = System.currentTimeMillis() - chatVoiceStartedAt;
        if (elapsed < 250L) {
            cancelChatVoiceNoteInternal("Удерживайте кнопку для записи", false, false);
            toast("Удерживайте кнопку для записи");
            return;
        }
        chatRecording = false;
        chatStopping = true;
        enterChatRecognizingUi(elapsed);
        if (chatVoiceInput != null) chatVoiceInput.stop();
    }

    private void cancelChatVoiceNoteInternal(String statusMessage, boolean showToast) {
        cancelChatVoiceNoteInternal(statusMessage, showToast, false);
    }

    private void cancelChatVoiceNoteInternal(String statusMessage, boolean showToast,
                                             boolean cancelFeedback) {
        chatVoiceGeneration++;
        SpeechInput inputToCancel = chatVoiceInput;
        chatVoiceInput = null;
        if (inputToCancel != null) {
            inputToCancel.cancel();
            inputToCancel.destroy();
        }
        chatVoiceMicStarted = false;
        chatRecording = false;
        chatStopping = false;
        chatVoiceTouchActive = false;
        exitChatRecordingUi();
        if (cancelFeedback) {
            VoiceFeedback.micCanceled(this);
        }
        if (statusMessage != null) {
            setStatus(statusMessage);
            if (showToast) toast(statusMessage);
        }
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

        agentModeButton = primaryButton("", R.drawable.ic_chat);
        agentModeButton.setBackgroundTintList(ColorStateList.valueOf(
                ThemeManager.color(this, R.color.surface_high)));
        agentModeButton.setTextColor(ThemeManager.color(this, R.color.text));
        agentModeButton.setIconTint(ColorStateList.valueOf(
                ThemeManager.color(this, R.color.text)));
        agentModeButton.setStrokeColor(ColorStateList.valueOf(
                ThemeManager.color(this, R.color.outline)));
        agentModeButton.setStrokeWidth(dp(1));
        agentModeButton.setOnClickListener(v -> showAgentModeDialog());
        menuScreen.addView(agentModeButton);

        agentProfileButton = primaryButton("", R.drawable.ic_settings);
        agentProfileButton.setBackgroundTintList(ColorStateList.valueOf(
                ThemeManager.color(this, R.color.surface_high)));
        agentProfileButton.setTextColor(ThemeManager.color(this, R.color.text));
        agentProfileButton.setIconTint(ColorStateList.valueOf(
                ThemeManager.color(this, R.color.text)));
        agentProfileButton.setStrokeColor(ColorStateList.valueOf(
                ThemeManager.color(this, R.color.outline)));
        agentProfileButton.setStrokeWidth(dp(1));
        agentProfileButton.setOnClickListener(v -> showAgentProfileDialog());
        menuScreen.addView(agentProfileButton);
        updateAgentModeButton();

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
        updateAgentModeButton();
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

    private String agentModeName() {
        String value = prefs.getString("agentModeName", "");
        if (!value.isEmpty()) return value;
        String migrated = prefs.getBoolean("agentMode", true)
                ? AgentRunStore.MODE_AGENT : AgentRunStore.MODE_CHAT;
        prefs.edit().putString("agentModeName", migrated).apply();
        return migrated;
    }

    private void updateCommandHint() {
        if (input == null) return;
        boolean hasCommands = commandStore != null && !commandStore.list().isEmpty();
        input.setHint(hasCommands
                ? "Напишите \"/\" для вызова команд"
                : "Сообщение");
        if (voiceMode && commandSuggestionsScroll != null) {
            commandSuggestionsScroll.setVisibility(View.GONE);
        }
    }

    private void updateCommandSuggestions(String text) {
        if (commandSuggestionsScroll == null || commandSuggestions == null) return;
        if (voiceMode || commandStore == null) {
            commandSuggestionsScroll.setVisibility(View.GONE);
            return;
        }
        String raw = text == null ? "" : text;
        String value = raw.trim();
        if (!raw.startsWith("/") || raw.contains(" ")) {
            commandSuggestionsScroll.setVisibility(View.GONE);
            return;
        }
        String prefix = value.substring(1).toLowerCase(Locale.ROOT);
        List<PromptCommandStore.Command> matches = new ArrayList<>();
        if ("compact".startsWith(prefix)) {
            PromptCommandStore.Command builtIn = new PromptCommandStore.Command();
            builtIn.name = "compact";
            builtIn.description = "Сжать старую часть диалога";
            matches.add(builtIn);
        }
        for (PromptCommandStore.Command command : commandStore.list()) {
            if ("compact".equalsIgnoreCase(command.name)) continue;
            if (command.name.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                matches.add(command);
            }
        }
        if (matches.isEmpty()) {
            commandSuggestionsScroll.setVisibility(View.GONE);
            return;
        }
        commandSuggestions.removeAllViews();
        for (PromptCommandStore.Command command : matches) {
            LinearLayout chip = new LinearLayout(this);
            chip.setOrientation(LinearLayout.VERTICAL);
            chip.setPadding(dp(12), dp(7), dp(12), dp(8));
            chip.setBackground(roundedBg(ThemeManager.color(this, R.color.surface_high),
                    16, ThemeManager.color(this, R.color.outline)));
            TextView chipName = new TextView(this);
            chipName.setText("/" + command.name);
            chipName.setTextSize(13);
            chipName.setTextColor(ThemeManager.color(this, R.color.primary));
            chipName.setTypeface(Typeface.DEFAULT_BOLD);
            chipName.setMaxWidth(dp(240));
            chip.addView(chipName);
            if (command.description != null && !command.description.isEmpty()) {
                TextView chipDescription = new TextView(this);
                chipDescription.setText(command.description);
                chipDescription.setTextSize(11);
                chipDescription.setTextColor(ThemeManager.color(this, R.color.text_muted));
                chipDescription.setMaxLines(2);
                chipDescription.setMaxWidth(dp(240));
                chipDescription.setPadding(0, dp(2), 0, 0);
                chip.addView(chipDescription);
            }
            chip.setOnClickListener(v -> {
                input.setText("/" + command.name + " ");
                input.setSelection(input.getText() == null
                        ? 0 : input.getText().length());
                input.requestFocus();
                updateCommandSuggestions(input.getText().toString());
                showKeyboard(input);
            });
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chipLp.rightMargin = dp(6);
            commandSuggestions.addView(chip, chipLp);
        }
        commandSuggestionsScroll.setVisibility(View.VISIBLE);
    }

    private void showAgentModeDialog() {
        String current = agentModeName();
        String[] labels = {
                (AgentRunStore.MODE_CHAT.equals(current) ? "✓ " : "   ")
                        + "Чат · без агентного плана",
                (AgentRunStore.MODE_PLAN.equals(current) ? "✓ " : "   ")
                        + "План · только чтение и анализ",
                (AgentRunStore.MODE_AGENT.equals(current) ? "✓ " : "   ")
                        + "Агент · выполнение с подтверждениями"
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle("Режим работы")
                .setItems(labels, (dialog, which) -> {
                    String value = which == 0 ? AgentRunStore.MODE_CHAT
                            : which == 1 ? AgentRunStore.MODE_PLAN
                            : AgentRunStore.MODE_AGENT;
                    prefs.edit().putString("agentModeName", value).apply();
                    updateAgentModeButton();
                    setStatus(modeLabel(value) + " включён");
                    renderChat(true);
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void showAgentProfileDialog() {
        String current = agentProfileId();
        String[] labels = {
                (AgentProfileStore.ASSISTANT.equals(current) ? "✓ " : "   ")
                        + "Ассистент · безопасные инструменты",
                (AgentProfileStore.EXECUTOR.equals(current) ? "✓ " : "   ")
                        + "Исполнитель · все инструменты"
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle("Профиль агента")
                .setItems(labels, (dialog, which) -> {
                    String value = which == 0
                            ? AgentProfileStore.ASSISTANT : AgentProfileStore.EXECUTOR;
                    prefs.edit().putString("agentProfileId", value).apply();
                    updateAgentProfileButton();
                    setStatus("Профиль: " + AgentProfileStore.get(this, value).name);
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private String agentProfileId() {
        String value = prefs.getString("agentProfileId", AgentProfileStore.EXECUTOR);
        if (AgentProfileStore.ASSISTANT.equals(value)
                || AgentProfileStore.EXECUTOR.equals(value)) {
            return value;
        }
        return AgentProfileStore.EXECUTOR;
    }

    private void updateAgentProfileButton() {
        if (agentProfileButton == null) return;
        boolean agent = AgentRunStore.MODE_AGENT.equals(agentModeName());
        agentProfileButton.setVisibility(agent ? View.VISIBLE : View.GONE);
        if (!agent) return;
        AgentProfile profile = AgentProfileStore.get(this, agentProfileId());
        agentProfileButton.setText("Профиль: " + profile.name + " · " + profile.description);
    }

    private String modeLabel(String mode) {
        if (AgentRunStore.MODE_PLAN.equals(mode)) return "Режим плана";
        if (AgentRunStore.MODE_AGENT.equals(mode)) return "Режим агента";
        return "Режим чата";
    }

    private void updateAgentModeButton() {
        if (agentModeButton == null) return;
        String mode = agentModeName();
        if (AgentRunStore.MODE_PLAN.equals(mode)) {
            agentModeButton.setText("Режим: План · только чтение и анализ");
        } else if (AgentRunStore.MODE_AGENT.equals(mode)) {
            agentModeButton.setText("Режим: Агент · план и выполнение");
        } else {
            agentModeButton.setText("Режим: Чат · без агентного плана");
        }
        updateAgentProfileButton();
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
        if (voice && (chatRecording || chatStopping || chatVoiceInput != null)) {
            cancelChatVoiceNoteInternal(null, false);
        }
        if (!voice) {
            cancelAutoListen();
            cancelBargeIn();
            cancelContinuousTimeout();
            // Switching to text must not cancel an answer that is already
            // being generated. Only finish an utterance that is still being
            // recorded; its result will be processed in the text view.
            if (listening && speechInput != null) {
                speechInput.stop();
                setStatus("Завершаю...");
            }
        } else {
            cancelAutoListen();
        }
        voiceMode = voice;
        prefs.edit().putBoolean("voiceMode", voice).apply();
        applyModeUi();
        updateKeepScreenOn();
        if (voice) showLastExchangeSubtitles();
    }

    private void applyModeUi() {
        if (chatScroll == null) return;
        chatScroll.setVisibility(voiceMode ? View.GONE : View.VISIBLE);
        voiceView.setVisibility(voiceMode ? View.VISIBLE : View.GONE);
        inputBar.setVisibility(voiceMode ? View.GONE : View.VISIBLE);
        if (attachmentBar != null) {
            attachmentBar.setVisibility(
                    voiceMode || pendingAttachments.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (modeButton != null) {
            modeButton.setText(voiceMode ? "Чат" : "Голос");
            modeButton.setIconResource(voiceMode ? R.drawable.ic_chat : R.drawable.ic_mic);
        }
        updateCommandHint();
        if (voiceMode && commandSuggestionsScroll != null) {
            commandSuggestionsScroll.setVisibility(View.GONE);
        }
        if (voiceMode) {
            hideKeyboard();
            if (busy) {
                setOrb(VoiceOrbView.State.THINKING, "Обрабатываю...");
            } else if (listening) {
                setOrb(VoiceOrbView.State.LISTENING, "Слушаю...");
            } else if (tts != null && tts.isSpeaking()) {
                setOrb(VoiceOrbView.State.SPEAKING, "Отвечаю...");
            } else {
                setOrbIdle();
            }
            if (prefs.getBoolean("continuousVoice", false)) {
                scheduleAutoListen();
            }
        } else {
            if (tts != null) tts.stop();
            hideSubtitles();
            renderChat();
            hideKeyboard();
        }
        updateChatSendButton();
        updateAudioRoute();
        updateKeepScreenOn();
    }

    private void renderChat() {
        renderChat(false);
    }

    private void renderChat(boolean preserveScroll) {
        if (chatContainer == null) return;
        int previousScroll = chatScroll.getScrollY();
        boolean wasNearBottom = isNearBottom();
        chatContainer.removeAllViews();
        liveHolder = null;
        liveBubble = null;
        liveText = "";
        activeAgentHolder = null;
        activeAgentRunId = "";
        ChatStore.Session session = currentSession();
        int interruptedPrompts = AppDatabase.get(this).interruptedPromptCount();
        if (interruptedPrompts > 0) {
            MaterialCardView banner = new MaterialCardView(this);
            banner.setCardBackgroundColor(ThemeManager.color(this, R.color.surface_high));
            banner.setRadius(dp(16));
            banner.setStrokeColor(ThemeManager.color(this, R.color.outline));
            banner.setStrokeWidth(dp(1));
            banner.setCardElevation(0);
            LinearLayout bannerContent = new LinearLayout(this);
            bannerContent.setOrientation(LinearLayout.VERTICAL);
            bannerContent.setPadding(dp(14), dp(10), dp(14), dp(10));
            TextView bannerText = new TextView(this);
            bannerText.setText("Есть прерванные подтверждения или вопросы: "
                    + interruptedPrompts + ". Продолжите задачу, чтобы ответить заново.");
            bannerText.setTextSize(12);
            bannerText.setTextColor(ThemeManager.color(this, R.color.text));
            bannerContent.addView(bannerText);
            MaterialButton dismiss = smallButton("Скрыть", 0);
            LinearLayout.LayoutParams dismissLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dismissLp.topMargin = dp(6);
            dismiss.setOnClickListener(v -> {
                AppDatabase.get(this).dismissInterruptedPrompts();
                renderChat(true);
            });
            bannerContent.addView(dismiss, dismissLp);
            banner.addView(bannerContent, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bannerLp.bottomMargin = dp(8);
            chatContainer.addView(banner, bannerLp);
        }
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
            boolean showAgentDetails = ChatDisplayPreferences.showAgentDetails(this);
            java.util.Set<String> renderedRuns = new LinkedHashSet<>();
            for (ChatStore.Message message : session.messages) {
                boolean assistant = "assistant".equals(message.role);
                AgentRunStore.Run linked = null;
                if (showAgentDetails && assistant
                        && message.agentRunId != null && !message.agentRunId.isEmpty()
                        && agentRunStore != null) {
                    AgentRunStore.Run candidate = agentRunStore.get(message.agentRunId);
                    if (candidate != null && isAgentRun(candidate)) {
                        linked = candidate;
                    }
                }
                if (linked != null) {
                    renderedRuns.add(linked.id);
                    LinearLayout group = new LinearLayout(this);
                    group.setOrientation(LinearLayout.VERTICAL);
                    LinearLayout runHolder = buildAgentRunCard(linked);
                    if (runHolder != null) {
                        LinearLayout.LayoutParams runLp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                        runLp.bottomMargin = dp(4);
                        group.addView(runHolder, runLp);
                    }
                    View bubbleRow = buildBubbleRow(message.role, message.content,
                            message.attachments);
                    if (bubbleRow != null) {
                        group.addView(bubbleRow, new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT));
                    }
                    if (group.getChildCount() > 0) {
                        LinearLayout.LayoutParams groupLp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                        groupLp.topMargin = dp(10);
                        chatContainer.addView(group, groupLp);
                    }
                } else {
                    addBubble(message.role, message.content, message.attachments);
                }
            }
            AgentRunStore.Run latest = showAgentDetails && agentRunStore != null
                    ? agentRunStore.latestForSession(currentSessionId) : null;
            if (latest != null && !renderedRuns.contains(latest.id)
                    && latest.isActive() && isAgentRun(latest)) {
                activeAgentHolder = addAgentRunCard(chatContainer, latest);
                activeAgentRunId = latest.id;
            } else if (latest != null && !renderedRuns.contains(latest.id)
                    && AgentRunStore.STATUS_INTERRUPTED.equals(latest.status)
                    && isAgentRun(latest)) {
                addAgentRunCard(chatContainer, latest);
            }
        }
        if (preserveScroll && !wasNearBottom) {
            chatScroll.post(() -> chatScroll.scrollTo(0, previousScroll));
        } else {
            chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private boolean isNearBottom() {
        if (chatScroll == null || chatScroll.getChildCount() == 0) return true;
        int childHeight = chatScroll.getChildAt(0).getHeight();
        int distance = childHeight - (chatScroll.getScrollY() + chatScroll.getHeight());
        return distance <= dp(80);
    }

    private LinearLayout buildAgentRunCard(AgentRunStore.Run run) {
        if (run == null) return null;
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        fillAgentRunCard(holder, run);
        return holder;
    }

    private LinearLayout addAgentRunCard(LinearLayout parent, AgentRunStore.Run run) {
        LinearLayout holder = buildAgentRunCard(run);
        if (holder == null) return null;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(2);
        parent.addView(holder, lp);
        return holder;
    }

    private void fillAgentRunCard(LinearLayout holder, AgentRunStore.Run run) {
        if (holder == null || run == null) return;
        holder.removeAllViews();
        boolean expanded = expandedAgentRuns.contains(run.id);
        boolean active = run.isActive();

        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(ThemeManager.color(this, R.color.surface));
        card.setRadius(dp(16));
        card.setStrokeWidth(dp(1));
        card.setStrokeColor(ThemeManager.color(this,
                active ? R.color.primary : R.color.outline));
        card.setCardElevation(0);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(9), dp(14), dp(8));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        if (active) {
            ProgressBar progress = new ProgressBar(this);
            progress.setIndeterminate(true);
            progress.setIndeterminateTintList(ColorStateList.valueOf(
                    ThemeManager.color(this, R.color.primary)));
            LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(dp(16), dp(16));
            progressLp.rightMargin = dp(7);
            header.addView(progress, progressLp);
        }
        TextView title = new TextView(this);
        title.setText((AgentRunStore.MODE_PLAN.equals(run.mode) ? "План · " : "Агент · ")
                + agentStatusLabel(run.status));
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ThemeManager.color(this, R.color.text));
        header.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView meta = new TextView(this);
        StringBuilder metaText = new StringBuilder();
        if (run.steps > 0) metaText.append(run.steps).append(" шаг.");
        if (run.costUsd > 0) metaText.append(" · ≈ ").append(formatCost(run.costUsd));
        metaText.append(expanded ? "  ▾" : "  ▸");
        meta.setText(metaText.toString());
        meta.setTextSize(11);
        meta.setTextColor(ThemeManager.color(this, R.color.text_muted));
        header.addView(meta);
        header.setPadding(0, 0, 0, dp(1));
        header.setOnClickListener(v -> toggleAgentRun(run.id));
        content.addView(header);

        if (!expanded) {
            // Compact default: one line with the current (or last) action.
            TextView action = new TextView(this);
            action.setText(currentAgentAction(run));
            action.setTextSize(11);
            action.setSingleLine(true);
            action.setEllipsize(android.text.TextUtils.TruncateAt.END);
            action.setTextColor(ThemeManager.color(this, R.color.text_muted));
            action.setPadding(0, dp(3), 0, dp(1));
            action.setOnClickListener(v -> toggleAgentRun(run.id));
            content.addView(action);
        } else {
            if (agentRunStore != null) {
                List<AgentRunStore.Run> helpers = agentRunStore.childrenOf(run.id);
                if (!helpers.isEmpty()) {
                    TextView helpersTitle = new TextView(this);
                    helpersTitle.setText("Помощники");
                    helpersTitle.setTextSize(12);
                    helpersTitle.setTypeface(Typeface.DEFAULT_BOLD);
                    helpersTitle.setTextColor(ThemeManager.color(this, R.color.primary));
                    helpersTitle.setPadding(0, dp(6), 0, dp(1));
                    content.addView(helpersTitle);
                    int limit = Math.min(10, helpers.size());
                    for (int i = 0; i < limit; i++) {
                        AgentRunStore.Run child = helpers.get(i);
                        LinearLayout helperRow = new LinearLayout(this);
                        helperRow.setOrientation(LinearLayout.HORIZONTAL);
                        helperRow.setGravity(Gravity.CENTER_VERTICAL);
                        TextView item = new TextView(this);
                        String goal = child.goal == null ? "" : child.goal;
                        if (goal.length() > 120) goal = goal.substring(0, 120) + "…";
                        item.setText("↳ " + (child.mode == null ? "explore" : child.mode)
                                + " · " + agentStatusLabel(child.status)
                                + (child.costUsd > 0 ? " · ≈ " + formatCost(child.costUsd) : "")
                                + (goal.isEmpty() ? "" : " · " + goal));
                        item.setTextSize(11);
                        item.setTextColor(ThemeManager.color(this, child.isActive()
                                ? R.color.primary : R.color.text_muted));
                        item.setMaxLines(2);
                        item.setPadding(0, dp(1), 0, dp(1));
                        helperRow.addView(item, new LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                        if (!child.isActive()
                                && AgentRunStore.STATUS_INTERRUPTED.equals(child.status)
                                && child.resumable) {
                            MaterialButton resumeChild = smallButton("Продолжить", 0);
                            resumeChild.setOnClickListener(v -> resumeAgentRun(child));
                            helperRow.addView(resumeChild);
                        }
                        content.addView(helperRow);
                    }
                    if (helpers.size() > limit) {
                        TextView more = new TextView(this);
                        more.setText("Ещё помощников: " + (helpers.size() - limit));
                        more.setTextSize(10);
                        more.setTextColor(ThemeManager.color(this, R.color.text_muted));
                        content.addView(more);
                    }
                }
            }

            if (!run.goal.isEmpty()) {
                TextView goal = new TextView(this);
                goal.setText("Цель: " + run.goal);
                goal.setTextSize(12);
                goal.setTextColor(ThemeManager.color(this, R.color.text_muted));
                goal.setMaxLines(4);
                goal.setPadding(0, dp(4), 0, 0);
                content.addView(goal);
            }
            if (!run.plan.isEmpty()) {
                TextView planTitle = new TextView(this);
                planTitle.setText("План");
                planTitle.setTextSize(12);
                planTitle.setTypeface(Typeface.DEFAULT_BOLD);
                planTitle.setTextColor(ThemeManager.color(this, R.color.primary));
                planTitle.setPadding(0, dp(8), 0, dp(2));
                content.addView(planTitle);
                for (int i = 0; i < run.plan.size(); i++) {
                    TextView item = new TextView(this);
                    item.setText((AgentRunStore.STATUS_DONE.equals(run.status) ? "✓ " : "• ")
                            + run.plan.get(i));
                    item.setTextSize(12);
                    item.setTextColor(ThemeManager.color(this, R.color.text_muted));
                    item.setPadding(dp(2), dp(1), 0, dp(1));
                    content.addView(item);
                }
            }
            if (run.totalTokens > 0 || run.costUsd > 0) {
                TextView usage = new TextView(this);
                StringBuilder usageText = new StringBuilder();
                if (run.totalTokens > 0) {
                    usageText.append("Токены: ").append(run.totalTokens)
                            .append(" (prompt ").append(run.promptTokens)
                            .append(" · completion ").append(run.completionTokens).append(")");
                }
                if (run.costUsd > 0) {
                    if (usageText.length() > 0) usageText.append(" · ");
                    usageText.append("≈ ").append(formatCost(run.costUsd));
                }
                usage.setText(usageText.toString());
                usage.setTextSize(11);
                usage.setTextColor(ThemeManager.color(this, R.color.text_muted));
                usage.setPadding(0, dp(5), 0, 0);
                content.addView(usage);
            }

            TextView actionsTitle = new TextView(this);
            actionsTitle.setText("Действия");
            actionsTitle.setTextSize(12);
            actionsTitle.setTypeface(Typeface.DEFAULT_BOLD);
            actionsTitle.setTextColor(ThemeManager.color(this, R.color.primary));
            actionsTitle.setPadding(0, dp(8), 0, dp(2));
            content.addView(actionsTitle);

            int start = Math.max(0, run.events.size() - 40);
            if (start > 0) {
                TextView note = new TextView(this);
                note.setText("Показаны последние 40 действий.");
                note.setTextSize(10);
                note.setTextColor(ThemeManager.color(this, R.color.text_muted));
                note.setPadding(0, 0, 0, dp(2));
                content.addView(note);
            }
            int shown = 0;
            for (int i = start; i < run.events.size(); i++) {
                AgentRunStore.Event event = run.events.get(i);
                if ("plan".equals(event.type) || "assistant".equals(event.type)) continue;
                addAgentEventLine(content, event, 4, true);
                shown++;
            }
            if (shown == 0) {
                TextView empty = new TextView(this);
                empty.setText("Пока нет действий.");
                empty.setTextSize(11);
                empty.setTextColor(ThemeManager.color(this, R.color.text_muted));
                empty.setPadding(0, dp(2), 0, 0);
                content.addView(empty);
            }

            if (agentRunStore != null) {
                List<AgentRunStore.ToolCall> calls = agentRunStore.toolCalls(run.id);
                if (!calls.isEmpty()) {
                    TextView toolsTitle = new TextView(this);
                    toolsTitle.setText("Инструменты");
                    toolsTitle.setTextSize(12);
                    toolsTitle.setTypeface(Typeface.DEFAULT_BOLD);
                    toolsTitle.setTextColor(ThemeManager.color(this, R.color.primary));
                    toolsTitle.setPadding(0, dp(8), 0, dp(2));
                    content.addView(toolsTitle);
                    int from = Math.max(0, calls.size() - 12);
                    for (int i = from; i < calls.size(); i++) {
                        AgentRunStore.ToolCall call = calls.get(i);
                        TextView item = new TextView(this);
                        StringBuilder line = new StringBuilder("• ").append(call.name)
                                .append(" · ").append(toolStatusLabel(call.status));
                        if (call.finishedAt > call.startedAt && call.startedAt > 0) {
                            line.append(" · ")
                                    .append(String.format(Locale.getDefault(), "%.1f с",
                                            (call.finishedAt - call.startedAt) / 1000.0));
                        }
                        item.setText(line.toString());
                        item.setTextSize(11);
                        item.setTextColor(ThemeManager.color(this,
                                "ok".equals(call.status) ? R.color.text_muted : R.color.error));
                        item.setPadding(0, dp(1), 0, dp(1));
                        content.addView(item);
                    }
                }
            }

            if (!run.artifacts.isEmpty()) {
                TextView filesTitle = new TextView(this);
                filesTitle.setText("Файлы");
                filesTitle.setTextSize(12);
                filesTitle.setTypeface(Typeface.DEFAULT_BOLD);
                filesTitle.setTextColor(ThemeManager.color(this, R.color.primary));
                filesTitle.setPadding(0, dp(8), 0, dp(1));
                content.addView(filesTitle);
                for (int i = run.artifacts.size() - 1; i >= 0; i--) {
                    AgentRunStore.Artifact artifact = run.artifacts.get(i);
                    TextView item = new TextView(this);
                    item.setText("📄 " + (artifact.action.isEmpty() ? "файл" : artifact.action)
                            + ": " + artifact.name);
                    item.setTextSize(11);
                    item.setTextColor(ThemeManager.color(this, R.color.primary));
                    item.setMaxLines(2);
                    item.setPadding(0, dp(2), 0, dp(2));
                    item.setOnClickListener(v -> openArtifact(artifact.uri, artifact.name));
                    content.addView(item);
                }
            }

            TextView toggle = new TextView(this);
            toggle.setText("Свернуть");
            toggle.setTextSize(12);
            toggle.setTypeface(Typeface.DEFAULT_BOLD);
            toggle.setTextColor(ThemeManager.color(this, R.color.primary));
            toggle.setPadding(0, dp(7), 0, 0);
            toggle.setOnClickListener(v -> toggleAgentRun(run.id));
            content.addView(toggle);

            if (active) {
                MaterialButton stop = smallButton("Остановить агента", R.drawable.ic_close);
                LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                stopLp.topMargin = dp(7);
                stop.setOnClickListener(v -> {
                    agentCancelFlag.set(true);
                    AgentRuntime.cancel();
                    agentRunStore.addEvent(run, "status", "Останавливаю…");
                    stop.setEnabled(false);
                    stop.setText("Останавливаю…");
                    setStatus("Останавливаю агента...");
                    refreshAgentRunUi(run);
                });
                content.addView(stop, stopLp);
            } else if (!run.goal.isEmpty()
                    && AgentRunStore.STATUS_INTERRUPTED.equals(run.status)
                    && run.resumable) {
                MaterialButton resume = smallButton("Продолжить", 0);
                LinearLayout.LayoutParams resumeLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                resumeLp.topMargin = dp(7);
                resume.setOnClickListener(v -> resumeAgentRun(run));
                content.addView(resume, resumeLp);
            } else if (!run.goal.isEmpty()
                    && (AgentRunStore.STATUS_INTERRUPTED.equals(run.status)
                    || AgentRunStore.STATUS_FAILED.equals(run.status)
                    || AgentRunStore.STATUS_CANCELLED.equals(run.status))) {
                MaterialButton retry = smallButton("Повторить", 0);
                LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                retryLp.topMargin = dp(7);
                retry.setOnClickListener(v -> retryAgentRun(run));
                content.addView(retry, retryLp);
            }
        }

        card.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        holder.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private String currentAgentAction(AgentRunStore.Run run) {
        if (run == null) return "";
        for (int i = run.events.size() - 1; i >= 0; i--) {
            AgentRunStore.Event event = run.events.get(i);
            if (event == null) continue;
            String type = event.type == null ? "" : event.type;
            if ("plan".equals(type) || "assistant".equals(type)
                    || "limits".equals(type) || "context".equals(type)) {
                continue;
            }
            String text = event.text == null ? "" : event.text.trim()
                    .replace('\n', ' ').replaceAll("\\s+", " ");
            if (text.isEmpty()) continue;
            if (text.length() > 220) text = text.substring(0, 220) + "…";
            return agentEventIcon(type) + text;
        }
        if (AgentRunStore.STATUS_FAILED.equals(run.status)) {
            String error = run.error == null ? "" : run.error.trim();
            return error.isEmpty() ? "Ошибка" : "⚠ " + error;
        }
        if (AgentRunStore.STATUS_CANCELLED.equals(run.status)) return "Задача остановлена";
        if (AgentRunStore.STATUS_INTERRUPTED.equals(run.status)) return "Прервано";
        if (AgentRunStore.STATUS_DONE.equals(run.status)) return "Готово";
        return run.isActive() ? agentStatusLabel(run.status) + "…" : agentStatusLabel(run.status);
    }

    private void addAgentEventLine(LinearLayout parent, AgentRunStore.Event event,
                                   int maxLines, boolean withTime) {
        String text = event.text == null ? "" : event.text;
        if (withTime && event.at > 0) {
            text = agentTimeFormat.format(new Date(event.at)) + "  " + text;
        }
        TextView item = new TextView(this);
        item.setText(agentEventIcon(event.type) + text);
        item.setTextSize(11);
        item.setTextColor(ThemeManager.color(this,
                "error".equals(event.type) ? R.color.error : R.color.text_muted));
        item.setMaxLines(maxLines);
        item.setPadding(0, dp(2), 0, 0);
        parent.addView(item);
    }

    private String agentEventIcon(String type) {
        if ("tool".equals(type)) return "🔧 ";
        if ("result".equals(type)) return "↳ ";
        if ("error".equals(type)) return "⚠ ";
        if ("assistant".equals(type)) return "✓ ";
        if ("permission".equals(type)) return "🔐 ";
        return "· ";
    }

    private void toggleAgentRun(String runId) {
        if (runId == null || runId.isEmpty()) return;
        if (!ChatDisplayPreferences.showAgentDetails(this)) return;
        if (!expandedAgentRuns.remove(runId)) expandedAgentRuns.add(runId);
        AgentRunStore.Run run = agentRunStore == null ? null : agentRunStore.get(runId);
        if (run != null && runId.equals(activeAgentRunId) && activeAgentHolder != null) {
            fillAgentRunCard(activeAgentHolder, run);
        } else {
            renderChat(true);
        }
    }

    private void refreshAgentRunUi(AgentRunStore.Run changed) {
        if (!ChatDisplayPreferences.showAgentDetails(this)) return;
        AgentRunStore.Run active = agentRunStore == null ? null
                : agentRunStore.get(activeAgentRunId);
        if (active != null && activeAgentHolder != null) {
            fillAgentRunCard(activeAgentHolder, active);
            return;
        }
        renderChat(true);
    }

    private String formatCost(double usd) {
        if (usd <= 0) return "$0";
        if (usd < 0.0001) return "<$0.0001";
        if (usd < 0.01) return String.format(Locale.US, "$%.4f", usd);
        if (usd < 1) return String.format(Locale.US, "$%.3f", usd);
        return String.format(Locale.US, "$%.2f", usd);
    }

    private String toolStatusLabel(String status) {
        if ("ok".equals(status)) return "готово";
        if ("error".equals(status)) return "ошибка";
        if ("denied".equals(status)) return "запрещено";
        if ("started".equals(status)) return "выполняется";
        if ("unknown".equals(status)) return "неизвестно";
        return status == null || status.isEmpty() ? "—" : status;
    }

    private String agentStatusLabel(String status) {
        if (AgentRunStore.STATUS_PLANNING.equals(status)) return "планирует";
        if (AgentRunStore.STATUS_RUNNING.equals(status)) return "работает";
        if (AgentRunStore.STATUS_WAITING.equals(status)) return "ждёт подтверждения";
        if (AgentRunStore.STATUS_DONE.equals(status)) return "готово";
        if (AgentRunStore.STATUS_FAILED.equals(status)) return "ошибка";
        if (AgentRunStore.STATUS_CANCELLED.equals(status)) return "остановлен";
        if (AgentRunStore.STATUS_INTERRUPTED.equals(status)) return "прервано";
        return status;
    }

    private boolean isAgentRun(AgentRunStore.Run run) {
        return run != null && (AgentRunStore.MODE_AGENT.equals(run.mode)
                || AgentRunStore.MODE_PLAN.equals(run.mode));
    }

    @Override
    public void onStatus(String text) {
        runOnUiThread(() -> setStatus(text));
    }

    @Override
    public void onToken(String text) {
        appendLiveToken(text);
    }

    @Override
    public void onTokenReset() {
        resetLiveBubble();
    }

    @Override
    public void onRunChanged(AgentRunStore.Run run) {
        runOnUiThread(() -> {
            agentRunStore.reload();
            refreshAgentRunUi(run);
        });
    }

    @Override
    public void onFinished(ProviderClient.Result result, String error) {
        runOnUiThread(() -> {
            busy = false;
            voiceTurn = false;
            listening = false;
            clearLiveBubble();
            chatStore.reload();
            agentRunStore.reload();
            recoverMissingAgentReplies();
            renderChat(true);
            if (result != null && result.cancelled) {
                setStatus("Задача остановлена");
            } else if (error != null && !error.isEmpty()) {
                setStatus("Ошибка: " + error);
            } else {
                setStatus("Готов");
            }
            if (voiceMode && result != null && !result.cancelled
                    && (error == null || error.isEmpty())
                    && result.text != null && !result.text.trim().isEmpty()) {
                showLastExchangeSubtitles();
                speakText(result.text);
            } else if (voiceMode) {
                setOrbIdle();
            }
            releaseWakeLock();
        });
    }

    @Override
    public void ask(PermissionManager.Request request, PermissionManager.Callback callback) {        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                callback.resolve(false, false);
                return;
            }
            if (permissionDialog != null) {
                resolvePermission(false, false);
            }
            cancelApprovalVoice();
            permissionRequestId = request.id;
            permissionCallback = callback;
            permissionRequest = request;
            PermissionManager.register(request.id, new PermissionManager.Callback() {
                @Override
                public void resolve(boolean allow, boolean remember) {
                    runOnUiThread(() -> resolvePermission(allow, remember));
                }

                @Override
                public void resolveForSession() {
                    runOnUiThread(MainActivity.this::resolvePermissionForSession);
                }
            });
            String fullDiff = FileTools.fullDiffForTool(this, request.tool, request.arguments);
            CharSequence message = request.title + "\n\n" + request.details;
            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                    .setTitle("Агент просит разрешение")
                    .setMessage(message)
                    .setCancelable(true)
                    .setPositiveButton("Разрешить", (dialog, which) ->
                            resolvePermission(true, false))
                    .setNegativeButton("Запретить", (dialog, which) ->
                            resolvePermission(false, false))
                    .setOnCancelListener(dialog -> resolvePermission(false, false));
            if (!request.isDestructive()) {
                builder.setNeutralButton("Всегда для ресурса", (dialog, which) ->
                        resolvePermission(true, true));
            } else if ("terminal_exec".equals(request.tool)) {
                builder.setNeutralButton("Разрешить в этой сессии", (dialog, which) ->
                        resolvePermissionForSession());
            } else if (!fullDiff.isEmpty()) {
                builder.setNeutralButton("Diff", null);
            }
            permissionDialog = builder.show();
            if (request.isDestructive() && !fullDiff.isEmpty()) {
                android.widget.Button diffButton = permissionDialog.getButton(
                        android.content.DialogInterface.BUTTON_NEUTRAL);
                if (diffButton != null) {
                    diffButton.setOnClickListener(v -> {
                        Intent intent = new Intent(MainActivity.this, DiffActivity.class);
                        intent.putExtra(DiffActivity.EXTRA_TITLE, request.title);
                        intent.putExtra(DiffActivity.EXTRA_DIFF, fullDiff);
                        startActivity(intent);
                    });
                }
            }
            setStatus("Жду подтверждения...");
            if (!activityResumed) {
                PermissionNotifications.show(this, request);
            }
            if (activityResumed && voiceMode && prefs.getBoolean(
                    PermissionManager.PREF_VOICE_PROMPT, false)) {
                approvalVoiceRequestId = request.id;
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
            refreshAgentRunUi(agentRunStore.latestForSession(currentSessionId));
        });
    }

    @Override
    public void cancel(PermissionManager.Request request) {
        runOnUiThread(() -> {
            if (request == null || !request.id.equals(permissionRequestId)) return;
            resolvePermission(false, false);
        });
    }

    private void startApprovalListening() {
        if (approvalVoiceRequestId.isEmpty() || approvalListening) return;
        approvalListening = true;
        setStatus("Слушаю: разрешить или запретить");
        setOrb(VoiceOrbView.State.LISTENING, "Слушаю: разрешить или запретить");
        approvalInput = SpeechInput.create(this, new SpeechInput.Listener() {
            @Override
            public void onReady() {
                VoiceFeedback.micStarted(MainActivity.this);
            }

            @Override
            public void onBeginningOfSpeech() {
            }

            @Override
            public void onRmsChanged(float level) {
                if (orb != null) orb.setLevel(level);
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
                setStatus("Не расслышал ответ. Нажмите кнопку в диалоге.");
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
        if (approvalVoiceRequestId.isEmpty()) return;
        String value = text == null ? "" : text.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-zа-яё0-9 ]", " ").trim();
        if (value.contains("разреш") || value.contains("подтверж")
                || value.contains("можно") || value.equals("да")
                || value.contains("allow") || value.equals("yes")) {
            resolvePermission(true, false);
        } else if (value.contains("запрещ") || value.contains("нельзя")
                || value.contains("отмен") || value.equals("нет")
                || value.contains("deny") || value.equals("no")) {
            resolvePermission(false, false);
        } else {
            setStatus("Не понял ответ. Скажите «разрешить» или «запретить».");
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

    private void resolvePermission(boolean allow, boolean remember) {
        cancelApprovalVoice();
        String requestId = permissionRequestId;
        PermissionManager.unregister(requestId);
        PermissionNotifications.cancel(this, requestId);
        PermissionManager.Callback callback = permissionCallback;
        permissionCallback = null;
        permissionRequestId = "";
        permissionRequest = null;
        if (permissionDialog != null) {
            permissionDialog.dismiss();
            permissionDialog = null;
        }
        if (callback != null) {
            callback.resolve(allow, remember);
            setStatus("Продолжаю...");
            refreshAgentRunUi(agentRunStore.latestForSession(currentSessionId));
        }
    }

    private void resolvePermissionForSession() {
        cancelApprovalVoice();
        String requestId = permissionRequestId;
        PermissionManager.unregister(requestId);
        PermissionNotifications.cancel(this, requestId);
        PermissionManager.Callback callback = permissionCallback;
        permissionCallback = null;
        permissionRequestId = "";
        permissionRequest = null;
        if (permissionDialog != null) {
            permissionDialog.dismiss();
            permissionDialog = null;
        }
        if (callback != null) {
            callback.resolveForSession();
            setStatus("Разрешено в этой сессии");
            refreshAgentRunUi(agentRunStore.latestForSession(currentSessionId));
        }
    }

    @Override
    public void ask(QuestionManager.Request request, QuestionManager.Callback callback) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                callback.resolve("");
                return;
            }
            if (questionDialog != null) {
                resolveQuestion("");
            }
            questionRequestId = request.id;
            questionCallback = callback;
            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                    .setTitle("Агент спрашивает")
                    .setMessage(request.question)
                    .setCancelable(true)
                    .setOnCancelListener(dialog -> resolveQuestion(""));
            if (!request.options.isEmpty()) {
                LinearLayout body = new LinearLayout(this);
                body.setOrientation(LinearLayout.VERTICAL);
                body.setPadding(dp(20), dp(8), dp(20), dp(4));
                for (final String option : request.options) {
                    TextView optionView = new TextView(this);
                    optionView.setText(option);
                    optionView.setTextSize(15);
                    optionView.setTextColor(ThemeManager.color(this, R.color.text));
                    optionView.setPadding(dp(14), dp(12), dp(14), dp(12));
                    optionView.setBackground(roundedBg(
                            ThemeManager.color(this, R.color.surface_high), 16,
                            ThemeManager.color(this, R.color.outline)));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.topMargin = dp(8);
                    optionView.setLayoutParams(lp);
                    optionView.setOnClickListener(v -> resolveQuestion(option));
                    body.addView(optionView);
                }
                builder.setView(body)
                        .setNegativeButton("Отмена", (dialog, which) ->
                                resolveQuestion(""));
            } else {
                EditText answer = new EditText(this);
                answer.setHint("Ответ");
                answer.setTextSize(15);
                answer.setPadding(dp(20), dp(8), dp(20), dp(8));
                builder.setView(answer)
                        .setPositiveButton("Ответить", (dialog, which) -> {
                            String text = answer.getText() == null
                                    ? "" : answer.getText().toString().trim();
                            resolveQuestion(text);
                        })
                        .setNegativeButton("Отмена", (dialog, which) ->
                                resolveQuestion(""));
            }
            questionDialog = builder.show();
            setStatus("Жду ответа...");
            refreshAgentRunUi(agentRunStore.latestForSession(currentSessionId));
        });
    }

    @Override
    public void cancel(QuestionManager.Request request) {
        runOnUiThread(() -> {
            if (request == null || !request.id.equals(questionRequestId)) return;
            resolveQuestion("");
        });
    }

    private void resolveQuestion(String answer) {
        QuestionManager.Callback callback = questionCallback;
        questionCallback = null;
        questionRequestId = "";
        if (questionDialog != null) {
            questionDialog.dismiss();
            questionDialog = null;
        }
        if (callback != null) {
            callback.resolve(answer == null ? "" : answer);
            setStatus("Продолжаю...");
            refreshAgentRunUi(agentRunStore.latestForSession(currentSessionId));
        }
    }

    private void startLiveBubble() {
        if (voiceMode || chatContainer == null) return;
        if (liveHolder != null) {
            if (liveHolder.getParent() != null) return;
            liveHolder = null;
            liveBubble = null;
        }
        liveText = "";
        liveHolder = new LinearLayout(this);
        liveHolder.setOrientation(LinearLayout.HORIZONTAL);
        liveHolder.setGravity(Gravity.START);
        liveBubble = new TextView(this);
        liveBubble.setText("…");
        liveBubble.setTextSize(15);
        liveBubble.setTextIsSelectable(true);
        liveBubble.setLineSpacing(dp(2), 1f);
        liveBubble.setPadding(dp(14), dp(10), dp(14), dp(10));
        liveBubble.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.82f));
        liveBubble.setTextColor(ThemeManager.color(this, R.color.text));
        liveBubble.setBackground(roundedBg(ThemeManager.color(this, R.color.surface_high),
                18, ThemeManager.color(this, R.color.outline)));
        liveHolder.addView(liveBubble);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        chatContainer.addView(liveHolder, lp);
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void appendLiveToken(String text) {
        if (voiceMode || text == null || text.isEmpty()) return;
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (liveHolder == null || liveHolder.getParent() == null) startLiveBubble();
            liveText += text;
            if (liveBubble != null) liveBubble.setText(liveText);
            if (chatScroll != null) {
                chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
            }
        });
    }

    private void resetLiveBubble() {
        runOnUiThread(() -> {
            liveText = "";
            if (liveBubble != null) liveBubble.setText("…");
        });
    }

    private void clearLiveBubble() {
        runOnUiThread(() -> {
            if (liveHolder != null && liveHolder.getParent() instanceof ViewGroup) {
                ((ViewGroup) liveHolder.getParent()).removeView(liveHolder);
            }
            liveHolder = null;
            liveBubble = null;
            liveText = "";
        });
    }

    private void addBubble(String role, String text, List<ChatAttachment> attachments) {
        View row = buildBubbleRow(role, text, attachments);
        if (row == null) return;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (chatContainer != null) {
            if (chatContainer.getChildCount() == 0) lp.topMargin = dp(4);
            else lp.topMargin = dp("user".equals(role) ? 12 : 10);
        }
        chatContainer.addView(row, lp);
    }

    private View buildBubbleRow(String role, String text,
                                List<ChatAttachment> attachments) {
        boolean hasText = text != null && !text.trim().isEmpty();
        boolean hasAttachment = attachments != null && !attachments.isEmpty();
        boolean attachmentLabelOnly = hasAttachment && hasText
                && text.trim().equals(attachmentLabel(attachments));
        if (!hasText && !hasAttachment) return null;
        boolean user = "user".equals(role);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(user ? Gravity.END : Gravity.START);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(user ? Gravity.END : Gravity.START);
        if (hasText && !attachmentLabelOnly) {
            TextView bubble = new TextView(this);
            if (user) {
                bubble.setText(text);
                bubble.setTextIsSelectable(true);
            } else {
                MarkdownRenderer.setMarkdown(bubble, text);
                bubble.setMovementMethod(LinkMovementMethod.getInstance());
            }
            bubble.setTextSize(15);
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
            column.addView(bubble);
        }
        if (hasAttachment) {
            int maxWidth = (int) (getResources().getDisplayMetrics().widthPixels * 0.82f);
            for (ChatAttachment attachment : attachments) {
                if (attachment == null || attachment.uri == null || attachment.uri.isEmpty()) {
                    continue;
                }
                TextView file = new TextView(this);
                file.setText("📎 " + (attachment.name == null || attachment.name.isEmpty()
                        ? "файл" : attachment.name));
                file.setTextSize(13);
                file.setSingleLine(true);
                file.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                file.setMaxWidth(maxWidth);
                file.setTextColor(ThemeManager.color(this, R.color.primary));
                file.setPadding(dp(12), dp(7), dp(12), dp(7));
                file.setBackground(roundedBg(ThemeManager.color(this, R.color.surface_high),
                        14, ThemeManager.color(this, R.color.outline)));
                file.setOnClickListener(v -> openAttachment(attachment.uri, attachment.mime));
                LinearLayout.LayoutParams fileLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (column.getChildCount() > 0) fileLp.topMargin = dp(4);
                column.addView(file, fileLp);
            }
        }
        if (column.getChildCount() == 0) return null;
        row.addView(column);
        return row;
    }

    static String attachmentLabel(List<ChatAttachment> attachments) {
        if (attachments == null || attachments.isEmpty()) return "";
        if (attachments.size() == 1) {
            ChatAttachment only = attachments.get(0);
            return "📎 " + (only == null || only.name == null || only.name.isEmpty()
                    ? "файл" : only.name);
        }
        StringBuilder out = new StringBuilder("📎 Файлы (")
                .append(attachments.size()).append("): ");
        for (int i = 0; i < attachments.size(); i++) {
            ChatAttachment attachment = attachments.get(i);
            if (i > 0) out.append(", ");
            out.append(attachment == null || attachment.name == null
                    || attachment.name.isEmpty() ? "файл" : attachment.name);
        }
        return out.toString();
    }

    private void openAttachment(String uri, String mime) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.parse(uri),
                    mime == null || mime.isEmpty() ? "*/*" : mime);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            toast("Не удалось открыть файл");
        }
    }

    private void openArtifact(String uri, String name) {
        if (FileTools.isTextUri(this, uri)) {
            Intent intent = new Intent(this, FileEditorActivity.class)
                    .putExtra(FileEditorActivity.EXTRA_URI, uri)
                    .putExtra(FileEditorActivity.EXTRA_NAME, name);
            startActivity(intent);
        } else {
            openAttachment(uri, null);
        }
    }

    private void appendToolAttachments(String sessionId, ProviderClient.Result result) {
        if (result == null || result.attachments == null) return;
        for (ChatAttachment attachment : result.attachments) {
            chatStore.appendAttachment(sessionId, "user",
                    "📎 " + attachment.name, attachment);
        }
    }

    private void retryAgentRun(AgentRunStore.Run run) {
        if (busy || AgentRuntime.isRunning()) {
            toast("Дождитесь завершения текущей задачи");
            return;
        }
        if (run == null || run.goal.isEmpty()) return;
        AgentRunPersistence.delete(this, run.id);
        run.resumable = false;
        agentRunStore.update(run);
        if (!run.sessionId.isEmpty() && !run.sessionId.equals(currentSessionId)) {
            currentSessionId = run.sessionId;
            prefs.edit().putString("currentSessionId", currentSessionId).apply();
            chatStore.reload();
            ensureCurrentSession();
        }
        String mode = AgentRunStore.MODE_PLAN.equals(run.mode)
                ? AgentRunStore.MODE_PLAN : AgentRunStore.MODE_AGENT;
        prefs.edit().putString("agentModeName", mode).apply();
        updateAgentModeButton();
        if (voiceMode) setMode(false);
        input.setText(run.goal);
        input.setSelection(input.getText() == null ? 0 : input.getText().length());
        setStatus("Повторяю задачу...");
        sendText();
    }

    private void resumeAgentRun(AgentRunStore.Run run) {
        if (busy || AgentRuntime.isRunning()) {
            toast("Дождитесь завершения текущей задачи");
            return;
        }
        if (run == null) return;
        AgentRunPersistence.Snapshot snapshot = AgentRunPersistence.load(this, run.id);
        if (snapshot == null) {
            run.resumable = false;
            agentRunStore.update(run);
            toast("Сохранённое состояние не найдено, повторяю задачу");
            retryAgentRun(run);
            return;
        }
        if (!run.sessionId.isEmpty() && !run.sessionId.equals(currentSessionId)) {
            currentSessionId = run.sessionId;
            prefs.edit().putString("currentSessionId", currentSessionId).apply();
            chatStore.reload();
            ensureCurrentSession();
        }
        String mode = AgentRunStore.MODE_PLAN.equals(run.mode)
                ? AgentRunStore.MODE_PLAN : AgentRunStore.MODE_AGENT;
        prefs.edit().putString("agentModeName", mode).apply();
        updateAgentModeButton();
        if (voiceMode) setMode(false);
        ProviderStore.Provider provider = snapshot.providerId == null
                || snapshot.providerId.isEmpty()
                ? activeProvider() : new ProviderStore(this).get(snapshot.providerId);
        if (provider == null) provider = activeProvider();
        run.status = AgentRunStore.STATUS_RUNNING;
        run.error = "";
        run.resumable = true;
        agentRunStore.update(run);
        renderChat(true);
        startLiveBubble();
        acquireWakeLock();
        busy = true;
        setStatus("Продолжаю задачу...");
        boolean started = AgentRuntime.start(this, provider, snapshot.messages,
                run.sessionId, snapshot.temperature, snapshot.maxSteps, run,
                agentRunStore, chatStore, this, this, true);
        if (!started) {
            clearLiveBubble();
            busy = false;
            releaseWakeLock();
            toast("Агент уже выполняет другую задачу");
        }
    }

    private void sendText() {
        if (busy) {
            toast("Дождитесь ответа");
            return;
        }
        if (!providerReady()) {
            setStatus(providerStatusMessage());
            toast("Настройте провайдера в настройках → Модель, ключ — на вкладке Связь");
            return;
        }
        String text = input.getText() == null ? "" : input.getText().toString().trim();
        boolean hasAttachment = !pendingAttachments.isEmpty();
        if (text.isEmpty() && !hasAttachment) return;
        if (!hasAttachment && "/compact".equalsIgnoreCase(text)) {
            input.setText("");
            compactConversation();
            return;
        }

        String resolved = text;
        boolean commandUsed = false;
        if (!text.isEmpty() && text.startsWith("/")) {
            int space = text.indexOf(' ');
            String name = space < 0 ? text.substring(1) : text.substring(1, space);
            PromptCommandStore.Command command = commandStore == null
                    ? null : commandStore.find(name);
            if (command != null) {
                commandUsed = true;
                String args = space < 0 ? "" : text.substring(space + 1).trim();
                resolved = command.prompt + (args.isEmpty() ? "" : "\n\n" + args);
            }
        }
        final List<PendingAttachment> attachmentsSnapshot =
                new ArrayList<>(pendingAttachments);
        final List<ChatAttachment> chatAttachments = new ArrayList<>();
        for (PendingAttachment attachment : attachmentsSnapshot) {
            if (attachment != null && attachment.uri != null) {
                chatAttachments.add(attachment.toChatAttachment());
            }
        }
        String promptText = text.isEmpty()
                ? (attachmentsSnapshot.size() > 1
                ? "Посмотри прикреплённые файлы."
                : "Посмотри прикреплённый файл.")
                : resolved;
        String displayText = text;
        if (hasAttachment && displayText.isEmpty()) {
            displayText = attachmentLabel(chatAttachments);
        }
        input.setText("");
        ChatStore.Session session = currentSession();
        if (!chatAttachments.isEmpty()) {
            chatStore.appendAttachments(session.id, "user", displayText, chatAttachments);
        } else {
            chatStore.append(session.id, "user", displayText);
        }
        renderChat();
        acquireWakeLock();
        setStatus(hasAttachment
                ? (attachmentsSnapshot.size() > 1 ? "Отправляю вложения..." : "Отправляю вложение...")
                : "Думаю...");
        busy = true;

        final String requestSession = session.id;
        final ProviderStore.Provider provider = activeProvider();
        final String selectedModel = ProviderClient.displayModel(provider);
        final Object userContent;
        try {
            userContent = hasAttachment
                    ? buildUserContent(this, promptText, attachmentsSnapshot)
                    : promptText;
        } catch (Exception e) {
            Log.e("VoiceAssistant", "attachment read failed", e);
            busy = false;
            releaseWakeLock();
            setStatus("Ошибка: " + e.getMessage());
            return;
        }
        final JSONArray messages = buildMessages(requestSession, userContent, commandUsed);
        if (messages == null) {
            busy = false;
            releaseWakeLock();
            setStatus("Не удалось собрать историю");
            return;
        }
        clearAttachment();

        final String agentMode = agentModeName();
        final boolean useAgent = !AgentRunStore.MODE_CHAT.equals(agentMode);
        final String profileId = AgentRunStore.MODE_AGENT.equals(agentMode)
                ? agentProfileId() : "";
        final AgentRunStore.Run agentRun = useAgent
                ? agentRunStore.start(requestSession, promptText, agentMode, profileId) : null;
        if (useAgent) agentCancelFlag.set(false);
        renderChat();
        startLiveBubble();
        boolean started = AgentRuntime.start(this, provider, messages, requestSession,
                prefs.getFloat("temperature", 0.3f), prefs.getInt("maxSteps", 6),
                agentRun, agentRunStore, chatStore, this, this, false);
        if (!started) {
            clearLiveBubble();
            busy = false;
            releaseWakeLock();
            toast("Агент уже выполняет другую задачу");
        }
    }

    private void compactConversation() {
        ChatStore.Session session = currentSession();
        if (session == null || session.messages.isEmpty()) {
            toast("В диалоге пока нет сообщений");
            return;
        }
        final String sessionId = session.id;
        acquireWakeLock();
        busy = true;
        setStatus("Сжимаю контекст...");
        executor.execute(() -> {
            String result = SessionSummaryManager.compactNow(
                    getApplicationContext(), chatStore, sessionId);
            runOnUiThread(() -> {
                busy = false;
                releaseWakeLock();
                setStatus(result);
                toast(result);
                renderChat(true);
            });
        });
    }

    private void showAttachMenu() {
        if (chatAttachButton == null || isFinishing()) return;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg(ThemeManager.color(this, R.color.surface), 20,
                ThemeManager.color(this, R.color.outline)));
        card.setPadding(dp(6), dp(6), dp(6), dp(6));

        TextView title = new TextView(this);
        title.setText("Прикрепить");
        title.setTextSize(11);
        title.setLetterSpacing(0.08f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ThemeManager.color(this, R.color.text_muted));
        title.setPadding(dp(12), dp(4), dp(12), dp(5));
        card.addView(title);

        final PopupWindow[] holder = new PopupWindow[1];
        addAttachMenuItem(card, holder, R.drawable.ic_attach_media,
                "Фото и видео", () -> pickFiles(ATTACH_PHOTOS_VIDEOS));
        addAttachMenuItem(card, holder, R.drawable.ic_attach_document,
                "Документы", () -> pickFiles(ATTACH_DOCUMENTS));
        addAttachMenuItem(card, holder, R.drawable.ic_attach_audio,
                "Аудио", () -> pickFiles(ATTACH_AUDIO));
        addAttachMenuItem(card, holder, R.drawable.ic_attach_files,
                "Все файлы", () -> pickFiles(ATTACH_ALL_FILES));

        int width = dp(232);
        card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = card.getMeasuredHeight();
        PopupWindow popup = new PopupWindow(card, width, height, true);
        holder[0] = popup;
        popup.setBackgroundDrawable(new ColorDrawable(0x00000000));
        popup.setOutsideTouchable(true);
        popup.setFocusable(true);
        popup.setElevation(dp(12));
        int yOffset = -(chatAttachButton.getHeight() + height + dp(10));
        popup.showAsDropDown(chatAttachButton, -dp(4), yOffset);
    }

    private void addAttachMenuItem(LinearLayout parent, PopupWindow[] holder,
                                   int iconRes, String label, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), 0, dp(10), 0);
        row.setMinimumHeight(dp(46));
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(withAlpha(
                        ThemeManager.color(this, R.color.primary), 0x33)),
                null, roundedBg(0xFFFFFFFF, 14, 0)));

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setColorFilter(ThemeManager.color(this, R.color.primary));
        icon.setBackground(roundedBg(ThemeManager.color(this, R.color.surface_high),
                12, 0));
        icon.setPadding(dp(7), dp(7), dp(7), dp(7));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        iconLp.rightMargin = dp(10);
        row.addView(icon, iconLp);

        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(15);
        text.setSingleLine(true);
        text.setTextColor(ThemeManager.color(this, R.color.text));
        row.addView(text, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.setOnClickListener(v -> {
            PopupWindow popup = holder[0];
            if (popup != null) popup.dismiss();
            action.run();
        });
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(1);
        parent.addView(row, rowLp);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private void pickFiles(int kind) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        switch (kind) {
            case ATTACH_PHOTOS_VIDEOS:
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
                break;
            case ATTACH_DOCUMENTS:
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "text/*", "application/json", "application/xml",
                        "text/csv", "text/markdown", "application/pdf",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                        "application/vnd.oasis.opendocument.text",
                        "application/vnd.oasis.opendocument.spreadsheet",
                        "application/vnd.oasis.opendocument.presentation",
                        "application/rtf", "text/html"
                });
                break;
            case ATTACH_AUDIO:
                intent.setType("audio/*");
                break;
            case ATTACH_ALL_FILES:
            default:
                intent.setType("*/*");
                break;
        }
        try {
            startActivityForResult(intent, REQ_FILE);
        } catch (Exception e) {
            toast("Не удалось открыть выбор файлов");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_FILE || resultCode != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null) uris.add(uri);
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        int added = 0;
        int failed = 0;
        for (Uri uri : uris) {
            boolean exists = false;
            for (PendingAttachment existing : pendingAttachments) {
                if (existing.uri != null && existing.uri.equals(uri)) {
                    exists = true;
                    break;
                }
            }
            if (exists) continue;
            PendingAttachment attachment = readAttachment(uri);
            if (attachment != null) {
                pendingAttachments.add(attachment);
                added++;
            } else {
                failed++;
            }
        }
        if (added > 0) {
            showAttachmentBar();
            setStatus(pendingAttachments.size() == 1
                    ? "Вложение готово: " + pendingAttachments.get(0).name
                    : "Прикреплено файлов: " + pendingAttachments.size());
        }
        if (failed > 0) {
            toast("Не удалось прочитать файлов: " + failed);
        }
    }

    private PendingAttachment readAttachment(Uri uri) {
        try {
            String name = "file";
            long size = -1;
            try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
                    if (nameIndex >= 0) {
                        String queried = cursor.getString(nameIndex);
                        if (queried != null && !queried.isEmpty()) name = queried;
                    }
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        size = cursor.getLong(sizeIndex);
                    }
                }
            }
            if (name == null || name.isEmpty() || "file".equals(name)) {
                String segment = uri.getLastPathSegment();
                if (segment != null && !segment.isEmpty()) name = segment;
            }
            String mime = getContentResolver().getType(uri);
            if (mime == null || mime.isEmpty()) mime = DocumentIO.mimeForName(name);
            if ("application/octet-stream".equals(mime)) {
                String guessed = DocumentIO.mimeForName(name);
                if (!"application/octet-stream".equals(guessed)) mime = guessed;
            }
            try {
                getContentResolver().takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
                // not all document providers offer persistable grants
            }
            if (size > MAX_ATTACHMENT_BYTES) {
                return new PendingAttachment(uri, name, mime, null, size);
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            long total = 0;
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                if (is == null) throw new IllegalStateException("cannot open file");
                byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = is.read(buffer)) > 0) {
                    total += read;
                    if (total > MAX_ATTACHMENT_BYTES) {
                        return new PendingAttachment(uri, name, mime, null, total);
                    }
                    out.write(buffer, 0, read);
                }
            }
            byte[] bytes = out.toByteArray();
            return new PendingAttachment(uri, name, mime, bytes, bytes.length);
        } catch (Exception e) {
            Log.w("VoiceAssistant", "attachment read failed: " + e);
            return null;
        }
    }

    private void showAttachmentBar() {
        if (attachmentBar == null || attachmentChips == null) return;
        attachmentChips.removeAllViews();
        if (pendingAttachments.isEmpty()) {
            attachmentBar.setVisibility(View.GONE);
            return;
        }
        for (final PendingAttachment attachment : pendingAttachments) {
            LinearLayout chip = new LinearLayout(this);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPadding(dp(10), dp(4), dp(2), dp(4));
            chip.setBackground(roundedBg(ThemeManager.color(this, R.color.surface), 14,
                    ThemeManager.color(this, R.color.outline)));

            TextView label = new TextView(this);
            label.setText("📎 " + attachment.name + " · " + humanSize(attachment.size));
            label.setTextSize(12);
            label.setTextColor(ThemeManager.color(this, R.color.text_muted));
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            label.setMaxWidth(dp(210));
            chip.addView(label);

            ImageButton remove = new ImageButton(this);
            remove.setImageResource(R.drawable.ic_close);
            remove.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            remove.setBackgroundColor(0x00000000);
            remove.setColorFilter(ThemeManager.color(this, R.color.text_muted));
            remove.setPadding(dp(6), dp(6), dp(6), dp(6));
            remove.setContentDescription("Убрать " + attachment.name);
            remove.setOnClickListener(v -> {
                pendingAttachments.remove(attachment);
                showAttachmentBar();
                setStatus(pendingAttachments.isEmpty()
                        ? "Вложения убраны" : "Вложений: " + pendingAttachments.size());
            });
            chip.addView(remove, new LinearLayout.LayoutParams(dp(32), dp(32)));

            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chipLp.rightMargin = dp(6);
            attachmentChips.addView(chip, chipLp);
        }
        attachmentBar.setVisibility(voiceMode ? View.GONE : View.VISIBLE);
    }

    private void clearAttachment() {
        pendingAttachments.clear();
        if (attachmentChips != null) attachmentChips.removeAllViews();
        if (attachmentBar != null) attachmentBar.setVisibility(View.GONE);
    }

    private static String humanSize(long bytes) {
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
        if (busy && AgentRuntime.isRunning()) {
            AgentRuntime.cancel();
            setStatus("Останавливаю...");
            setOrb(VoiceOrbView.State.THINKING, "Останавливаю...");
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
            chatVoicePermissionPending = false;
            requestAudioPermissions();
            return;
        }
        if (!providerReady()) {
            setStatus(providerStatusMessage());
            toast("Настройте провайдера в настройках → Модель, ключ — на вкладке Связь");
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

        speechInput = SpeechInput.create(this, new SpeechInput.Listener() {
            @Override
            public void onLoading(String message) {
                if (generation != voiceGeneration) return;
                setStatus(message);
                setOrb(VoiceOrbView.State.THINKING, message);
            }

            @Override
            public void onReady() {
                if (generation != voiceGeneration) return;
                VoiceFeedback.micStarted(MainActivity.this);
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
            speechInput.startContinuous(SpeechInput.pauseMs(this));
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
        // Safety fallback for continuous mode. The actual silence window is
        // SpeechInput.pauseMs(), configurable in voice settings.
        return Math.max(30_000L, SpeechInput.pauseMs(this) + 5_000L);
    }

    private void cancelVoiceTurn() {
        boolean wasListening = listening;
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
        if (wasListening) VoiceFeedback.micCanceled(this);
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
        if (!providerReady()) return;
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
        if (SpeechInput.usesCloud(this)) return;
        if (!voiceMode || manualStop || busy || listening || voiceTurn) return;
        if (!prefs.getBoolean("continuousVoice", false)) return;
        if (tts == null || !tts.isSpeaking()) return;
        final int generation = ++voiceGeneration;
        bargeInInput = SpeechInput.create(this, new SpeechInput.Listener() {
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
        bargeInInput.startForBargeIn(SpeechInput.pauseMs(this));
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
        if (AgentRuntime.isRunning()) {
            voiceTurn = false;
            listening = false;
            busy = false;
            releaseWakeLock();
            setOrbIdle();
            setStatus("Дождитесь завершения текущей задачи");
            return;
        }
        ChatStore.Session session = currentSession();
        if (session == null) {
            voiceTurn = false;
            busy = false;
            releaseWakeLock();
            setStatus("Не удалось открыть диалог");
            return;
        }
        chatStore.append(session.id, "user", text);
        renderChat();
        showSubtitles(text, "");
        busy = true;
        voiceTurn = true;
        setStatus("Думаю...");
        setOrb(VoiceOrbView.State.THINKING, "Думаю...");
        String requestSession = session.id;
        JSONArray messages = buildMessages(requestSession, null);
        if (messages == null) {
            busy = false;
            voiceTurn = false;
            releaseWakeLock();
            setOrb(VoiceOrbView.State.ERROR, "Ошибка");
            setStatus("Не удалось собрать историю");
            return;
        }
        ProviderStore.Provider provider = activeProvider();
        String agentMode = agentModeName();
        boolean useAgent = !AgentRunStore.MODE_CHAT.equals(agentMode);
        AgentRunStore.Run agentRun = useAgent
                ? agentRunStore.start(requestSession, text, agentMode) : null;
        if (useAgent) agentCancelFlag.set(false);
        boolean started = AgentRuntime.startVoice(this, provider, messages, requestSession,
                prefs.getFloat("temperature", 0.3f), prefs.getInt("maxSteps", 6),
                agentRun, agentRunStore, chatStore, this, this, durationMs);
        if (!started) {
            busy = false;
            voiceTurn = false;
            releaseWakeLock();
            setOrb(VoiceOrbView.State.ERROR, "Занято");
            setStatus("Агент уже выполняет другую задачу");
        }
    }

    private JSONArray buildMessages(String sessionId, Object lastUserContent) {
        return buildMessages(sessionId, lastUserContent, false);
    }

    private JSONArray buildMessages(String sessionId, Object lastUserContent,
                                    boolean freshContext) {
        return ChatContextBuilder.build(this, chatStore, activeProvider(), sessionId,
                lastUserContent, voiceMode, freshContext);
    }

    static Object buildUserContent(Context context, String text,
                                   List<PendingAttachment> attachments) throws Exception {
        String prompt = text == null ? "" : text;
        if (attachments == null || attachments.isEmpty()) return prompt;
        StringBuilder textBody = new StringBuilder(prompt);
        List<PendingAttachment> images = new ArrayList<>();
        int totalBudget = 24_000;
        int perFileBudget = Math.max(1_000, 24_000 / Math.max(1, attachments.size()));
        for (PendingAttachment attachment : attachments) {
            if (attachment == null) continue;
            String mime = attachment.mime == null || attachment.mime.isEmpty()
                    ? "application/octet-stream" : attachment.mime;
            String lower = mime.toLowerCase(Locale.ROOT);
            boolean hasBytes = attachment.bytes != null && attachment.bytes.length > 0;
            if (lower.startsWith("image/") && hasBytes) {
                images.add(attachment);
                continue;
            }
            int limit = Math.max(0, Math.min(perFileBudget, totalBudget));
            String block = attachmentTextBlock(context, attachment, limit);
            if (block.isEmpty()) continue;
            if (textBody.length() > 0) textBody.append("\n\n");
            textBody.append(block);
            totalBudget = Math.max(0, totalBudget - Math.min(limit, block.length()));
        }
        if (images.isEmpty()) return textBody.toString();

        JSONArray content = new JSONArray();
        JSONObject textPart = new JSONObject();
        textPart.put("type", "text");
        textPart.put("text", textBody.length() > 0 ? textBody.toString()
                : (images.size() == 1 ? "Посмотри прикреплённое изображение."
                : "Посмотри прикреплённые изображения."));
        content.put(textPart);
        for (PendingAttachment image : images) {
            JSONObject imagePart = new JSONObject();
            imagePart.put("type", "image_url");
            JSONObject imageUrl = new JSONObject();
            imageUrl.put("url", "data:" + image.mime + ";base64,"
                    + Base64.encodeToString(image.bytes, Base64.NO_WRAP));
            imagePart.put("image_url", imageUrl);
            content.put(imagePart);
        }
        return content;
    }

    private static String attachmentTextBlock(Context context, PendingAttachment attachment,
                                              int limit) {
        String name = attachment.name == null || attachment.name.isEmpty()
                ? "file" : attachment.name;
        String mime = attachment.mime == null || attachment.mime.isEmpty()
                ? "application/octet-stream" : attachment.mime;
        String lower = mime.toLowerCase(Locale.ROOT);
        String uriText = attachment.uri == null ? "" : "\nURI: " + attachment.uri;
        boolean hasBytes = attachment.bytes != null && attachment.bytes.length > 0;
        long actualSize = hasBytes ? attachment.bytes.length : attachment.size;
        if (DocumentIO.isLegacyDoc(name, mime)) {
            return "[Файл .doc не поддерживается. Сохраните его как .docx и приложите снова.]";
        }
        if (DocumentIO.isReadable(name, mime)) {
            if (limit <= 0) {
                return "[Приложен файл: " + name + ", " + mime + ", "
                        + humanSize(actualSize) + ". Лимит текста исчерпан; содержимое "
                        + "не передано." + uriText + "]";
            }
            try (InputStream is = hasBytes
                    ? new java.io.ByteArrayInputStream(attachment.bytes)
                    : (attachment.uri != null
                    ? context.getContentResolver().openInputStream(attachment.uri) : null)) {
                if (is == null) throw new IllegalStateException("cannot open file");
                String fileText = DocumentIO.read(context, is, name, mime, limit);
                return "[Файл: " + name + "]\n" + fileText;
            } catch (Exception e) {
                return "[Приложен файл: " + name + ", " + humanSize(actualSize)
                        + ". Не удалось открыть содержимое." + uriText + "]";
            }
        }
        if (lower.startsWith("text/") || lower.contains("json") || lower.contains("xml")
                || lower.contains("csv") || lower.contains("yaml") || lower.contains("markdown")) {
            if (hasBytes) {
                String fileText = new String(attachment.bytes, StandardCharsets.UTF_8);
                if (limit > 0 && fileText.length() > limit) {
                    fileText = fileText.substring(0, limit) + "\n…[файл обрезан]";
                }
                if (!fileText.isEmpty()) return "[Файл: " + name + "]\n" + fileText;
            }
            return "[Приложен текстовый файл: " + name + ", " + mime + ", "
                    + humanSize(actualSize) + ". Содержимое не передано из-за размера; "
                    + "файл приложен к сообщению и доступен на телефоне." + uriText + "]";
        }
        return "[Приложен файл: " + name + ", " + mime + ", "
                + humanSize(actualSize) + ". Содержимое не передано, файл приложен к сообщению."
                + uriText + "]";
    }

    private void speakText(String text) {
        if (text == null || text.isEmpty()) return;
        speakingText = text;
        if (tts != null) tts.speak(text);
    }

    private void onTtsSpeakingChanged(boolean speaking) {
        updateKeepScreenOn();
        if (!voiceMode) return;
        if (speaking) {
            cancelAutoListen();
            setOrb(VoiceOrbView.State.SPEAKING, "Отвечаю...");
            setStatus("Отвечаю...");
            scheduleBargeIn();
        } else {
            if (orb != null) orb.setLevel(0);
            if (!approvalVoiceRequestId.isEmpty() && !approvalListening) {
                cancelBargeIn();
                startApprovalListening();
                return;
            }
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

    private void configureMarquee(TextView view) {
        view.setSingleLine(true);
        view.setHorizontallyScrolling(true);
        view.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        view.setMarqueeRepeatLimit(-1);
        view.setSelected(true);
        view.setFocusable(false);
        view.setFocusableInTouchMode(false);
        view.setHorizontalFadingEdgeEnabled(true);
        view.setFadingEdgeLength(dp(24));
    }

    private void setMarqueeText(TextView view, String text) {
        view.setSelected(false);
        view.setText(text == null ? "" : text);
        view.setSelected(true);
    }

    private void showSubtitles(String user, String assistant) {
        if (subtitleCard == null) return;
        if (user != null && !user.isEmpty()) {
            setUserSubtitleText("Вы: " + user);
            subtitleUser.setVisibility(View.VISIBLE);
        } else {
            subtitleUser.setVisibility(View.GONE);
        }
        String assistantText = assistant == null ? "" : assistant;
        subtitleAssistant.setText(assistantText);
        subtitleAssistant.setProgress(0f, -1, -1);
        subtitleBlock.setText(assistantText);
        subtitleBlock.setProgress(0f, -1, -1);
        subtitleCard.setVisibility(View.VISIBLE);
    }

    private void hideSubtitles() {
        if (subtitleCard == null) return;
        subtitleCard.setVisibility(View.GONE);
        userSubtitleClear();
        subtitleAssistant.setText("");
        subtitleBlock.setText("");
    }

    private void setUserSubtitleText(String value) {
        if (subtitleUser == null) return;
        if (SubtitlePreferences.isBlock(this)) {
            subtitleUser.setSelected(false);
            subtitleUser.setText(value == null ? "" : value);
        } else {
            setMarqueeText(subtitleUser, value);
        }
    }

    private void userSubtitleClear() {
        if (subtitleUser == null) return;
        subtitleUser.setSelected(false);
        subtitleUser.setText("");
        subtitleUser.setSelected(SubtitlePreferences.TICKER.equals(SubtitlePreferences.get(this)));
    }

    private void applySubtitleStyle() {
        if (subtitleCard == null) return;
        String style = SubtitlePreferences.get(this);
        appliedSubtitleStyle = style;
        boolean block = SubtitlePreferences.BLOCK.equals(style);
        if (subtitleUser != null) {
            if (block) {
                subtitleUser.setSelected(false);
                subtitleUser.setSingleLine(false);
                subtitleUser.setMaxLines(2);
                subtitleUser.setHorizontallyScrolling(false);
                subtitleUser.setEllipsize(android.text.TextUtils.TruncateAt.END);
                subtitleUser.setMarqueeRepeatLimit(0);
                subtitleUser.setHorizontalFadingEdgeEnabled(false);
            } else {
                configureMarquee(subtitleUser);
            }
            subtitleUser.requestLayout();
            subtitleUser.invalidate();
        }
        if (subtitleAssistant != null) {
            subtitleAssistant.setVisibility(block ? View.GONE : View.VISIBLE);
        }
        if (subtitleBlock != null) {
            subtitleBlock.setVisibility(block ? View.VISIBLE : View.GONE);
        }
    }

    private void showLastExchangeSubtitles() {
        if (busy || listening || voiceTurn) return;
        if (tts != null && tts.isSpeaking()) return;
        ChatStore.Session session = currentSession();
        if (session == null || session.messages.isEmpty()) return;
        String assistant = "";
        String user = "";
        for (int i = session.messages.size() - 1; i >= 0; i--) {
            ChatStore.Message message = session.messages.get(i);
            if (assistant.isEmpty()) {
                if ("assistant".equals(message.role) && message.content != null
                        && !message.content.trim().isEmpty()) {
                    assistant = message.content.trim();
                }
                continue;
            }
            if ("user".equals(message.role) && message.content != null) {
                user = message.content.trim();
                break;
            }
        }
        if (!assistant.isEmpty()) showSubtitles(user, assistant);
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

    private ProviderStore.Provider activeProvider() {
        return providerStore == null ? new ProviderStore(this).active() : providerStore.active();
    }

    private boolean providerReady() {
        ProviderStore.Provider provider = activeProvider();
        return provider != null
                && provider.key != null && !provider.key.trim().isEmpty()
                && !ProviderClient.normalizeBaseUrl(provider.baseUrl).isEmpty()
                && !ProviderClient.apiModel(provider).isEmpty();
    }

    private String providerStatusMessage() {
        ProviderStore.Provider provider = activeProvider();
        String name = ProviderClient.providerName(provider);
        if (provider == null || provider.key == null || provider.key.trim().isEmpty()) {
            return "Укажите ключ " + name + " в настройках";
        }
        if (ProviderClient.normalizeBaseUrl(provider.baseUrl).isEmpty()) {
            return "Укажите base URL " + name + " в настройках";
        }
        if (ProviderClient.apiModel(provider).isEmpty()) {
            return "Выберите модель " + name + " в настройках";
        }
        return "Провайдер готов";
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
            updateKeepScreenOn();
        });
    }

    private void applyAnimationStyle() {
        String style = VoiceAnimationPreferences.get(this);
        if (style.equals(appliedAnimationStyle)) return;
        appliedAnimationStyle = style;
        if (orb != null) orb.setAnimationStyle(style);
        if (chatRecordWave != null) chatRecordWave.setAnimationStyle(style);
    }

    private void updateKeepScreenOn() {
        if (getWindow() == null) return;
        boolean keep = activityResumed && voiceMode
                && (listening || voiceTurn || busy
                || approvalListening
                || (tts != null && tts.isSpeaking())
                || AgentRuntime.isRunning());
        if (keep) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
    }

    private void showKeyboard(View view) {
        if (view == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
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
            if (granted) {
                if (chatVoicePermissionPending) {
                    chatVoicePermissionPending = false;
                    setStatus("Микрофон разрешён — удерживайте кнопку для записи");
                } else {
                    startListening();
                }
            } else {
                boolean forChatVoice = chatVoicePermissionPending;
                chatVoicePermissionPending = false;
                setStatus(forChatVoice
                        ? "Нужно разрешение на микрофон для записи"
                        : "Нужны разрешения на микрофон и Bluetooth");
            }
        }
    }

    @Override
    protected void onDestroy() {
        AgentRuntime.clearUiListener(this);
        cancelAutoListen();
        cancelBargeIn();
        cancelContinuousTimeout();
        resolvePermission(false, false);
        if (chatRecording || chatStopping || chatVoiceInput != null) {
            cancelChatVoiceNoteInternal(null, false);
        }
        if (speechInput != null) {
            speechInput.destroy();
            speechInput = null;
        }
        executor.shutdownNow();
        releaseWakeLock();
        cancelApprovalVoice();
        if (getWindow() != null) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (tts != null) {
            tts.shutdown();
            tts = null;
        }
        super.onDestroy();
    }
}
