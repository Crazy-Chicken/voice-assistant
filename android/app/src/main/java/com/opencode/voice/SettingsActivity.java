package com.opencode.voice;

import android.Manifest;
import android.app.NotificationManager;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.slider.Slider;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInAccount;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.tasks.Task;

import org.json.JSONArray;
import org.json.JSONObject;

import rikka.shizuku.Shizuku;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SettingsActivity extends AppCompatActivity {
    private static final int REQ_ASSISTANT_ROLE = 400;
    private static final int REQ_LOCATION_PERMISSION = 401;
    private static final int REQ_FILE_TREE = 402;
    private static final int REQ_FILE_PERMISSIONS = 403;
    private static final int REQ_GOOGLE_SIGN_IN = 404;
    private static final int REQ_SHIZUKU_PERMISSION = 405;

    private TextInputEditText urlInput;
    private TextInputEditText tokenInput;
    private TextView statusText;
    private TextView connectionText;

    private MaterialButton providerButton;
    private MaterialButton providerEditButton;
    private MaterialButton modelButton;
    private MaterialButton roleExploreButton;
    private MaterialButton roleWriterButton;
    private MaterialButton roleCompactionButton;
    private MaterialButton reasoningButton;
    private MaterialButton topKButton;
    private TextView modelParamsHint;
    private Slider temperatureSlider;
    private Slider topPSlider;
    private View temperatureBlock;
    private View topPBlock;
    private MaterialButton styleButton;
    private MaterialButton sessionOpenButton;
    private MaterialButton startScreenButton;
    private TextInputEditText instructionInput;
    private MaterialButton ttsEngineButton;
    private MaterialButton ttsVoiceButton;
    private MaterialButton sttSourceButton;
    private MaterialButton localDecoderButton;
    private MaterialButton sttProviderModelButton;
    private MaterialButton ttsSourceButton;
    private MaterialButton ttsProviderModelButton;
    private MaterialButton ttsProviderVoiceButton;
    private Slider ttsRateSlider;
    private boolean updatingTtsRate;
    private MaterialButton voicePauseButton;
    private LinearLayout voicePauseBlock;
    private View smartEndpointSection;
    private SwitchMaterial smartEndpointSwitch;
    private SwitchMaterial micSoundSwitch;
    private SwitchMaterial micVibrationSwitch;
    private SwitchMaterial showAgentDetailsSwitch;
    private MaterialButton subtitleStyleButton;
    private MaterialButton animationStyleButton;
    private TextView animationStyleSummary;
    private VoiceOrbView animationPreviewOrb;
    private VoiceWaveRingView animationPreviewWave;
    private Runnable animationPreviewRunnable;
    private long animationPreviewStartAt;
    private LinearLayout androidTtsGroup;
    private LinearLayout localTtsGroup;
    private MaterialButton localVoiceButton;
    private View ttsRateBlock;
    private View ttsPitchBlock;
    private TextView speechRouteText;
    private TextView ttsRouteText;
    private MaterialButton checkButton;
    private MaterialButton roleButton;
    private TextView roleStatusText;
    private final List<MainPermissionRow> mainPermissionRows = new ArrayList<>();
    private MaterialButton testVoiceButton;
    private AudioWaveView testVoiceWave;
    private TextView modelsStatusText;
    private LinearProgressIndicator modelsProgressBar;
    private TextView modelsProgressText;
    private MaterialButton modelsDownloadButton;
    private MaterialButton modelsCancelButton;
    private MaterialButton modelsDeleteButton;
    private LinearLayout modelsRecommendedGroup;
    private MaterialButton sttRecommendedButton;
    private MaterialButton ttsRecommendedButton;
    private boolean modelsDownloadWasRunning;
    private final ModelDownloadManager.Listener modelDownloadListener = () -> {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            updateModelsUi();
            updateTtsButtons();
        });
    };
    private MaterialButton refreshStatsButton;
    private LinearLayout statsContainer;
    private LinearLayout mcpContainer;
    private LinearLayout toolsContainer;
    private LinearLayout rulesContainer;
    private MaterialButton resetRulesButton;
    private McpManager mcpManager;
    private PromptCommandStore commandStore;
    private LinearLayout commandsContainer;
    private TextView locationStatusText;
    private MaterialButton locationPermissionButton;
    private String pendingToolId = "";
    private String pendingGoogleServerId = "";
    private TextView terminalStatusText;
    private MaterialButton terminalCheckButton;
    private MaterialButton terminalOpenButton;
    private SwitchMaterial terminalToggle;
    private MaterialButton terminalPreferenceButton;
    private boolean terminalToggleUpdating;
    private MaterialButton limitAgentTokensButton;
    private MaterialButton limitAgentTimeButton;
    private MaterialButton limitAgentCostButton;
    private MaterialButton limitLoopButton;
    private MaterialButton limitChatStepsButton;
    private MaterialButton limitChatTokensButton;
    private MaterialButton limitChatTimeButton;
    private MaterialButton limitSubagentTokensButton;
    private MaterialButton limitSubagentTimeButton;
    private MaterialButton limitSubagentCostButton;
    private MaterialButton limitSubagentLoopButton;
    private MaterialButton limitContextPercentButton;
    private MaterialButton limitContextRecentButton;
    private final Shizuku.OnRequestPermissionResultListener shizukuPermissionListener =
            (requestCode, grantResult) -> {
                if (requestCode == REQ_SHIZUKU_PERMISSION) refreshTerminalUi();
            };

    private TabLayout tabLayout;
    private final List<View> pages = new ArrayList<>();
    private int selectedTabIndex = 0;

    private SharedPreferences prefs;
    private ProviderStore providerStore;
    private RunLimits limits;
    private TextView connectionProviderText;
    private final LinkedHashSet<String> selectedMcp = new LinkedHashSet<>();

    private TtsManager tts;
    private boolean checkingConnection = false;
    private boolean updatingModelControls = false;
    private boolean modelConfigLoading = false;
    private boolean modelParamsDirty = false;
    private String modelConfigError = "";
    private String appliedTheme = "";
    private static int pendingTabScrollX = -1;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private interface FloatConsumer {
        void accept(float value);
    }

    private interface IntConsumer {
        void accept(int value);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeManager.themeRes(this));
        super.onCreate(savedInstanceState);
        appliedTheme = ThemeManager.current(this);
        if (savedInstanceState != null) {
            selectedTabIndex = savedInstanceState.getInt("settings_tab", 0);
        }
        prefs = getSharedPreferences("opencode_voice", MODE_PRIVATE);
        providerStore = new ProviderStore(this);
        limits = RunLimits.load(this);
        mcpManager = new McpManager(this);
        commandStore = new PromptCommandStore(this);
        selectedMcp.clear();
        selectedMcp.addAll(prefs.getStringSet("mcpServers", Collections.emptySet()));
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener);

        buildUi();
        tts = new TtsManager(this, new TtsManager.Listener() {
            @Override
            public void onTtsStateChanged() {
                if (isFinishing() || isDestroyed()) return;
                updateTtsButtons();
            }

            @Override
            public void onSpeakingChanged(boolean speaking) {
                if (isFinishing() || isDestroyed()) return;
                updateTestVoiceUi(speaking);
            }
        });
        updateTtsButtons();
        updateSelectionButtons();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!appliedTheme.equals(ThemeManager.current(this))) {
            pendingTabScrollX = tabLayout == null ? -1 : tabLayout.getScrollX();
            recreate();
            return;
        }
        if (tts != null) tts.refresh();
        if (providerStore != null) providerStore.reload();
        loadConnectionInputs();
        updateSelectionButtons();
        applyModelParamsUi(activeProvider());
        refreshModelConfigIfNeeded();
        ModelDownloadManager.get().addListener(modelDownloadListener);
        updateTtsButtons();
        updateModelsUi();
        updateRoleStatus();
        updateMainPermissionsUi();
        updateLocationPermissionUi();
        refreshTerminalUi();
        if (selectedTabIndex == 8) {
            updateAnimationStyleUi();
            startAnimationPreview();
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(ThemeManager.background(this));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(12), dp(10), dp(20), dp(4));
        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        MaterialButton back = iconButton(R.drawable.ic_back);
        back.setContentDescription("Назад");
        back.setOnClickListener(v -> finish());
        titleRow.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView title = new TextView(this);
        title.setText("Настройки ассистента");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ThemeManager.color(this, R.color.text));
        title.setPadding(dp(4), 0, 0, 0);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(titleRow);

        statusText = new TextView(this);
        statusText.setText("Изменения сохраняются автоматически");
        statusText.setTextSize(12);
        statusText.setTextColor(ThemeManager.color(this, R.color.text_muted));
        statusText.setPadding(dp(52), 0, 0, dp(4));
        header.addView(statusText);

        tabLayout = new TabLayout(this);
        tabLayout.setTabMode(TabLayout.MODE_FIXED);
        tabLayout.setSelectedTabIndicatorColor(ThemeManager.color(this, R.color.primary));
        tabLayout.setSelectedTabIndicatorHeight(dp(3));
        tabLayout.setTabTextColors(ThemeManager.color(this, R.color.text_muted), ThemeManager.color(this, R.color.text));
        tabLayout.setBackgroundColor(0x00000000);
        if (pendingTabScrollX >= 0) {
            tabLayout.setAlpha(0f);
        }
        root.addView(tabLayout, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout pagesContainer = new FrameLayout(this);
        root.addView(pagesContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        buildModelPage(pagesContainer);
        buildChatPage(pagesContainer);
        buildVoicePage(pagesContainer);
        buildSystemPage(pagesContainer);
        buildStatsPage(pagesContainer);
        buildMcpPage(pagesContainer);
        buildDeveloperPage(pagesContainer);
        buildLimitsPage(pagesContainer);
        buildThemePage(pagesContainer);

        tabLayout.setTabMode(TabLayout.MODE_SCROLLABLE);
        tabLayout.addTab(tabLayout.newTab().setText("Модель"));
        tabLayout.addTab(tabLayout.newTab().setText("Чаты"));
        tabLayout.addTab(tabLayout.newTab().setText("Голос"));
        tabLayout.addTab(tabLayout.newTab().setText("Система"));
        tabLayout.addTab(tabLayout.newTab().setText("Статистика"));
        tabLayout.addTab(tabLayout.newTab().setText("Инструменты"));
        tabLayout.addTab(tabLayout.newTab().setText("Разработчик"));
        tabLayout.addTab(tabLayout.newTab().setText("Лимиты"));
        tabLayout.addTab(tabLayout.newTab().setText("Вид"));
        tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                selectedTabIndex = tab.getPosition();
                saveConnection();
                saveModelParams();
                showPage(tab.getPosition());
                if (tab.getPosition() == 0) refreshModelConfigIfNeeded();
                if (tab.getPosition() == 4) loadStats();
                if (tab.getPosition() == 5) {
                    refreshToolsList();
                    refreshMcpList();
                    refreshPermissionRules();
                }
                if (tab.getPosition() == 6) refreshTerminalUi();
                if (tab.getPosition() == 7) refreshLimitsUi();
                if (tab.getPosition() == 8) startAnimationPreview();
                else stopAnimationPreview();
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
                if (tab.getPosition() == 8) stopAnimationPreview();
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });

        setContentView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(0, bars.top, 0, Math.max(bars.bottom, ime.bottom));
            return insets;
        });
        int initialTab = Math.max(0, Math.min(tabLayout.getTabCount() - 1, selectedTabIndex));
        TabLayout.Tab tab = tabLayout.getTabAt(initialTab);
        if (tab != null) {
            tabLayout.selectTab(tab);
            tabLayout.setScrollPosition(initialTab, 0f, true);
        }
        tabLayout.post(() -> {
            if (pendingTabScrollX >= 0) {
                tabLayout.scrollTo(pendingTabScrollX, 0);
                pendingTabScrollX = -1;
                tabLayout.setAlpha(1f);
            } else {
                tabLayout.setScrollPosition(initialTab, 0f, true);
            }
        });
        showPage(initialTab);
    }

    private void buildModelPage(FrameLayout container) {
        LinearLayout content = newPage(container);
        content.addView(sectionTitle("Провайдер и модель"));
        MaterialCardView card = card();
        LinearLayout cardContent = cardContent(card);

        providerButton = secondaryButton("Провайдер: " + activeProvider().name);
        providerButton.setOnClickListener(v -> showProviderDialog());
        cardContent.addView(providerButton);

        providerEditButton = secondaryButton("Настроить провайдера");
        providerEditButton.setOnClickListener(v -> showProviderEditor(activeProvider(), false));
        cardContent.addView(providerEditButton);

        modelButton = secondaryButton("Модель: " + ProviderClient.displayModel(activeProvider()));
        modelButton.setOnClickListener(v -> fetchDirectModels());
        cardContent.addView(modelButton);

        cardContent.addView(muted("Провайдеров можно добавлять сколько угодно; активный используется для чата и инструментов."));
        content.addView(card);

        content.addView(sectionTitle("Модели помощников"));
        MaterialCardView rolesCard = card();
        LinearLayout roles = cardContent(rolesCard);
        roleExploreButton = secondaryButton("Помощник explore: как у агента");
        roleExploreButton.setOnClickListener(v ->
                showRoleModelDialog(AgentRoleStore.ROLE_EXPLORE));
        roles.addView(roleExploreButton);
        roleWriterButton = secondaryButton("Помощник writer: как у агента");
        roleWriterButton.setOnClickListener(v ->
                showRoleModelDialog(AgentRoleStore.ROLE_WRITER));
        roles.addView(roleWriterButton);
        roleCompactionButton = secondaryButton("Модель compaction: как у агента");
        roleCompactionButton.setOnClickListener(v ->
                showRoleModelDialog(AgentRoleStore.ROLE_COMPACTION));
        roles.addView(roleCompactionButton);
        roles.addView(muted("Если модель не задана, помощник использует модель активного агента. "
                + "«Авто» выбирает самую дешёвую модель с поддержкой инструментов; "
                + "для compaction инструменты не требуются."));
        content.addView(rolesCard);

        content.addView(sectionTitle("Параметры модели"));
        MaterialCardView paramsCard = card();
        LinearLayout params = cardContent(paramsCard);
        modelParamsHint = muted("");
        params.addView(modelParamsHint);

        reasoningButton = secondaryButton("Уровень размышлений: не задано");
        reasoningButton.setOnClickListener(v -> showReasoningDialog());
        params.addView(reasoningButton);

        temperatureSlider = addSlider(params, "Температура (temperature)", 0f, 1.5f, 0.05f,
                activeProvider().effectiveTemperature(prefs.getFloat("temperature", 0.3f)),
                2, value -> {
                    if (updatingModelControls) return;
                    activeProvider().temperature = value;
                    prefs.edit().putFloat("temperature", value).apply();
                    modelParamsDirty = true;
                });
        temperatureBlock = (View) temperatureSlider.getParent();
        params.addView(muted("Для коротких голосовых ответов обычно достаточно 0.2–0.5."));

        topPSlider = addSlider(params, "top_p", 0f, 1f, 0.01f,
                activeProvider().topP >= 0f ? activeProvider().topP : 1f, 2, value -> {
                    if (updatingModelControls) return;
                    activeProvider().topP = value;
                    modelParamsDirty = true;
                });
        topPBlock = (View) topPSlider.getParent();

        topKButton = secondaryButton("top_k: не задан");
        topKButton.setOnClickListener(v -> showTopKDialog());
        params.addView(topKButton);
        params.addView(muted("Показываются только параметры, которые сообщает конфиг выбранной модели. Названия уровней reasoning не переводятся. Если провайдер не принимает параметр вместе с инструментами, приложение повторит запрос без него."));
        content.addView(paramsCard);

        content.addView(sectionTitle("Подключение"));
        MaterialCardView connectionCard = card();
        LinearLayout connectionContent = cardContent(connectionCard);

        connectionProviderText = muted("");
        connectionContent.addView(connectionProviderText);

        TextInputLayout urlLayout = field("Базовый URL провайдера");
        urlInput = input(urlLayout, null);
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        connectionContent.addView(urlLayout);

        TextInputLayout tokenLayout = field("Ключ провайдера");
        tokenInput = input(tokenLayout, null);
        tokenInput.setSingleLine(true);
        tokenInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        connectionContent.addView(tokenLayout);

        checkButton = primaryButton("Проверить ключ и параметры модели");
        checkButton.setOnClickListener(v -> checkConnection());
        connectionContent.addView(checkButton);

        connectionText = new TextView(this);
        connectionText.setText("Проверка ещё не выполнялась");
        connectionText.setTextSize(13);
        connectionText.setTextColor(ThemeManager.color(this, R.color.text_muted));
        connectionText.setLineSpacing(dp(2), 1f);
        connectionText.setPadding(0, dp(10), 0, 0);
        connectionContent.addView(connectionText);
        connectionContent.addView(muted("Ключ API хранится на телефоне в зашифрованном виде (Android Keystore) и отправляется напрямую выбранному провайдеру."));
        connectionContent.addView(muted("Проверка использует GET /models. Если сервер не поддерживает список моделей, введите ID модели вручную."));
        content.addView(connectionCard);

        loadConnectionInputs();
        applyModelParamsUi(activeProvider());
    }

    private void buildChatPage(FrameLayout container) {
        LinearLayout content = newPage(container);
        content.addView(sectionTitle("Поведение чата"));
        MaterialCardView chatCard = card();
        LinearLayout chat = cardContent(chatCard);

        styleButton = secondaryButton("Стиль ответов: Обычный");
        styleButton.setOnClickListener(v -> showStyleDialog());
        chat.addView(styleButton);

        sessionOpenButton = secondaryButton("При открытии: последняя сессия");
        sessionOpenButton.setOnClickListener(v -> showSessionOpenDialog());
        chat.addView(sessionOpenButton);

        startScreenButton = secondaryButton("Стартовый экран: Голос");
        startScreenButton.setOnClickListener(v -> showStartScreenDialog());
        chat.addView(startScreenButton);

        chat.addView(muted("Стиль влияет на длину и тон ответов. Стартовый экран выбирается при запуске приложения; сессия — какая история откроется."));
        content.addView(chatCard);

        content.addView(sectionTitle("Инструкция ассистенту"));
        MaterialCardView instructionCard = card();
        LinearLayout instructionContent = cardContent(instructionCard);
        TextInputLayout layout = field("Ваши правила и предпочтения");
        instructionInput = input(layout, null);
        instructionInput.setText(prefs.getString("customInstruction", ""));
        instructionInput.setMinLines(4);
        instructionInput.setMaxLines(8);
        instructionInput.setGravity(Gravity.TOP | Gravity.START);
        instructionInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        instructionInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                prefs.edit().putString("customInstruction", s.toString().trim()).apply();
            }
        });
        instructionContent.addView(layout);
        instructionContent.addView(muted("Например: «Обращайся на ты», «Сначала предлагай краткий ответ», «Не используй англицизмы». Инструкция сохраняется автоматически."));
        content.addView(instructionCard);

        content.addView(sectionTitle("Команды"));
        MaterialCardView commandCard = card();
        LinearLayout commandContent = cardContent(commandCard);
        commandsContainer = new LinearLayout(this);
        commandsContainer.setOrientation(LinearLayout.VERTICAL);
        commandContent.addView(commandsContainer);
        MaterialButton addCommand = secondaryButton("Добавить команду");
        addCommand.setOnClickListener(v -> showCommandDialog(null));
        commandContent.addView(addCommand);
        commandContent.addView(muted("В чате введите /имя команды или выберите её в меню. Текст команды подставляется в запрос. Например: /перевод и текст."));
        content.addView(commandCard);
        refreshCommandsList();

        content.addView(sectionTitle("Вложения"));
        MaterialCardView filesCard = card();
        LinearLayout files = cardContent(filesCard);
        files.addView(muted("В чате можно прикрепить фото, текст, JSON, CSV или другой файл. Маленькие текстовые файлы передаются модели содержимым, большие — прикладываются как файл до 200 МБ; изображения передаются как изображения, для фото нужна модель с поддержкой vision."));
        content.addView(filesCard);

        content.addView(sectionTitle("Сессии"));
        MaterialCardView sessionCard = card();
        LinearLayout sessionContent = cardContent(sessionCard);
        sessionContent.addView(muted("Диалоги, история, создание, переименование и удаление — в меню на главном экране. Здесь выбирается только то, какая сессия открывается при запуске."));
        content.addView(sessionCard);

        updateChatButtons();
    }

    private void refreshCommandsList() {
        if (commandsContainer == null) return;
        commandsContainer.removeAllViews();
        List<PromptCommandStore.Command> commands = commandStore.list();
        if (commands.isEmpty()) {
            TextView empty = muted("Команд пока нет. Добавьте свою первую команду.");
            empty.setPadding(0, 0, 0, dp(4));
            commandsContainer.addView(empty);
            return;
        }
        for (PromptCommandStore.Command command : commands) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));
            LinearLayout text = new LinearLayout(this);
            text.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            name.setText("/" + command.name);
            name.setTextSize(14);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(ThemeManager.color(this, R.color.text));
            text.addView(name);
            TextView preview = new TextView(this);
            preview.setText(command.description.isEmpty()
                    ? command.prompt : command.description);
            preview.setTextSize(11);
            preview.setTextColor(ThemeManager.color(this, R.color.text_muted));
            preview.setMaxLines(2);
            text.addView(preview);
            row.addView(text, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView edit = new TextView(this);
            edit.setText("Изменить");
            edit.setTextSize(12);
            edit.setTypeface(Typeface.DEFAULT_BOLD);
            edit.setTextColor(ThemeManager.color(this, R.color.primary));
            edit.setPadding(dp(8), dp(4), dp(8), dp(4));
            edit.setOnClickListener(v -> showCommandDialog(command));
            row.addView(edit);
            TextView delete = new TextView(this);
            delete.setText("Удалить");
            delete.setTextSize(12);
            delete.setTextColor(ThemeManager.color(this, R.color.error));
            delete.setPadding(dp(8), dp(4), 0, dp(4));
            delete.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                    .setTitle("Удалить команду?")
                    .setMessage("/" + command.name)
                    .setPositiveButton("Удалить", (dialog, which) -> {
                        commandStore.delete(command.id);
                        refreshCommandsList();
                    })
                    .setNegativeButton("Отмена", null)
                    .show());
            row.addView(delete);
            commandsContainer.addView(row);
        }
    }

    private void showCommandDialog(PromptCommandStore.Command command) {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(8);
        content.setPadding(pad, pad, pad, 0);

        TextInputLayout nameLayout = field("Имя команды");
        TextInputEditText nameInput = input(nameLayout, null);
        nameInput.setSingleLine(true);
        nameLayout.setHint("Имя команды: буквы, цифры, _ и -");
        content.addView(nameLayout);

        TextInputLayout promptLayout = field("Текст команды");
        TextInputEditText promptInput = input(promptLayout, null);
        promptInput.setMinLines(4);
        promptInput.setMaxLines(8);
        promptInput.setGravity(Gravity.TOP | Gravity.START);
        promptInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        promptLayout.setHint("Что отправить модели");
        content.addView(promptLayout);

        TextInputLayout descriptionLayout = field("Описание (необязательно)");
        TextInputEditText descriptionInput = input(descriptionLayout, null);
        descriptionInput.setSingleLine(true);
        descriptionLayout.setHint("Короткое описание для окна команд");
        content.addView(descriptionLayout);

        if (command != null) {
            nameInput.setText(command.name);
            descriptionInput.setText(command.description);
            promptInput.setText(command.prompt);
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle(command == null ? "Новая команда" : "Изменить команду")
                .setView(content)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    String name = nameInput.getText() == null
                            ? "" : nameInput.getText().toString().trim();
                    String description = descriptionInput.getText() == null
                            ? "" : descriptionInput.getText().toString().trim();
                    String prompt = promptInput.getText() == null
                            ? "" : promptInput.getText().toString().trim();
                    if (name.isEmpty() || prompt.isEmpty()) {
                        toast("Укажите имя и текст команды");
                        return;
                    }
                    String nameError = PromptCommandStore.validateName(name);
                    if (!nameError.isEmpty()) {
                        toast(nameError);
                        return;
                    }
                    PromptCommandStore.Command existing = commandStore.find(name);
                    if (existing != null
                            && (command == null || !existing.id.equals(command.id))) {
                        toast("Команда /" + name + " уже существует");
                        return;
                    }
                    if (command == null) {
                        commandStore.add(name, description, prompt);
                    } else {
                        commandStore.update(command.id, name, description, prompt);
                    }
                    refreshCommandsList();
                    setStatus("Команда сохранена");
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showStyleDialog() {
        final String[] values = {"short", "default", "detailed", "friendly", "business", "creative"};
        final String[] labels = {"Кратко", "Обычный", "Подробно", "Дружелюбно", "Деловой", "Креативно"};
        String current = prefs.getString("responseStyle", "default");
        int selected = 1;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(current)) selected = i;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Стиль ответов")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    prefs.edit().putString("responseStyle", values[which]).apply();
                    updateChatButtons();
                    dialog.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showSessionOpenDialog() {
        final String[] values = {"last", "new"};
        final String[] labels = {"Последняя сессия", "Новая сессия"};
        String current = prefs.getString("sessionOpenMode", "last");
        int selected = "new".equals(current) ? 1 : 0;
        new MaterialAlertDialogBuilder(this)
                .setTitle("Какую сессию открывать")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    prefs.edit().putString("sessionOpenMode", values[which]).apply();
                    updateChatButtons();
                    dialog.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showStartScreenDialog() {
        final String[] values = {"voice", "chat"};
        final String[] labels = {"Голос", "Чат"};
        String current = prefs.getString("startScreen", "voice");
        int selected = "chat".equals(current) ? 1 : 0;
        new MaterialAlertDialogBuilder(this)
                .setTitle("Стартовый экран")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    prefs.edit().putString("startScreen", values[which]).apply();
                    updateChatButtons();
                    setStatus("Стартовый экран: " + labels[which]);
                    dialog.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void updateChatButtons() {
        if (styleButton == null) return;
        String style = prefs.getString("responseStyle", "default");
        String styleLabel = switch (style) {
            case "short" -> "Кратко";
            case "detailed" -> "Подробно";
            case "friendly" -> "Дружелюбно";
            case "business" -> "Деловой";
            case "creative" -> "Креативно";
            default -> "Обычный";
        };
        styleButton.setText("Стиль ответов: " + styleLabel);
        sessionOpenButton.setText("При открытии: "
                + ("new".equals(prefs.getString("sessionOpenMode", "last")) ? "новая сессия" : "последняя сессия"));
        startScreenButton.setText("Стартовый экран: "
                + ("chat".equals(prefs.getString("startScreen", "voice")) ? "Чат" : "Голос"));
    }

    private void applyModelParamsUi(ProviderStore.Provider provider) {
        if (reasoningButton == null || temperatureBlock == null || topPBlock == null
                || topKButton == null || modelParamsHint == null) {
            return;
        }
        if (provider == null) provider = activeProvider();
        updatingModelControls = true;
        try {
            boolean known = provider.modelConfigKnown;
            boolean hasReasoning = provider.supportsReasoning
                    && !provider.reasoningEfforts().isEmpty();
            boolean showTemperature = known && provider.supportsTemperature;
            boolean showTopP = known && provider.supportsTopP;
            boolean showTopK = known && provider.supportsTopK;

            reasoningButton.setVisibility(hasReasoning ? View.VISIBLE : View.GONE);
            reasoningButton.setText("Уровень размышлений: "
                    + (provider.reasoningEffort == null || provider.reasoningEffort.isEmpty()
                    ? "не задано" : provider.reasoningEffort));
            temperatureBlock.setVisibility(showTemperature ? View.VISIBLE : View.GONE);
            topPBlock.setVisibility(showTopP ? View.VISIBLE : View.GONE);
            topKButton.setVisibility(showTopK ? View.VISIBLE : View.GONE);

            if (showTemperature) {
                setSliderValue(temperatureSlider,
                        provider.effectiveTemperature(prefs.getFloat("temperature", 0.3f)));
            }
            if (showTopP) {
                setSliderValue(topPSlider, provider.topP >= 0f ? provider.topP : 1f);
            }
            topKButton.setText("top_k: " + (provider.topK > 0
                    ? String.valueOf(provider.topK) : "не задан"));
            String priceText = provider.priceKnown
                    ? String.format(Locale.US,
                    "\nЦена: $%.2f вход / $%.2f выход за 1M токенов",
                    provider.inputPrice, provider.outputPrice)
                    : "";

            if (!known) {
                if (provider.key == null || provider.key.trim().isEmpty()
                        || ProviderClient.apiModel(provider).isEmpty()) {
                    modelParamsHint.setText("Добавьте ключ и выберите модель, чтобы загрузить параметры.");
                } else if (modelConfigLoading) {
                    modelParamsHint.setText("Загружаю конфиг модели…");
                } else if (!modelConfigError.isEmpty()) {
                    modelParamsHint.setText("Конфиг не загружен: " + modelConfigError);
                } else if (provider.modelConfigChecked) {
                    modelParamsHint.setText("Провайдер не сообщает параметры для этой модели.");
                } else {
                    modelParamsHint.setText("Параметры модели ещё не загружены.");
                }
            } else if (!hasReasoning && !showTemperature && !showTopP && !showTopK) {
                modelParamsHint.setText("У этой модели нет настраиваемых параметров в конфиге."
                        + priceText);
            } else {
                String label = provider.modelName == null || provider.modelName.isEmpty()
                        ? ProviderClient.displayModel(provider) : provider.modelName;
                modelParamsHint.setText("Конфиг модели: " + label + priceText);
            }
        } finally {
            updatingModelControls = false;
        }
    }

    private void setSliderValue(Slider slider, float value) {
        if (slider == null) return;
        float from = slider.getValueFrom();
        float to = slider.getValueTo();
        float step = slider.getStepSize();
        float clamped = Math.max(from, Math.min(to, value));
        if (step > 0f) {
            clamped = Math.round((clamped - from) / step) * step + from;
        }
        slider.setValue(Math.max(from, Math.min(to, clamped)));
    }

    private void showReasoningDialog() {
        ProviderStore.Provider provider = activeProvider();
        final List<String> efforts = provider.reasoningEfforts();
        if (efforts.isEmpty()) return;
        final String[] labels = new String[efforts.size() + 1];
        labels[0] = "не задавать";
        int selected = 0;
        for (int i = 0; i < efforts.size(); i++) {
            labels[i + 1] = efforts.get(i);
            if (efforts.get(i).equals(provider.reasoningEffort)) selected = i + 1;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("reasoning_effort")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    provider.reasoningEffort = which == 0 ? "" : efforts.get(which - 1);
                    providerStore.update(provider);
                    modelParamsDirty = false;
                    updateSelectionButtons();
                    applyModelParamsUi(provider);
                    setStatus("reasoning_effort: "
                            + (provider.reasoningEffort.isEmpty()
                            ? "не задано" : provider.reasoningEffort));
                    dialog.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showTopKDialog() {
        ProviderStore.Provider provider = activeProvider();
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(4), dp(20), dp(16));
        TextInputLayout layout = field("top_k (целое число, 0 — не задавать)");
        TextInputEditText input = input(layout, null);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setText(provider.topK > 0 ? String.valueOf(provider.topK) : "0");
        form.addView(layout);
        new MaterialAlertDialogBuilder(this)
                .setTitle("top_k")
                .setView(form)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    String raw = input.getText() == null ? "" : input.getText().toString().trim();
                    int value;
                    try {
                        value = raw.isEmpty() ? 0 : Integer.parseInt(raw);
                    } catch (Exception e) {
                        toast("Введите целое число");
                        return;
                    }
                    if (value < 0) {
                        toast("top_k не может быть отрицательным");
                        return;
                    }
                    provider.topK = value;
                    providerStore.update(provider);
                    modelParamsDirty = false;
                    updateSelectionButtons();
                    applyModelParamsUi(provider);
                    setStatus("top_k: " + (value > 0 ? String.valueOf(value) : "не задан"));
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void saveModelParams() {
        if (!modelParamsDirty) return;
        providerStore.save();
        modelParamsDirty = false;
    }

    private void refreshModelConfigIfNeeded() {
        ProviderStore.Provider provider = activeProvider();
        if (provider == null || !provider.hasKey()
                || ProviderClient.apiModel(provider).isEmpty()
                || ProviderClient.normalizeBaseUrl(provider.baseUrl).isEmpty()
                || (provider.modelConfigChecked
                && (provider.priceKnown || !ProviderClient.hasModelCatalog(provider)))
                || modelConfigLoading) {
            applyModelParamsUi(provider);
            return;
        }
        final String requestedModel = ProviderClient.apiModel(provider);
        modelConfigLoading = true;
        modelConfigError = "";
        applyModelParamsUi(provider);
        executor.execute(() -> {
            List<ProviderClient.ModelInfo> models;
            try {
                models = ProviderClient.listModelInfo(provider);
            } catch (Exception e) {
                final String message = ProviderClient.friendlyError(e, provider.name);
                runOnUiThread(() -> {
                    modelConfigLoading = false;
                    modelConfigError = message;
                    applyModelParamsUi(provider);
                });
                return;
            }
            ProviderClient.ModelInfo found = null;
            for (ProviderClient.ModelInfo info : models) {
                if (requestedModel.equals(info.id)) {
                    found = info;
                    break;
                }
            }
            final ProviderClient.ModelInfo selected = found;
            runOnUiThread(() -> {
                modelConfigLoading = false;
                modelConfigError = "";
                if (providerStore.get(provider.id) == null) {
                    applyModelParamsUi(activeProvider());
                    return;
                }
                if (!requestedModel.equals(ProviderClient.apiModel(provider))) {
                    applyModelParamsUi(provider);
                    return;
                }
                if (selected != null) {
                    provider.applyModelConfig(selected);
                } else {
                    provider.clearModelConfig(true);
                }
                providerStore.update(provider);
                updateSelectionButtons();
                applyModelParamsUi(provider);
            });
        });
    }

    private void buildVoicePage(FrameLayout container) {
        LinearLayout content = newPage(container);
        content.addView(muted("Распознавание и озвучивание работают локально офлайн после загрузки моделей. Без них доступны Android-распознавание (экономный способ), Android TTS и провайдерские STT/TTS. Модели провайдерских STT/TTS выбираются из /models по типу transcription/speech, голоса — из конфига модели или встроенного списка; если ничего не найдено, можно ввести вручную."));

        content.addView(sectionTitle("Офлайн-модели"));
        MaterialCardView modelsCard = card();
        LinearLayout modelsContent = cardContent(modelsCard);
        modelsStatusText = muted("");
        modelsContent.addView(modelsStatusText);
        modelsProgressBar = new LinearProgressIndicator(this);
        modelsProgressBar.setMax(1000);
        modelsProgressBar.setVisibility(View.GONE);
        modelsProgressBar.setIndicatorColor(ThemeManager.color(this, R.color.primary));
        modelsProgressBar.setTrackCornerRadius(dp(4));
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progressParams.topMargin = dp(6);
        modelsContent.addView(modelsProgressBar, progressParams);
        modelsProgressText = muted("");
        modelsContent.addView(modelsProgressText);
        modelsDownloadButton = secondaryButton("Скачать модели");
        modelsDownloadButton.setOnClickListener(v -> {
            ModelDownloadManager.get().start(this);
            updateModelsUi();
            setStatus("Загрузка моделей...");
        });
        modelsContent.addView(modelsDownloadButton);
        modelsCancelButton = secondaryButton("Отменить загрузку");
        modelsCancelButton.setOnClickListener(v -> {
            if (ModelDownloadManager.get().isRunning()) {
                ModelDownloadManager.get().cancel(this);
                setStatus("Загрузка отменена");
            }
            updateModelsUi();
        });
        modelsContent.addView(modelsCancelButton);
        modelsDeleteButton = secondaryButton("Удалить скачанные модели");
        modelsDeleteButton.setOnClickListener(v -> confirmDeleteModels());
        modelsContent.addView(modelsDeleteButton);
        modelsRecommendedGroup = new LinearLayout(this);
        modelsRecommendedGroup.setOrientation(LinearLayout.VERTICAL);
        TextView recommendedLabel = new TextView(this);
        recommendedLabel.setText("Рекомендуемые опции после загрузки моделей:");
        recommendedLabel.setTextSize(13);
        recommendedLabel.setTypeface(Typeface.DEFAULT_BOLD);
        recommendedLabel.setTextColor(ThemeManager.color(this, R.color.text));
        recommendedLabel.setPadding(0, dp(8), 0, 0);
        modelsRecommendedGroup.addView(recommendedLabel);
        sttRecommendedButton = secondaryButton("Распознавание: Vosk + GigaAM");
        sttRecommendedButton.setOnClickListener(v -> useRecommendedStt());
        modelsRecommendedGroup.addView(sttRecommendedButton);
        ttsRecommendedButton = secondaryButton("Озвучивание: Silero v5.6");
        ttsRecommendedButton.setOnClickListener(v -> useRecommendedTts());
        modelsRecommendedGroup.addView(ttsRecommendedButton);
        modelsContent.addView(modelsRecommendedGroup);
        content.addView(modelsCard);
        updateModelsUi();

        content.addView(sectionTitle("Распознавание речи"));
        MaterialCardView sttCard = card();
        LinearLayout sttContent = cardContent(sttCard);

        sttSourceButton = secondaryButton("Распознавание: Локально (Vosk + GigaAM)");
        sttSourceButton.setOnClickListener(v -> showSttSourceDialog());
        sttContent.addView(sttSourceButton);

        localDecoderButton = secondaryButton("");
        updateLocalDecoderButton();
        localDecoderButton.setOnClickListener(v -> showLocalDecoderDialog());
        sttContent.addView(localDecoderButton);

        sttProviderModelButton = secondaryButton("Модель STT: не задана");
        sttProviderModelButton.setOnClickListener(v -> showProviderSpeechModelDialog(true));
        sttContent.addView(sttProviderModelButton);

        speechRouteText = muted("");
        sttContent.addView(speechRouteText);
        sttContent.addView(muted("Провайдерское STT использует OpenAI-совместимый /audio/transcriptions. Если оно выключено или недоступно, работает локальное распознавание Vosk + GigaAM (когда модели загружены), иначе — Android-распознавание: Vosk даёт быстрые частичные результаты и определяет конец фразы, а декодер выбирает финальную расшифровку."));
        sttContent.addView(muted("GigaAM v3 точнее и ставит пунктуацию, но требует больше памяти и процессора (~215 МБ модели). «Только Vosk» — лёгкий режим для слабых телефонов: быстрее и экономичнее, без загрузки модели GigaAM."));
        content.addView(sttCard);

        LinearLayout endpointSection = new LinearLayout(this);
        endpointSection.setOrientation(LinearLayout.VERTICAL);
        endpointSection.addView(sectionTitle("Окончание речи"));
        smartEndpointSection = endpointSection;
        MaterialCardView pauseCard = card();
        LinearLayout pauseContent = cardContent(pauseCard);
        smartEndpointSwitch = new SwitchMaterial(this);
        smartEndpointSwitch.setText("Умное завершение речи");
        smartEndpointSwitch.setTextSize(14);
        smartEndpointSwitch.setChecked(SpeechInput.smartEndpoint(this));
        smartEndpointSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            prefs.edit().putBoolean(SpeechInput.PREF_SMART_ENDPOINT, checked).apply();
            updateEndpointUi();
            setStatus("Умное завершение речи " + (checked ? "включено" : "выключено"));
        });
        pauseContent.addView(smartEndpointSwitch);
        pauseContent.addView(muted("Само определяет конец фразы: Vosk подтверждает завершение, короткая пауза ~1 с (для незаконченной мысли — до ~2.5 с)."));
        voicePauseBlock = new LinearLayout(this);
        voicePauseBlock.setOrientation(LinearLayout.VERTICAL);
        voicePauseButton = secondaryButton("");
        updateVoicePauseButton();
        voicePauseButton.setOnClickListener(v -> showVoicePauseDialog());
        voicePauseBlock.addView(voicePauseButton);
        voicePauseBlock.addView(muted("Фиксированная пауза используется, когда умное завершение выключено. По умолчанию 8 секунд."));
        pauseContent.addView(voicePauseBlock);
        endpointSection.addView(pauseCard);
        updateEndpointUi();
        content.addView(endpointSection);

        content.addView(sectionTitle("Озвучивание ответов"));
        MaterialCardView ttsCard = card();
        LinearLayout ttsContent = cardContent(ttsCard);

        ttsSourceButton = secondaryButton("Озвучивание: Локальная нейросеть");
        ttsSourceButton.setOnClickListener(v -> showTtsSourceDialog());
        ttsContent.addView(ttsSourceButton);

        ttsProviderModelButton = secondaryButton("Модель TTS: не задана");
        ttsProviderModelButton.setOnClickListener(v -> showProviderSpeechModelDialog(false));
        ttsContent.addView(ttsProviderModelButton);

        ttsProviderVoiceButton = secondaryButton("Голос TTS: не задан");
        ttsProviderVoiceButton.setOnClickListener(v -> showProviderTtsVoiceDialog());
        ttsContent.addView(ttsProviderVoiceButton);

        localTtsGroup = new LinearLayout(this);
        localTtsGroup.setOrientation(LinearLayout.VERTICAL);
        localVoiceButton = secondaryButton("Голос: Ксения · женский · нейросеть Silero v5.6");
        localVoiceButton.setOnClickListener(v -> showLocalTtsVoiceDialog());
        localTtsGroup.addView(localVoiceButton);
        ttsContent.addView(localTtsGroup);

        androidTtsGroup = new LinearLayout(this);
        androidTtsGroup.setOrientation(LinearLayout.VERTICAL);

        ttsEngineButton = secondaryButton("Android-движок: системный");
        ttsEngineButton.setOnClickListener(v -> showTtsEngineDialog());
        androidTtsGroup.addView(ttsEngineButton);

        ttsVoiceButton = secondaryButton("Android-голос: системный");
        ttsVoiceButton.setOnClickListener(v -> showVoiceDialog());
        androidTtsGroup.addView(ttsVoiceButton);
        ttsContent.addView(androidTtsGroup);

        ttsRateSlider = addSlider(ttsContent, "Скорость речи", 0.5f, 1.5f, 0.05f,
                initialTtsRate(), 1, value -> {
                    if (updatingTtsRate) return;
                    if (TtsManager.SOURCE_LOCAL.equals(currentTtsSource())) {
                        prefs.edit().putFloat(LocalTts.PREF_RATE, value).apply();
                        if (tts != null) tts.setLocalRate(value);
                    } else {
                        prefs.edit().putFloat("ttsRate", value).apply();
                        if (tts != null) tts.setRate(value);
                    }
                });
        ttsRateBlock = (View) ttsRateSlider.getParent();
        Slider pitchSlider = addSlider(ttsContent, "Высота голоса (Android)", 0.5f, 1.5f, 0.05f,
                prefs.getFloat("ttsPitch", 1.0f), 1, value -> {
                    if (tts != null) tts.setPitch(value);
                });
        ttsPitchBlock = (View) pitchSlider.getParent();

        testVoiceWave = new AudioWaveView(this);
        testVoiceWave.setWaveColor(ThemeManager.color(this, R.color.primary));
        LinearLayout.LayoutParams waveParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        waveParams.topMargin = dp(10);
        waveParams.bottomMargin = dp(4);
        ttsContent.addView(testVoiceWave, waveParams);

        testVoiceButton = secondaryButton("Проверить голос");
        testVoiceButton.setOnClickListener(v -> testVoice());
        ttsContent.addView(testVoiceButton);

        ttsRouteText = muted("");
        ttsContent.addView(ttsRouteText);
        ttsContent.addView(muted("Локальные нейросети Silero v5.6 и Piper работают офлайн на русских голосах после загрузки моделей. Провайдерское TTS использует OpenAI-совместимый /audio/speech. Если выбранный источник недоступен или вернул ошибку, приложение автоматически озвучит ответ через Android TTS."));
        content.addView(ttsCard);

        content.addView(sectionTitle("Субтитры голосового режима"));
        MaterialCardView subtitleStyleCard = card();
        LinearLayout subtitleStyleContent = cardContent(subtitleStyleCard);
        subtitleStyleButton = secondaryButton("");
        updateSubtitleStyleButton();
        subtitleStyleButton.setOnClickListener(v -> showSubtitleStyleDialog());
        subtitleStyleContent.addView(subtitleStyleButton);
        subtitleStyleContent.addView(muted("Блок текста показывает окно до 5 строк: старые строки плавно уходят по мере озвучки, новые появляются. Бегущая строка показывает одну строку, которая прокручивается и подсвечивает текущее слово."));
        content.addView(subtitleStyleCard);

        content.addView(sectionTitle("Звук и вибрация"));
        MaterialCardView feedbackCard = card();
        LinearLayout feedbackContent = cardContent(feedbackCard);
        micSoundSwitch = new SwitchMaterial(this);
        micSoundSwitch.setText("Звук при активации микрофона");
        micSoundSwitch.setTextSize(14);
        micSoundSwitch.setChecked(VoiceFeedback.soundEnabled(this));
        micSoundSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            VoiceFeedback.setSoundEnabled(this, checked);
            setStatus("Звук микрофона " + (checked ? "включён" : "выключен"));
        });
        feedbackContent.addView(micSoundSwitch);
        micVibrationSwitch = new SwitchMaterial(this);
        micVibrationSwitch.setText("Вибрация при старте и отмене");
        micVibrationSwitch.setTextSize(14);
        micVibrationSwitch.setChecked(VoiceFeedback.vibrationEnabled(this));
        micVibrationSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            VoiceFeedback.setVibrationEnabled(this, checked);
            setStatus("Вибрация микрофона " + (checked ? "включена" : "выключена"));
        });
        feedbackContent.addView(micVibrationSwitch);
        feedbackContent.addView(muted("Короткий звук и вибрация при старте прослушивания и отмене. Звук по умолчанию выключен, вибрация — включена."));
        content.addView(feedbackCard);

        content.addView(sectionTitle("Голосовые подтверждения"));
        MaterialCardView permissionVoiceCard = card();
        LinearLayout permissionVoiceContent = cardContent(permissionVoiceCard);
        LinearLayout permissionVoiceRow = new LinearLayout(this);
        permissionVoiceRow.setOrientation(LinearLayout.HORIZONTAL);
        permissionVoiceRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout permissionVoiceText = new LinearLayout(this);
        permissionVoiceText.setOrientation(LinearLayout.VERTICAL);
        TextView permissionVoiceTitle = new TextView(this);
        permissionVoiceTitle.setText("Озвучивать разрешения");
        permissionVoiceTitle.setTextSize(15);
        permissionVoiceTitle.setTypeface(Typeface.DEFAULT_BOLD);
        permissionVoiceTitle.setTextColor(ThemeManager.color(this, R.color.text));
        permissionVoiceText.addView(permissionVoiceTitle);
        TextView permissionVoiceSub = new TextView(this);
        permissionVoiceSub.setText("Запрос озвучивается, ответ можно сказать голосом");
        permissionVoiceSub.setTextSize(12);
        permissionVoiceSub.setTextColor(ThemeManager.color(this, R.color.text_muted));
        permissionVoiceSub.setPadding(0, dp(2), 0, 0);
        permissionVoiceText.addView(permissionVoiceSub);
        permissionVoiceRow.addView(permissionVoiceText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        SwitchMaterial permissionVoiceToggle = new SwitchMaterial(this);
        permissionVoiceToggle.setChecked(
                prefs.getBoolean(PermissionManager.PREF_VOICE_PROMPT, false));
        permissionVoiceToggle.setContentDescription("Озвучивать разрешения");
        permissionVoiceToggle.setOnCheckedChangeListener((buttonView, checked) -> {
            prefs.edit().putBoolean(PermissionManager.PREF_VOICE_PROMPT, checked).apply();
            setStatus(checked ? "Голосовые подтверждения включены"
                    : "Голосовые подтверждения выключены");
        });
        permissionVoiceRow.addView(permissionVoiceToggle);
        permissionVoiceContent.addView(permissionVoiceRow);
        permissionVoiceContent.addView(muted("Если выключено, запрос показывается только диалогом или уведомлением с кнопками. По умолчанию выключено."));
        content.addView(permissionVoiceCard);
        updateInputButtons();
    }

    private void updateModelsUi() {
        if (modelsStatusText == null) return;
        ModelDownloadManager manager = ModelDownloadManager.get();
        boolean running = manager.isRunning();
        boolean installed = LocalModels.isAllInstalled(this);
        ModelDownloadManager.State state = manager.getState();
        if (modelsDownloadWasRunning && !running) {
            if (installed) setStatus("Модели загружены");
            else if (state == ModelDownloadManager.State.FAILED) {
                setStatus("Ошибка загрузки моделей");
            }
        }
        modelsDownloadWasRunning = running;
        if (running) {
            boolean extracting = state == ModelDownloadManager.State.EXTRACTING;
            modelsStatusText.setText(extracting ? "Распаковка моделей…" : "Загрузка моделей…");
            modelsProgressBar.setVisibility(View.VISIBLE);
            modelsProgressText.setVisibility(View.VISIBLE);
            long total = manager.getTotalBytes();
            long done = manager.getProgressBytes();
            if (extracting) {
                modelsProgressBar.setProgressCompat(1000, true);
                modelsProgressText.setText("100% · " + formatMb(total)
                        + " МБ · распаковка Vosk");
            } else if (total <= 0L) {
                modelsProgressBar.setProgressCompat(0, false);
                modelsProgressText.setText("Подготовка загрузки…");
            } else {
                int progress = (int) Math.max(0L, Math.min(1000L, done * 1000L / total));
                int percent = (int) Math.max(0L, Math.min(100L, done * 100L / total));
                modelsProgressBar.setProgressCompat(progress, true);
                String label = manager.getCurrentLabel();
                modelsProgressText.setText(percent + "% · " + formatMb(done)
                        + " из " + formatMb(total) + " МБ"
                        + (label.isEmpty() ? "" : " · " + label));
            }
            modelsDownloadButton.setVisibility(View.GONE);
            modelsCancelButton.setVisibility(View.VISIBLE);
            modelsDeleteButton.setVisibility(View.GONE);
            modelsRecommendedGroup.setVisibility(View.GONE);
            return;
        }
        modelsProgressBar.setVisibility(View.GONE);
        modelsProgressText.setVisibility(View.GONE);
        modelsCancelButton.setVisibility(View.GONE);
        boolean failed = state == ModelDownloadManager.State.FAILED;
        boolean anyFiles = LocalModels.hasAnyModelFiles(this);
        if (installed) {
            String status = "Модели загружены: Vosk + GigaAM, Silero v5.6 и Piper (4 голоса).";
            if (failed) {
                status += " Не удалось завершить служебные файлы: "
                        + (manager.getErrorMessage().isEmpty()
                        ? "неизвестная ошибка" : manager.getErrorMessage()) + ".";
            }
            modelsStatusText.setText(status);
            modelsDownloadButton.setVisibility(failed ? View.VISIBLE : View.GONE);
            if (failed) modelsDownloadButton.setText("Повторить загрузку");
            modelsDeleteButton.setVisibility(View.VISIBLE);
            boolean showStt = LocalModels.isVoskInstalled(this)
                    && LocalModels.isGigaAmInstalled(this);
            boolean showTts = LocalModels.isSileroInstalled(this);
            if (sttRecommendedButton != null) {
                sttRecommendedButton.setVisibility(showStt ? View.VISIBLE : View.GONE);
            }
            if (ttsRecommendedButton != null) {
                ttsRecommendedButton.setVisibility(showTts ? View.VISIBLE : View.GONE);
            }
            if (modelsRecommendedGroup != null) {
                modelsRecommendedGroup.setVisibility(
                        (showStt || showTts) ? View.VISIBLE : View.GONE);
            }
            return;
        }
        if (failed) {
            modelsStatusText.setText("Не удалось загрузить модели: "
                    + (manager.getErrorMessage().isEmpty()
                    ? "неизвестная ошибка" : manager.getErrorMessage())
                    + ". Загрузку можно повторить — она продолжится с места остановки.");
        } else if (anyFiles) {
            modelsStatusText.setText("Модели загружены частично. Скачайте оставшиеся файлы "
                    + "для офлайн-распознавания Vosk + GigaAM и генерации Silero v5.6.");
        } else {
            modelsStatusText.setText("Модели не загружены. Скачайте офлайн-модели для "
                    + "улучшенного распознавания (Vosk + GigaAM), генерации Silero v5.6 "
                    + "и голосов Piper.");
        }
        modelsDownloadButton.setText((failed || anyFiles ? "Продолжить загрузку" : "Скачать модели")
                + " (≈ " + formatMb(ModelCatalog.totalDownloadBytes()) + " МБ)");
        modelsDownloadButton.setVisibility(View.VISIBLE);
        modelsDeleteButton.setVisibility(anyFiles ? View.VISIBLE : View.GONE);
        if (modelsRecommendedGroup != null) modelsRecommendedGroup.setVisibility(View.GONE);
    }

    private static String formatMb(long bytes) {
        return String.valueOf(Math.max(0L, Math.round(bytes / (1024.0 * 1024.0))));
    }

    private void confirmDeleteModels() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Удалить скачанные модели?")
                .setMessage("Будут удалены Vosk, GigaAM, Silero v5.6 и голоса Piper. "
                        + "Их можно будет скачать снова в любой момент.")
                .setPositiveButton("Удалить", (dialog, which) -> deleteDownloadedModels())
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void deleteDownloadedModels() {
        if (tts != null && TtsManager.SOURCE_LOCAL.equals(tts.getSource())) {
            tts.selectSource(TtsManager.SOURCE_ANDROID);
        } else if (TtsManager.SOURCE_LOCAL.equals(prefs.getString("ttsSource", ""))) {
            prefs.edit().putString("ttsSource", TtsManager.SOURCE_ANDROID).apply();
        }
        if (SpeechInput.SOURCE_LOCAL.equals(prefs.getString(SpeechInput.PREF_SOURCE, ""))) {
            prefs.edit().putString(SpeechInput.PREF_SOURCE, SpeechInput.SOURCE_ANDROID).apply();
        }
        ModelDownloadManager.get().deleteAll(this);
        if (tts != null) tts.refresh();
        updateModelsUi();
        updateInputButtons();
        updateTtsButtons();
        setStatus("Скачанные модели удалены");
    }

    private void useRecommendedStt() {
        if (!LocalModels.isVoskInstalled(this) || !LocalModels.isGigaAmInstalled(this)) {
            setStatus("Сначала скачайте модели");
            return;
        }
        ProviderStore.Provider provider = activeProvider();
        if (provider != null && provider.supportsStt) {
            provider.supportsStt = false;
            providerStore.update(provider);
        }
        prefs.edit()
                .putString(SpeechInput.PREF_SOURCE, SpeechInput.SOURCE_LOCAL)
                .putString(SpeechInput.PREF_LOCAL_DECODER, SpeechInput.LOCAL_DECODER_GIGAAM)
                .apply();
        GigaAsr.warmUp(getApplicationContext());
        updateInputButtons();
        setStatus("Распознавание: Vosk + GigaAM");
    }

    private void useRecommendedTts() {
        if (!LocalModels.isSileroInstalled(this)) {
            setStatus("Сначала скачайте модели");
            return;
        }
        LocalTts.Voice current = LocalTts.findVoice(
                prefs.getString(LocalTts.PREF_VOICE, LocalTts.DEFAULT_VOICE));
        final LocalTts.Voice voice = LocalTts.ENGINE_SILERO.equals(current.engine)
                ? current : LocalTts.findVoice(LocalTts.DEFAULT_VOICE);
        ProviderStore.Provider provider = activeProvider();
        if (provider != null && provider.supportsTts) {
            provider.supportsTts = false;
            providerStore.update(provider);
        }
        if (tts != null) {
            tts.selectLocalVoice(voice.id);
            tts.selectSource(TtsManager.SOURCE_LOCAL);
        } else {
            LocalTts.saveVoice(this, voice.id);
            prefs.edit().putString("ttsSource", TtsManager.SOURCE_LOCAL).apply();
        }
        updateInputButtons();
        updateTtsButtons();
        setStatus("Озвучивание: Silero v5.6 · " + voice.label);
    }

    private void updateVoicePauseButton() {
        if (voicePauseButton == null) return;
        long seconds = SpeechInput.pauseMs(this) / 1000L;
        voicePauseButton.setText("Пауза перед отправкой: " + seconds + " с");
    }

    private void updateEndpointUi() {
        boolean localActive = SpeechInput.SOURCE_LOCAL.equals(
                SpeechInput.selectedSource(this))
                && SpeechInput.localModelsAvailable(this);
        if (smartEndpointSection != null) {
            smartEndpointSection.setVisibility(localActive ? View.VISIBLE : View.GONE);
        }
        boolean smart = smartEndpointSwitch == null
                ? SpeechInput.smartEndpoint(this) : smartEndpointSwitch.isChecked();
        if (voicePauseBlock != null) {
            voicePauseBlock.setVisibility(smart ? View.GONE : View.VISIBLE);
        }
        updateVoicePauseButton();
    }

    private void updateLocalDecoderButton() {
        if (localDecoderButton == null) return;
        boolean giga = SpeechInput.useGigaAm(this);
        localDecoderButton.setText("Декодер речи: "
                + (giga ? "GigaAM v3 (высокое качество)" : "только Vosk (лёгкий режим)"));
    }

    private String localRecognitionLabel() {
        return SpeechInput.useGigaAm(this)
                ? "Локально (Vosk + GigaAM)" : "Локально (Vosk, лёгкий режим)";
    }

    private String localRecognitionSummary() {
        return SpeechInput.useGigaAm(this)
                ? "локальный Vosk (частичные результаты и конец фразы) + GigaAM v3 (финальный декодер)"
                : "локальный Vosk в лёгком режиме (без GigaAM)";
    }

    private void showLocalDecoderDialog() {
        if (!LocalModels.isVoskInstalled(this) || !LocalModels.isGigaAmInstalled(this)) {
            setStatus("Сначала скачайте модели");
            return;
        }
        String[] labels = {
                "GigaAM v3 + Vosk · высокое качество",
                "Только Vosk · лёгкий режим для слабых телефонов"
        };
        int selected = SpeechInput.useGigaAm(this) ? 0 : 1;
        new MaterialAlertDialogBuilder(this)
                .setTitle("Декодер локальной речи")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    boolean giga = which == 0;
                    prefs.edit().putString(SpeechInput.PREF_LOCAL_DECODER,
                            giga ? SpeechInput.LOCAL_DECODER_GIGAAM
                                    : SpeechInput.LOCAL_DECODER_VOSK).apply();
                    updateLocalDecoderButton();
                    updateInputButtons();
                    if (giga) {
                        GigaAsr.warmUp(getApplicationContext());
                        setStatus("Декодер речи: GigaAM v3 (высокое качество)");
                    } else {
                        GigaAsr.disable(getApplicationContext());
                        setStatus("Декодер речи: только Vosk (лёгкий режим)");
                    }
                    dialog.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void updateAnimationStyleUi() {
        String style = VoiceAnimationPreferences.get(this);
        int index = VoiceAnimationPreferences.indexOf(style);
        if (index < 0) index = 0;
        if (animationStyleButton != null) {
            animationStyleButton.setText("Стиль анимации: "
                    + VoiceAnimationPreferences.displayName(style));
        }
        if (animationStyleSummary != null) {
            animationStyleSummary.setText(VoiceAnimationPreferences.nameAt(index) + " — "
                    + VoiceAnimationPreferences.descriptionAt(index));
        }
        if (animationPreviewOrb != null) animationPreviewOrb.setAnimationStyle(style);
        if (animationPreviewWave != null) animationPreviewWave.setAnimationStyle(style);
    }

    private void showAnimationStyleDialog() {
        String current = VoiceAnimationPreferences.get(this);
        int selected = Math.max(0, VoiceAnimationPreferences.indexOf(current));
        String[] labels = new String[VoiceAnimationPreferences.IDS.length];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = (i == selected ? "✓ " : "   ")
                    + (i + 1) + ". " + VoiceAnimationPreferences.nameAt(i);
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Анимация голоса и записи")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    String style = VoiceAnimationPreferences.idAt(which);
                    VoiceAnimationPreferences.set(this, style);
                    updateAnimationStyleUi();
                    animationPreviewStartAt = SystemClock.uptimeMillis();
                    setStatus("Анимация: " + VoiceAnimationPreferences.displayName(style));
                    dialog.dismiss();
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void startAnimationPreview() {
        if (animationPreviewOrb == null || animationPreviewWave == null
                || animationPreviewRunnable != null) {
            return;
        }
        animationPreviewStartAt = SystemClock.uptimeMillis();
        animationPreviewRunnable = new Runnable() {
            @Override
            public void run() {
                if (animationPreviewOrb == null || animationPreviewWave == null) return;
                long elapsed = SystemClock.uptimeMillis() - animationPreviewStartAt;
                float t = (elapsed % 6300L) / 1000f;
                if (t < 1.5f) {
                    animationPreviewOrb.setState(VoiceOrbView.State.IDLE);
                    animationPreviewOrb.setLevel(0f);
                    animationPreviewWave.setActive(false);
                    animationPreviewWave.setIdleVisible(true);
                    animationPreviewWave.setLevel(0f);
                } else if (t < 3.9f) {
                    float level = previewVoiceLevel(t - 1.5f);
                    animationPreviewOrb.setState(VoiceOrbView.State.LISTENING);
                    animationPreviewOrb.setLevel(level);
                    animationPreviewWave.setIdleVisible(false);
                    animationPreviewWave.setActive(true);
                    animationPreviewWave.setLevel(level);
                } else {
                    float level = previewVoiceLevel(t - 3.9f);
                    animationPreviewOrb.setState(VoiceOrbView.State.SPEAKING);
                    animationPreviewOrb.setLevel(level);
                    animationPreviewWave.setIdleVisible(false);
                    animationPreviewWave.setActive(true);
                    animationPreviewWave.setLevel(level);
                }
                animationPreviewOrb.postDelayed(this, 50L);
            }
        };
        animationPreviewOrb.post(animationPreviewRunnable);
    }

    private float previewVoiceLevel(float t) {
        float syllable = 0.45f
                + 0.32f * (float) Math.sin(t * 5.8f)
                + 0.23f * (float) Math.sin(t * 8.7f + 1.1f);
        float envelope = 0.55f + 0.45f * (float) Math.sin(t * 1.9f);
        return Math.max(0.06f, Math.min(1f, syllable * envelope + 0.08f));
    }

    private void stopAnimationPreview() {
        if (animationPreviewRunnable != null && animationPreviewOrb != null) {
            animationPreviewOrb.removeCallbacks(animationPreviewRunnable);
        }
        animationPreviewRunnable = null;
    }

    private void updateSubtitleStyleButton() {
        if (subtitleStyleButton == null) return;
        String style = SubtitlePreferences.get(this);
        subtitleStyleButton.setText("Стиль субтитров: "
                + (SubtitlePreferences.TICKER.equals(style) ? "Бегущая строка" : "Блок текста"));
    }

    private void showSubtitleStyleDialog() {
        String[] labels = {
                "Блок текста (строки сменяются по мере речи)",
                "Бегущая строка (синхронная прокрутка)"
        };
        int selected = SubtitlePreferences.TICKER.equals(SubtitlePreferences.get(this)) ? 1 : 0;
        new MaterialAlertDialogBuilder(this)
                .setTitle("Стиль субтитров")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    String style = which == 1 ? SubtitlePreferences.TICKER : SubtitlePreferences.BLOCK;
                    SubtitlePreferences.set(this, style);
                    updateSubtitleStyleButton();
                    setStatus("Стиль субтитров: "
                            + (which == 1 ? "Бегущая строка" : "Блок текста"));
                    dialog.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showVoicePauseDialog() {
        final int[] values = {2, 3, 5, 8, 10, 15, 20, 30};
        long current = SpeechInput.pauseMs(this) / 1000L;
        String[] labels = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            labels[i] = (values[i] == current ? "✓ " : "   ") + values[i] + " секунд";
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Пауза перед отправкой")
                .setItems(labels, (dialog, which) -> {
                    prefs.edit().putLong(SpeechInput.PREF_PAUSE_MS,
                            values[which] * 1000L).apply();
                    updateVoicePauseButton();
                    setStatus("Пауза перед отправкой: " + values[which] + " с");
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void buildSystemPage(FrameLayout container) {
        LinearLayout content = newPage(container);

        content.addView(sectionTitle("Системная интеграция"));
        MaterialCardView roleCard = card();
        LinearLayout roleContent = cardContent(roleCard);
        roleStatusText = muted("");
        roleContent.addView(roleStatusText);
        roleButton = secondaryButton("Сделать ассистентом по умолчанию");
        roleButton.setOnClickListener(v -> requestAssistantRole());
        roleContent.addView(roleButton);
        MaterialButton assistantSettings = secondaryButton("Открыть настройки ассистента");
        assistantSettings.setOnClickListener(v -> openAssistantSettings());
        roleContent.addView(assistantSettings);
        roleContent.addView(muted("Роль ассистента — стандартный механизм Android. Если автоматический запрос не срабатывает, Samsung может запрещать его для обычных приложений: выберите Voice Assistant в системных настройках ассистента."));
        roleContent.addView(muted("Always-on wake word для обычного APK недоступен: Android отдаёт системный hotword только привилегированным/системным приложениям. Здесь используются системный жест и кнопка наушников."));
        content.addView(roleCard);
        updateRoleStatus();

        content.addView(sectionTitle("Основные разрешения"));
        MaterialCardView permissionsCard = card();
        LinearLayout permissionsContent = cardContent(permissionsCard);
        permissionsContent.addView(muted("Проверьте, выданы ли приложению основные разрешения. Кнопки открывают системные настройки, где их можно выдать или изменить."));
        mainPermissionRows.clear();
        addMainPermissionRow(permissionsContent, "Микрофон",
                "Нужен для голосового ввода и локального распознавания речи Vosk.",
                "Открыть настройки микрофона",
                new MainPermissionState() {
                    @Override
                    public boolean granted() {
                        return checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                                == PackageManager.PERMISSION_GRANTED;
                    }

                    @Override
                    public String status() {
                        return granted() ? "Микрофон: разрешено"
                                : "Микрофон: не разрешено";
                    }
                }, this::openAppPermissionSettings);
        addMainPermissionRow(permissionsContent, "Bluetooth-гарнитура",
                "Доступ к гарнитуре и наушникам на Android 12+.",
                "Открыть настройки Bluetooth",
                new MainPermissionState() {
                    @Override
                    public boolean granted() {
                        return Build.VERSION.SDK_INT < 31
                                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                                == PackageManager.PERMISSION_GRANTED;
                    }

                    @Override
                    public String status() {
                        if (Build.VERSION.SDK_INT < 31) {
                            return "Bluetooth: системное разрешение не требуется";
                        }
                        return granted() ? "Bluetooth-гарнитура: разрешено"
                                : "Bluetooth-гарнитура: не разрешено";
                    }
                }, this::openAppPermissionSettings);
        addMainPermissionRow(permissionsContent, "Геолокация",
                "Нужна для погоды «сейчас», запросов «где я» и геоконтекста.",
                "Открыть доступ к геолокации",
                new MainPermissionState() {
                    @Override
                    public boolean granted() {
                        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                                == PackageManager.PERMISSION_GRANTED
                                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                                == PackageManager.PERMISSION_GRANTED;
                    }

                    @Override
                    public String status() {
                        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                                == PackageManager.PERMISSION_GRANTED) {
                            return "Геолокация: разрешено (точная)";
                        }
                        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                                == PackageManager.PERMISSION_GRANTED) {
                            return "Геолокация: разрешено (примерно)";
                        }
                        return "Геолокация: не разрешено";
                    }
                }, this::openAppPermissionSettings);
        addMainPermissionRow(permissionsContent, "Фото, видео и аудио",
                "Доступ к Медиатеке для поиска и чтения файлов.",
                "Открыть доступ к файлам",
                new MainPermissionState() {
                    @Override
                    public boolean granted() {
                        return filePermissionGranted();
                    }

                    @Override
                    public String status() {
                        if (Build.VERSION.SDK_INT >= 33) {
                            int count = 0;
                            if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES)
                                    == PackageManager.PERMISSION_GRANTED) count++;
                            if (checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO)
                                    == PackageManager.PERMISSION_GRANTED) count++;
                            if (checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO)
                                    == PackageManager.PERMISSION_GRANTED) count++;
                            if (count == 3) return "Фото, видео и аудио: разрешено";
                            if (count > 0) return "Фото, видео и аудио: разрешено частично";
                            return "Фото, видео и аудио: не разрешено";
                        }
                        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                                == PackageManager.PERMISSION_GRANTED
                                ? "Файлы и медиа: разрешено"
                                : "Файлы и медиа: не разрешено";
                    }
                }, this::openAppPermissionSettings);
        addMainPermissionRow(permissionsContent, "Уведомления",
                "Нужны для фоновых ответов агента и запросов подтверждения.",
                "Открыть настройки уведомлений",
                new MainPermissionState() {
                    @Override
                    public boolean granted() {
                        if (Build.VERSION.SDK_INT >= 33
                                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                                != PackageManager.PERMISSION_GRANTED) {
                            return false;
                        }
                        NotificationManager manager = (NotificationManager)
                                getSystemService(NOTIFICATION_SERVICE);
                        return manager == null || manager.areNotificationsEnabled();
                    }

                    @Override
                    public String status() {
                        if (Build.VERSION.SDK_INT >= 33
                                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                                != PackageManager.PERMISSION_GRANTED) {
                            return "Уведомления: не разрешено";
                        }
                        NotificationManager manager = (NotificationManager)
                                getSystemService(NOTIFICATION_SERVICE);
                        if (manager != null && !manager.areNotificationsEnabled()) {
                            return "Уведомления: выключены в системе";
                        }
                        return "Уведомления: разрешено";
                    }
                }, this::openNotificationSettings);
        content.addView(permissionsCard);
        updateMainPermissionsUi();

        content.addView(sectionTitle("Триггер"));
        MaterialCardView triggerCard = card();
        LinearLayout triggerContent = cardContent(triggerCard);
        triggerContent.addView(muted("Долгое нажатие на сенсор наушников обрабатывает сам наушник: он отправляет системе команду VOICE_COMMAND. Приложение зарегистрировано как обработчик этой команды и как ассистент по умолчанию. Другие гарнитуры могут отправлять её своей кнопкой ассистента."));
        content.addView(triggerCard);
    }

    private interface MainPermissionState {
        boolean granted();

        String status();
    }

    private static final class MainPermissionRow {
        final TextView status;
        final MainPermissionState state;

        MainPermissionRow(TextView status, MainPermissionState state) {
            this.status = status;
            this.state = state;
        }
    }

    private void addMainPermissionRow(LinearLayout parent, String title,
                                      String description, String buttonText,
                                      MainPermissionState state, Runnable action) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, dp(12), 0, dp(4));
        TextView name = new TextView(this);
        name.setText(title);
        name.setTextSize(15);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(ThemeManager.color(this, R.color.text));
        block.addView(name);
        TextView detail = new TextView(this);
        detail.setText(description);
        detail.setTextSize(12);
        detail.setTextColor(ThemeManager.color(this, R.color.text_muted));
        detail.setPadding(0, dp(2), 0, 0);
        block.addView(detail);
        TextView status = new TextView(this);
        status.setTextSize(13);
        status.setPadding(0, dp(6), 0, 0);
        block.addView(status);
        MaterialButton button = secondaryButton(buttonText);
        button.setOnClickListener(v -> action.run());
        block.addView(button);
        parent.addView(block);
        mainPermissionRows.add(new MainPermissionRow(status, state));
    }

    private void updateMainPermissionsUi() {
        if (mainPermissionRows.isEmpty()) return;
        for (MainPermissionRow row : mainPermissionRows) {
            boolean granted = row.state.granted();
            row.status.setText(row.state.status());
            row.status.setTextColor(ThemeManager.color(this,
                    granted ? R.color.primary : R.color.text_muted));
        }
    }

    private void openAppPermissionSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Exception ignored) {
                toast("Не удалось открыть системные настройки");
            }
        }
    }

    private void openNotificationSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(intent);
        } catch (Exception e) {
            openAppPermissionSettings();
        }
    }

    private void updateRoleStatus() {
        if (roleStatusText == null || roleButton == null) return;
        RoleManager roleManager = getSystemService(RoleManager.class);
        if (roleManager == null || !roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
            roleStatusText.setText("Роль ассистента недоступна на этом устройстве");
            roleButton.setEnabled(false);
            roleButton.setText("Роль недоступна");
            return;
        }
        if (roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
            roleStatusText.setText("Voice Assistant — ассистент по умолчанию. Системный жест/кнопка ассистента открывает его.");
            roleButton.setEnabled(false);
            roleButton.setText("Уже ассистент по умолчанию");
        } else {
            roleStatusText.setText("Voice Assistant пока не выбран ассистентом по умолчанию.");
            roleButton.setEnabled(true);
            roleButton.setText("Сделать ассистентом по умолчанию");
        }
    }

    private void openAssistantSettings() {
        Intent intent = new Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS);
        try {
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
            } catch (Exception ignored) {
                toast("Не удалось открыть настройки ассистента");
            }
        }
    }

    private void connectGoogleDrive(McpManager.Server server) {
        if (server == null) return;
        pendingGoogleServerId = server.id;
        try {
            startActivityForResult(GoogleDriveAuth.client(this).getSignInIntent(),
                    REQ_GOOGLE_SIGN_IN);
        } catch (Exception e) {
            pendingGoogleServerId = "";
            toast("Не удалось открыть вход Google: " + e.getMessage());
        }
    }

    private void handleGoogleSignIn(Intent data) {
        String serverId = pendingGoogleServerId;
        pendingGoogleServerId = "";
        try {
            Task<GoogleSignInAccount> task = GoogleSignIn.getSignedInAccountFromIntent(data);
            GoogleSignInAccount account = task.getResult(ApiException.class);
            String email = account.getEmail();
            if (email == null && account.getAccount() != null) {
                email = account.getAccount().name;
            }
            McpManager.Server server = mcpManager.get(serverId);
            if (server == null || email == null || email.isEmpty()) {
                setStatus("Google: не удалось получить аккаунт");
                return;
            }
            server.auth = "google";
            server.account = email;
            server.token = "";
            mcpManager.update(server);
            refreshMcpList();
            setStatus("Google Drive подключён: " + email);
        } catch (ApiException e) {
            setStatus("Google: вход отменён или ошибка " + e.getStatusCode());
        } catch (Exception e) {
            setStatus("Google: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    private String googleAuthLabel(McpManager.Server server) {
        if ("google".equals(server.auth) && server.account != null
                && !server.account.isEmpty()) {
            return "Google: " + server.account + " · переподключить";
        }
        return "Подключить Google Drive";
    }

    private void requestAssistantRole() {
        RoleManager roleManager = getSystemService(RoleManager.class);
        if (roleManager == null || !roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
            toast("Роль ассистента недоступна");
            return;
        }
        if (roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
            updateRoleStatus();
            return;
        }
        try {
            startActivityForResult(roleManager.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT),
                    REQ_ASSISTANT_ROLE);
        } catch (Exception e) {
            toast("Не удалось запросить роль: " + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ASSISTANT_ROLE) {
            updateRoleStatus();
            RoleManager roleManager = getSystemService(RoleManager.class);
            if (roleManager != null
                    && !roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
                new MaterialAlertDialogBuilder(this)
                        .setTitle("Система не дала роль автоматически")
                        .setMessage("Samsung PermissionController отклонил запрос роли "
                                + "ассистента для обычного приложения. Откройте системные "
                                + "настройки и выберите Voice Assistant вручную.")
                        .setPositiveButton("Открыть настройки",
                                (dialog, which) -> openAssistantSettings())
                        .setNegativeButton("Закрыть", null)
                        .show();
            }
        } else if (requestCode == REQ_GOOGLE_SIGN_IN) {
            handleGoogleSignIn(data);
        } else if (requestCode == REQ_FILE_TREE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                int flags = data.getFlags();
                FileTools.addRoot(this, data.getData(), flags);
                refreshToolsList();
                setStatus("Папка доступа добавлена");
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_LOCATION_PERMISSION) {
            boolean granted = anyGranted(grantResults);
            if (granted && !pendingToolId.isEmpty()) {
                mcpManager.setEnabled(pendingToolId, true);
                pendingToolId = "";
            }
            refreshToolsList();
            setStatus(granted ? "Геоданные доступны" : "Геоданные: разрешение не выдано");
        } else if (requestCode == REQ_FILE_PERMISSIONS) {
            boolean granted = anyGranted(grantResults);
            if (granted && !pendingToolId.isEmpty()) {
                mcpManager.setEnabled(pendingToolId, true);
                pendingToolId = "";
            }
            refreshToolsList();
            setStatus(granted ? "Доступ к файлам разрешён" : "Файлы: разрешение не выдано");
        }
        updateMainPermissionsUi();
    }

    private boolean anyGranted(int[] grantResults) {
        if (grantResults == null) return false;
        for (int result : grantResults) {
            if (result == PackageManager.PERMISSION_GRANTED) return true;
        }
        return false;
    }

    private void updateLocationPermissionUi() {
        if (locationStatusText == null || locationPermissionButton == null) return;
        boolean granted = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            locationStatusText.setText("Геоданные: разрешение выдано.");
            locationPermissionButton.setEnabled(false);
            locationPermissionButton.setText("Доступ к геоданным разрешён");
        } else {
            locationStatusText.setText("Геоданные: нужен доступ к местоположению для погоды «сейчас» и запросов «где я».");
            locationPermissionButton.setEnabled(true);
            locationPermissionButton.setText("Разрешить геоданные");
        }
    }

    private void buildStatsPage(FrameLayout container) {
        LinearLayout content = newPage(container);
        content.addView(sectionTitle("Использование"));
        statsContainer = new LinearLayout(this);
        statsContainer.setOrientation(LinearLayout.VERTICAL);
        TextView loading = muted("Статистика загрузится при открытии вкладки.");
        loading.setPadding(0, dp(16), 0, dp(8));
        statsContainer.addView(loading);
        content.addView(statsContainer);
        content.addView(muted("Стоимость — оценка по ценам каталога models.dev для выбранных моделей. Фактический счёт провайдера может отличаться."));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        refreshStatsButton = secondaryButton("Обновить");
        refreshStatsButton.setOnClickListener(v -> loadStats());
        LinearLayout.LayoutParams refreshLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        refreshLp.topMargin = dp(10);
        refreshStatsButton.setLayoutParams(refreshLp);
        actions.addView(refreshStatsButton);

        MaterialButton reset = secondaryButton("Сбросить");
        reset.setBackgroundTintList(ColorStateList.valueOf(ThemeManager.color(this, R.color.surface_high)));
        reset.setTextColor(ThemeManager.color(this, R.color.error));
        reset.setStrokeColor(ColorStateList.valueOf(ThemeManager.color(this, R.color.error)));
        reset.setOnClickListener(v -> confirmResetStats());
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        resetLp.topMargin = dp(10);
        resetLp.leftMargin = dp(8);
        reset.setLayoutParams(resetLp);
        actions.addView(reset);
        content.addView(actions);
    }

    private void buildMcpPage(FrameLayout container) {
        LinearLayout content = newPage(container);

        content.addView(sectionTitle("Инструменты"));
        content.addView(muted("Встроенные функции телефона. Для некоторых инструментов нужно разрешение Android; оно запрашивается при включении."));
        toolsContainer = new LinearLayout(this);
        toolsContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(toolsContainer);

        content.addView(sectionTitle("MCP"));
        content.addView(muted("Подключаемые MCP-серверы и готовые HTTP MCP. Погода, курсы и поиск работают сразу; свой сервер можно добавить по URL."));
        mcpContainer = new LinearLayout(this);
        mcpContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(mcpContainer);

        MaterialButton add = primaryButton("Добавить MCP-сервер");
        add.setIconResource(R.drawable.ic_add);
        add.setOnClickListener(v -> showMcpPresetDialog());
        content.addView(add);
        content.addView(muted("Тумблер включает инструмент или MCP для следующих запросов. Удаление убирает MCP-сервер из списка."));

        content.addView(sectionTitle("Разрешения агента"));
        content.addView(muted("Агент спрашивает подтверждение перед отправкой файла в чат и перед вызовом пользовательских MCP-инструментов. «Всегда» сохраняется на телефоне. Разрешения можно менять отдельно для каждого инструмента и MCP в карточках выше; destructive-действия всегда требуют подтверждения."));
        MaterialButton resetPermissions = secondaryButton(
                "Сбросить разрешения агента (" + PermissionManager.grantCount(this) + ")");
        resetPermissions.setOnClickListener(v -> confirmResetAgentPermissions(resetPermissions));
        content.addView(resetPermissions);

        content.addView(sectionTitle("Правила доступа"));
        content.addView(muted("Правила проверяются по действию и ресурсу: например files.write и путь, web.search и запрос, device.open и домен. Шаблоны * и ? поддерживаются. Правила применяются сверху вниз, побеждает последнее совпадение. Запрет и разрешение важнее общих настроек инструмента, но destructive-действия всё равно требуют подтверждения."));
        rulesContainer = new LinearLayout(this);
        rulesContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(rulesContainer);
        MaterialButton addRule = primaryButton("Добавить правило");
        addRule.setIconResource(R.drawable.ic_add);
        addRule.setOnClickListener(v -> showPermissionRuleDialog());
        content.addView(addRule);
        resetRulesButton = secondaryButton(
                "Сбросить правила доступа (" + PermissionRuleStore.count(this) + ")");
        resetRulesButton.setOnClickListener(v -> confirmResetPermissionRules(resetRulesButton));
        content.addView(resetRulesButton);

        content.addView(sectionTitle("Журнал агента"));
        content.addView(muted("Журнал хранит действия агента и решения по разрешениям. Его можно посмотреть и отправить."));
        MaterialButton audit = secondaryButton("Открыть журнал агента");
        audit.setOnClickListener(v -> startActivity(
                new Intent(this, AuditLogActivity.class)));
        content.addView(audit);

        refreshToolsList();
        refreshMcpList();
        refreshPermissionRules();
    }

    private void confirmResetAgentPermissions(MaterialButton button) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Сбросить разрешения агента?")
                .setMessage("Сохранённые ответы «Всегда» будут удалены. При следующем действии агент снова спросит подтверждение. Правила доступа не изменятся.")
                .setPositiveButton("Сбросить", (dialog, which) -> {
                    PermissionManager.clearGrants(this);
                    if (button != null) {
                        button.setText("Сбросить разрешения агента (0)");
                    }
                    setStatus("Разрешения агента сброшены");
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void confirmResetPermissionRules(MaterialButton button) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Сбросить правила доступа?")
                .setMessage("Все правила (action, resource, effect) будут удалены. Общие разрешения инструментов останутся.")
                .setPositiveButton("Сбросить", (dialog, which) -> {
                    PermissionRuleStore.clear(this);
                    refreshPermissionRules();
                    if (button != null) {
                        button.setText("Сбросить правила доступа (0)");
                    }
                    setStatus("Правила доступа сброшены");
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void refreshPermissionRules() {
        if (rulesContainer == null) return;
        if (resetRulesButton != null) {
            resetRulesButton.setText("Сбросить правила доступа ("
                    + PermissionRuleStore.count(this) + ")");
        }
        rulesContainer.removeAllViews();
        List<PermissionRule> rules = PermissionRuleStore.list(this);
        if (rules.isEmpty()) {
            rulesContainer.addView(muted("Правил пока нет. Без правил действуют общие настройки инструментов."));
            return;
        }
        for (int i = 0; i < rules.size(); i++) {
            final int index = i;
            PermissionRule rule = rules.get(i);
            MaterialCardView card = card();
            LinearLayout content = cardContent(card);

            TextView line = new TextView(this);
            line.setText(rule.action + "  →  " + rule.resource);
            line.setTextSize(14);
            line.setTypeface(Typeface.DEFAULT_BOLD);
            line.setTextColor(ThemeManager.color(this, R.color.text));
            content.addView(line);

            TextView effect = new TextView(this);
            effect.setText(PermissionManager.policyLabel(rule.effect));
            effect.setTextSize(12);
            effect.setTextColor(PermissionManager.POLICY_DENY.equals(rule.effect)
                    ? ThemeManager.color(this, R.color.error)
                    : ThemeManager.color(this, R.color.text_muted));
            effect.setPadding(0, dp(2), 0, dp(2));
            content.addView(effect);

            MaterialButton remove = secondaryButton("Удалить");
            remove.setOnClickListener(v -> {
                PermissionRuleStore.remove(this, index);
                refreshPermissionRules();
                setStatus("Правило удалено");
            });
            content.addView(remove);
            rulesContainer.addView(card);
        }
    }

    private void showPermissionRuleDialog() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(6), dp(20), 0);

        MaterialButton presetButton = secondaryButton("Шаблон: вручную");
        body.addView(presetButton);
        body.addView(muted("Шаблон заполняет поля, их можно изменить вручную."));

        TextInputLayout actionField = field("Действие");
        actionField.setHelperText("Например: files.write, web.search, device.open, mcp");
        TextInputEditText actionInput = input(actionField, "");
        actionInput.setSingleLine(true);
        body.addView(actionField);

        TextInputLayout resourceField = field("Ресурс");
        resourceField.setHelperText("Например: *, /Documents/*, example.com, mcp_*");
        TextInputEditText resourceInput = input(resourceField, "");
        resourceInput.setSingleLine(true);
        body.addView(resourceField);
        presetButton.setOnClickListener(v -> showRulePresetDialog(
                actionInput, resourceInput, presetButton));

        TextView effectLabel = new TextView(this);
        effectLabel.setText("Эффект");
        effectLabel.setTextSize(13);
        effectLabel.setTextColor(ThemeManager.color(this, R.color.text_muted));
        effectLabel.setPadding(0, dp(16), 0, dp(4));
        body.addView(effectLabel);

        RadioGroup effects = new RadioGroup(this);
        effects.setOrientation(RadioGroup.VERTICAL);
        RadioButton allow = new RadioButton(this);
        allow.setId(View.generateViewId());
        allow.setText("Разрешать автоматически");
        allow.setTextColor(ThemeManager.color(this, R.color.text));
        RadioButton ask = new RadioButton(this);
        ask.setId(View.generateViewId());
        ask.setText("Спрашивать подтверждение");
        ask.setTextColor(ThemeManager.color(this, R.color.text));
        RadioButton deny = new RadioButton(this);
        deny.setId(View.generateViewId());
        deny.setText("Запрещать");
        deny.setTextColor(ThemeManager.color(this, R.color.text));
        effects.addView(allow);
        effects.addView(ask);
        effects.addView(deny);
        effects.check(ask.getId());
        body.addView(effects);

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Новое правило доступа")
                .setView(body)
                .setPositiveButton("Добавить", null)
                .setNegativeButton("Отмена", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String action = actionInput.getText() == null
                            ? "" : actionInput.getText().toString().trim();
                    if (action.isEmpty()) {
                        actionField.setError("Укажите действие");
                        return;
                    }
                    String resource = resourceInput.getText() == null
                            ? "" : resourceInput.getText().toString().trim();
                    if (resource.isEmpty()) resource = "*";
                    String effect = effects.getCheckedRadioButtonId() == allow.getId()
                            ? PermissionManager.POLICY_ALLOW
                            : effects.getCheckedRadioButtonId() == deny.getId()
                            ? PermissionManager.POLICY_DENY
                            : PermissionManager.POLICY_ASK;
                    PermissionRuleStore.add(this, action, resource, effect);
                    refreshPermissionRules();
                    setStatus("Правило добавлено");
                    dialog.dismiss();
                }));
        dialog.show();
    }

    private void showRulePresetDialog(TextInputEditText actionInput,
                                       TextInputEditText resourceInput,
                                       MaterialButton button) {
        final String[] labels = {
                "Файлы: чтение",
                "Файлы: запись",
                "Файлы: удаление",
                "Файлы: запись в Documents",
                "Веб: поиск",
                "Веб: чтение example.com",
                "Устройство: уведомления",
                "Устройство: календарь",
                "Устройство: напоминания",
                "MCP: все внешние инструменты",
                "MCP: все инструменты сервера"
        };
        final String[][] values = {
                {"files.read", "*"},
                {"files.write", "*"},
                {"files.delete", "*"},
                {"files.write", "/Documents/*"},
                {"web.search", "*"},
                {"web.fetch", "example.com"},
                {"device.notify", "*"},
                {"device.calendar", "*"},
                {"device.schedule", "*"},
                {"mcp.*", "mcp:*"},
                {"mcp.*", "mcp:server/*"}
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle("Шаблон правила")
                .setItems(labels, (dialog, which) -> {
                    String action = values[which][0];
                    String resource = values[which][1];
                    actionInput.setText(action);
                    resourceInput.setText(resource);
                    actionInput.setSelection(action.length());
                    resourceInput.setSelection(resource.length());
                    button.setText("Шаблон: " + labels[which]);
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void refreshToolsList() {
        if (toolsContainer == null) return;
        toolsContainer.removeAllViews();
        for (final McpManager.Server server : mcpManager.list()) {
            if (!server.isTool()) continue;
            MaterialCardView card = card();
            LinearLayout content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(dp(15), dp(11), dp(15), dp(12));

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout text = new LinearLayout(this);
            text.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            name.setText(server.name);
            name.setTextSize(15);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(ThemeManager.color(this, R.color.text));
            text.addView(name);
            final TextView sub = new TextView(this);
            sub.setTextSize(11);
            sub.setTextColor(ThemeManager.color(this, R.color.text_muted));
            sub.setMaxLines(3);
            sub.setPadding(0, dp(2), 0, 0);
            text.addView(sub);
            updateToolSubtitle(server, sub);
            row.addView(text, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            SwitchMaterial toggle = new SwitchMaterial(this);
            toggle.setChecked(server.enabled);
            toggle.setContentDescription("Включить " + server.name);
            toggle.setOnCheckedChangeListener((buttonView, checked) -> {
                if (checked) {
                    enableToolWithPermission(server, toggle, sub);
                } else {
                    mcpManager.setEnabled(server.id, false);
                    updateToolSubtitle(server, sub);
                    updateSelectionButtons();
                    setStatus(server.name + ": выключен");
                }
            });
            LinearLayout.LayoutParams toggleLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            toggleLp.leftMargin = dp(6);
            row.addView(toggle, toggleLp);
            content.addView(row);

            if (McpManager.TYPE_LOCATION.equals(server.type)) {
                locationStatusText = muted("");
                content.addView(locationStatusText);
                locationPermissionButton = secondaryButton("Разрешить геоданные");
                locationPermissionButton.setOnClickListener(v -> requestPermissions(new String[]{
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION
                }, REQ_LOCATION_PERMISSION));
                content.addView(locationPermissionButton);
                updateLocationPermissionUi();
            } else if (McpManager.TYPE_FILES.equals(server.type)) {
                final MaterialButton roots = secondaryButton("");
                updateFileRootsButton(roots);
                roots.setOnClickListener(v -> showFileRootsDialog());
                content.addView(roots);
                content.addView(muted("Медиатека доступна после разрешения. Для документов добавь папку через системный выбор. Android не разрешает выбирать корень памяти или Download — выбирай Documents или подпапку. Для записи в списке должно быть «чтение и запись»; если указано «только чтение», удали папку и добавь заново."));
            } else if (McpManager.TYPE_MUSIC.equals(server.type)) {
                content.addView(muted("Громкость и кнопки play/pause, следующий/предыдущий трек. Поиск композиции открывается в установленном музыкальном приложении; если приложений несколько, Android предложит выбрать."));
            } else if (McpManager.TYPE_ACTIONS.equals(server.type)) {
                content.addView(muted("Открытие ссылок и приложений, будильник, таймер, «Поделиться», локальные уведомления, состояние батареи и сети, текущее время, события календаря и напоминания. Действия требуют подтверждения, статус батареи/сети и текущее время — нет."));
            }

            addAgentPermissionRow(content, server);
            card.addView(content, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            toolsContainer.addView(card);
        }
        updateSelectionButtons();
    }

    private void updateToolSubtitle(McpManager.Server server, TextView sub) {
        String kind;
        if (McpManager.TYPE_LOCATION.equals(server.type)) kind = "геолокация";
        else if (McpManager.TYPE_FILES.equals(server.type)) kind = "файлы и поиск";
        else if (McpManager.TYPE_ACTIONS.equals(server.type)) kind = "действия";
        else kind = "музыка";
        sub.setText(kind + (server.enabled ? " · включён" : " · выключен")
                + (server.description == null || server.description.isEmpty()
                ? "" : " · " + server.description));
    }

    private void updateFileRootsButton(MaterialButton button) {
        if (button == null) return;
        int count = FileTools.roots(this).size();
        button.setText("Папки доступа: " + count);
    }

    private void enableToolWithPermission(McpManager.Server server,
                                          SwitchMaterial toggle, TextView sub) {
        if (McpManager.TYPE_LOCATION.equals(server.type) && !locationPermissionGranted()) {
            pendingToolId = server.id;
            toggle.setChecked(false);
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION
            }, REQ_LOCATION_PERMISSION);
            return;
        }
        if (McpManager.TYPE_FILES.equals(server.type) && !filePermissionGranted()) {
            pendingToolId = server.id;
            toggle.setChecked(false);
            requestFilePermissions();
            return;
        }
        mcpManager.setEnabled(server.id, true);
        updateToolSubtitle(server, sub);
        updateSelectionButtons();
        setStatus(server.name + ": включён");
    }

    private boolean locationPermissionGranted() {
        return checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean filePermissionGranted() {
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES)
                    == PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO)
                    == PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestFilePermissions() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_AUDIO
            }, REQ_FILE_PERMISSIONS);
        } else {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},
                    REQ_FILE_PERMISSIONS);
        }
    }

    private void showFileRootsDialog() {
        final List<String> roots = FileTools.roots(this);
        List<String> labels = new ArrayList<>();
        for (String root : roots) {
            String access = FileTools.rootAccess(this, root);
            labels.add(android.net.Uri.decode(root) + " · " + access
                    + ("только чтение".equals(access)
                    ? " — удалите и добавьте заново с записью" : ""));
        }
        labels.add("Добавить папку…");
        new MaterialAlertDialogBuilder(this)
                .setTitle("Папки доступа")
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    if (which >= roots.size()) {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                        try {
                            startActivityForResult(intent, REQ_FILE_TREE);
                        } catch (Exception e) {
                            toast("Не удалось открыть выбор папки");
                        }
                        return;
                    }
                    new MaterialAlertDialogBuilder(this)
                            .setTitle("Удалить папку?")
                            .setMessage(labels.get(which))
                            .setPositiveButton("Удалить", (d, w) -> {
                                FileTools.removeRoot(this, roots.get(which));
                                refreshToolsList();
                            })
                            .setNegativeButton("Отмена", null)
                            .show();
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void refreshMcpList() {
        if (mcpContainer == null) return;
        mcpContainer.removeAllViews();
        for (final McpManager.Server server : mcpManager.list()) {
            if (server.isTool()) continue;
            MaterialCardView card = card();
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(15), dp(11), dp(8), dp(11));

            LinearLayout text = new LinearLayout(this);
            text.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            name.setText(server.name);
            name.setTextSize(15);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(ThemeManager.color(this, R.color.text));
            text.addView(name);
            TextView sub = new TextView(this);
            String kind = server.isBuiltin() ? "готовый MCP"
                    : McpManager.isGoogleDrive(server) ? "Google Drive MCP" : "HTTP MCP";
            sub.setText(kind + (server.enabled ? " · включён" : " · выключен")
                    + (server.description == null || server.description.isEmpty()
                    ? "" : " · " + server.description));
            sub.setTextSize(11);
            sub.setTextColor(ThemeManager.color(this, R.color.text_muted));
            sub.setMaxLines(2);
            sub.setPadding(0, dp(2), 0, 0);
            text.addView(sub);
            row.addView(text, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            SwitchMaterial toggle = new SwitchMaterial(this);
            toggle.setChecked(server.enabled);
            toggle.setContentDescription("Включить " + server.name);
            toggle.setOnCheckedChangeListener((buttonView, checked) -> {
                mcpManager.setEnabled(server.id, checked);
                sub.setText(kind + (checked ? " · включён" : " · выключен")
                        + (server.description == null || server.description.isEmpty()
                        ? "" : " · " + server.description));
                updateSelectionButtons();
                setStatus(server.name + (checked ? ": включён" : ": выключен"));
            });
            LinearLayout.LayoutParams toggleLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            toggleLp.leftMargin = dp(6);
            row.addView(toggle, toggleLp);

            MaterialButton delete = iconButton(R.drawable.ic_close);
            delete.setContentDescription("Удалить " + server.name);
            delete.setOnClickListener(v -> confirmDeleteMcp(server));
            row.addView(delete, new LinearLayout.LayoutParams(dp(36), dp(36)));

            LinearLayout cardContent = new LinearLayout(this);
            cardContent.setOrientation(LinearLayout.VERTICAL);
            cardContent.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (McpManager.isGoogleDrive(server)) {
                MaterialButton google = secondaryButton(googleAuthLabel(server));
                google.setOnClickListener(v -> connectGoogleDrive(server));
                cardContent.addView(google);
                MaterialButton checkDrive = secondaryButton("Проверить доступ к Google Drive");
                checkDrive.setOnClickListener(v -> {
                    checkDrive.setEnabled(false);
                    checkDrive.setText("Проверяю...");
                    executor.execute(() -> {
                        String result = mcpManager.testServer(server);
                        runOnUiThread(() -> {
                            checkDrive.setEnabled(true);
                            checkDrive.setText("Проверить доступ к Google Drive");
                            setStatus(result);
                            toast(result);
                        });
                    });
                });
                cardContent.addView(checkDrive);
            }
            addAgentPermissionRow(cardContent, server);
            card.addView(cardContent, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            mcpContainer.addView(card);
        }
        updateSelectionButtons();
    }

    private void addAgentPermissionRow(LinearLayout parent, McpManager.Server server) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(15), 0, dp(8), dp(11));

        TextView label = new TextView(this);
        label.setText(permissionSummary(server));
        label.setTextSize(11);
        label.setMaxLines(3);
        label.setLineSpacing(dp(1), 1f);
        String policy = PermissionManager.policyFor(this,
                PermissionManager.serverKey(server.id));
        int color = PermissionManager.POLICY_DENY.equals(policy)
                ? R.color.error
                : PermissionManager.POLICY_ALLOW.equals(policy)
                ? R.color.primary : R.color.text_muted;
        label.setTextColor(ThemeManager.color(this, color));
        row.addView(label, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView edit = new TextView(this);
        edit.setText("Изменить");
        edit.setTextSize(12);
        edit.setTypeface(Typeface.DEFAULT_BOLD);
        edit.setTextColor(ThemeManager.color(this, R.color.primary));
        edit.setPadding(dp(8), dp(4), dp(4), dp(4));
        edit.setOnClickListener(v -> showAgentPermissionDialog(server));
        row.addView(edit);
        parent.addView(row);
    }

    private String permissionSummary(McpManager.Server server) {
        String policy = PermissionManager.policyFor(this,
                PermissionManager.serverKey(server.id));
        String behavior;
        if (PermissionManager.POLICY_ALLOW.equals(policy)) {
            behavior = "разрешать автоматически";
        } else if (PermissionManager.POLICY_ASK.equals(policy)) {
            behavior = "спрашивать подтверждение";
        } else if (PermissionManager.POLICY_DENY.equals(policy)) {
            behavior = "запрещать";
        } else {
            behavior = defaultBehaviorForServer(server);
        }
        StringBuilder text = new StringBuilder("Права агента: ").append(behavior);
        if (!PermissionManager.POLICY_DENY.equals(policy)
                && !PermissionManager.POLICY_ALLOW.equals(policy)) {
            int grants = PermissionManager.grantCountForServer(this, server.id);
            if (grants > 0) {
                text.append(" · «Всегда» без вопроса: ").append(grants);
            }
        }
        return text.toString();
    }

    private String defaultBehaviorForServer(McpManager.Server server) {
        if (McpManager.TYPE_FILES.equals(server.type)) {
            return "по риску: чтение автоматически; создание, изменение и удаление — с подтверждением";
        }
        if (McpManager.TYPE_ACTIONS.equals(server.type)) {
            return "по риску: батарея и сеть автоматически, действия — с подтверждением";
        }
        if (McpManager.TYPE_LOCATION.equals(server.type)
                || McpManager.TYPE_WEATHER.equals(server.type)
                || McpManager.TYPE_SEARCH.equals(server.type)
                || McpManager.TYPE_CURRENCY.equals(server.type)
                || McpManager.TYPE_MUSIC.equals(server.type)) {
            return "автоматически";
        }
        return "с подтверждением";
    }

    private void showAgentPermissionDialog(McpManager.Server server) {
        String key = PermissionManager.serverKey(server.id);
        String current = PermissionManager.policyFor(this, key);
        int grants = PermissionManager.grantCountForServer(this, server.id);
        List<String> labels = new ArrayList<>();
        labels.add(markCurrent(0, current, "По умолчанию · "
                + defaultBehaviorForServer(server)));
        labels.add(markCurrent(1, current, "Разрешать автоматически"));
        labels.add(markCurrent(2, current, "Спрашивать подтверждение"));
        labels.add(markCurrent(3, current, "Запрещать"));
        if (grants > 0) {
            labels.add("Сбросить «Всегда» (" + grants + ")");
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Права агента · " + server.name)
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    if (which == 0) {
                        PermissionManager.setPolicy(this, key,
                                PermissionManager.POLICY_DEFAULT);
                    } else if (which == 1) {
                        PermissionManager.setPolicy(this, key,
                                PermissionManager.POLICY_ALLOW);
                    } else if (which == 2) {
                        PermissionManager.setPolicy(this, key,
                                PermissionManager.POLICY_ASK);
                    } else if (which == 3) {
                        PermissionManager.setPolicy(this, key,
                                PermissionManager.POLICY_DENY);
                    } else if (which == 4) {
                        PermissionManager.clearGrantsForServer(this, server.id);
                    }
                    dialog.dismiss();
                    refreshToolsList();
                    refreshMcpList();
                    setStatus(server.name + ": права обновлены");
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private String markCurrent(int index, String policy, String label) {
        int current = 0;
        if (PermissionManager.POLICY_ALLOW.equals(policy)) current = 1;
        else if (PermissionManager.POLICY_ASK.equals(policy)) current = 2;
        else if (PermissionManager.POLICY_DENY.equals(policy)) current = 3;
        return (index == current ? "✓ " : "   ") + label;
    }

    private void showMcpPresetDialog() {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        for (final McpManager.Server defaultServer : mcpManager.defaultServers()) {
            if (mcpManager.hasServerId(defaultServer.id)) continue;
            labels.add(defaultServer.name + " · встроенный");
            actions.add(() -> addDefaultMcp(defaultServer));
        }
        if (!mcpManager.hasUrl("https://mcp.exa.ai/mcp")) {
            labels.add("Exa Web Search · готовый удалённый MCP");
            actions.add(this::addExaMcp);
        }
        if (!mcpManager.hasUrl("https://drivemcp.googleapis.com/mcp/v1")) {
            labels.add("Google Drive · официальный MCP (OAuth)");
            actions.add(this::addGoogleDriveMcp);
        }
        labels.add("Свой HTTP MCP");
        actions.add(() -> showAddMcpDialog(null, null));

        new MaterialAlertDialogBuilder(this)
                .setTitle("Добавить MCP")
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    if (which >= 0 && which < actions.size()) actions.get(which).run();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void addDefaultMcp(McpManager.Server server) {
        if (mcpManager.hasServerId(server.id)) {
            toast(server.name + " уже добавлен");
            refreshMcpList();
            return;
        }
        mcpManager.add(server);
        refreshMcpList();
        setStatus(server.name + " добавлен");
    }

    private void addExaMcp() {
        if (mcpManager.hasUrl("https://mcp.exa.ai/mcp")) {
            toast("Exa Web Search уже добавлен");
            refreshMcpList();
            return;
        }
        McpManager.Server server = new McpManager.Server();
        server.id = "mcp_exa_" + System.currentTimeMillis();
        server.name = "Exa Web Search";
        server.type = McpManager.TYPE_HTTP;
        server.url = "https://mcp.exa.ai/mcp";
        server.description = "Готовый удалённый поиск Exa (без ключа, с лимитами).";
        server.enabled = true;
        mcpManager.add(server);
        refreshMcpList();
        setStatus("Exa Web Search добавлен");
    }

    private void addGoogleDriveMcp() {
        if (mcpManager.hasUrl("https://drivemcp.googleapis.com/mcp/v1")) {
            toast("Google Drive уже добавлен");
            refreshMcpList();
            return;
        }
        McpManager.Server server = new McpManager.Server();
        server.id = "mcp_gdrive_" + System.currentTimeMillis();
        server.name = "Google Drive";
        server.type = McpManager.TYPE_HTTP;
        server.url = "https://drivemcp.googleapis.com/mcp/v1";
        server.description = "Официальный Google Drive MCP. Нажмите «Подключить Google Drive».";
        server.enabled = true;
        mcpManager.add(server);
        refreshMcpList();
        setStatus("Google Drive добавлен");
    }

    private void showAddMcpDialog() {
        showAddMcpDialog(null, null);
    }

    private void showAddMcpDialog(String presetName, String presetUrl) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(4), dp(20), dp(16));

        TextInputLayout nameLayout = field("Название");
        TextInputEditText nameInput = input(nameLayout, null);
        nameInput.setSingleLine(true);
        nameInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if (presetName != null) nameInput.setText(presetName);
        form.addView(nameLayout);

        TextInputLayout urlLayout = field("URL MCP-сервера");
        TextInputEditText urlInput = input(urlLayout, null);
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if (presetUrl != null) urlInput.setText(presetUrl);
        form.addView(urlLayout);

        TextInputLayout tokenLayout = field("Токен / OAuth access token (необязательно)");
        TextInputEditText tokenInput = input(tokenLayout, null);
        tokenInput.setSingleLine(true);
        tokenInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        tokenInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        form.addView(tokenLayout);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(form, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Добавить MCP-сервер")
                .setView(scroll)
                .setPositiveButton("Добавить", (d, which) -> {
                    String name = nameInput.getText() == null ? "" : nameInput.getText().toString().trim();
                    String url = urlInput.getText() == null ? "" : urlInput.getText().toString().trim();
                    String token = tokenInput.getText() == null ? "" : tokenInput.getText().toString().trim();
                    if (name.isEmpty() || url.isEmpty()) {
                        toast("Укажите название и URL");
                        return;
                    }
                    if (mcpManager.hasUrl(url)) {
                        toast("MCP с таким URL уже добавлен");
                        return;
                    }
                    McpManager.Server server = new McpManager.Server();
                    server.id = "mcp_" + System.currentTimeMillis();
                    server.name = name;
                    server.type = McpManager.TYPE_HTTP;
                    server.url = url;
                    server.token = token;
                    server.description = "пользовательский сервер";
                    server.enabled = true;
                    mcpManager.add(server);
                    refreshMcpList();
                    setStatus("MCP-сервер добавлен");
                })
                .setNegativeButton("Отмена", null)
                .create();
        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            }
        });
        dialog.show();
    }

    private void confirmDeleteMcp(McpManager.Server server) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Удалить MCP-сервер?")
                .setMessage(server.name)
                .setPositiveButton("Удалить", (dialog, which) -> {
                    mcpManager.delete(server.id);
                    refreshMcpList();
                    setStatus("MCP-сервер удалён");
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void buildDeveloperPage(FrameLayout container) {
        LinearLayout content = newPage(container);

        content.addView(sectionTitle("Терминал (Shizuku)"));
        content.addView(muted("Дополнительный режим для разработчиков и опытных пользователей. "
                + "Он не включён по умолчанию. В профиле «Агент» доступен и в тексте, "
                + "и в голосе; каждая команда требует подтверждения."));

        MaterialCardView warning = card();
        LinearLayout warningContent = cardContent(warning);
        warningContent.addView(cardTitle("Что именно разрешается"));
        warningContent.addView(muted("Команды выполняются от имени Android shell (UID 2000), "
                + "а не от обычного приложения и не от root. Shell видит больше, чем песочница "
                + "приложения: может менять общие файлы, настройки и состояние приложений. "
                + "Рабочая папка — это только начальный каталог, а не ограничение доступа. "
                + "Не запускай команды, смысл которых не понимаешь."));
        content.addView(warning);

        MaterialCardView toggleCard = card();
        LinearLayout toggleContent = cardContent(toggleCard);
        terminalToggle = new SwitchMaterial(this);
        terminalToggle.setText("Включить терминал");
        terminalToggle.setTextColor(ThemeManager.color(this, R.color.text));
        terminalToggle.setTextSize(15);
        terminalToggle.setChecked(TerminalPreferences.isEnabled(this));
        terminalToggleUpdating = true;
        terminalToggle.setOnCheckedChangeListener((buttonView, checked) -> {
            if (terminalToggleUpdating) return;
            if (checked) {
                if (TerminalPreferences.hasAcceptedWarning(this)) {
                    setTerminalEnabled(true);
                } else {
                    showTerminalWarning();
                }
            } else {
                setTerminalEnabled(false);
            }
        });
        toggleContent.addView(terminalToggle);
        toggleContent.addView(muted("После включения приложение попросит отдельное разрешение "
                + "Shizuku. Его можно отозвать в самом Shizuku в любой момент."));
        content.addView(toggleCard);

        MaterialCardView preferenceCard = card();
        LinearLayout preferenceContent = cardContent(preferenceCard);
        preferenceContent.addView(cardTitle("Приоритет терминала"));
        terminalPreferenceButton = secondaryButton("");
        terminalPreferenceButton.setOnClickListener(v -> showTerminalPreferenceDialog());
        preferenceContent.addView(terminalPreferenceButton);
        preferenceContent.addView(muted("Низкий — без специального предпочтения. "
                + "Средний — терминал первый и рекомендация для shell-задач. "
                + "Высокий — дополнительно скрываются простые device-status tools, "
                + "которые терминал заменяет. Только терминал — в registry остаются "
                + "terminal_exec и artifact_read. Высокий и средний не гарантируют "
                + "выбор модели для произвольной задачи; только терминал делает "
                + "набор детерминированным."));
        content.addView(preferenceCard);

        MaterialCardView statusCard = card();
        LinearLayout statusContent = cardContent(statusCard);
        statusContent.addView(cardTitle("Состояние"));
        terminalStatusText = text("Проверяю…");
        terminalStatusText.setTextSize(13);
        statusContent.addView(terminalStatusText);

        terminalCheckButton = secondaryButton("Проверить Shizuku");
        terminalCheckButton.setOnClickListener(v -> {
            TerminalManager manager = TerminalManager.get(this);
            if (manager.status() == TerminalManager.Status.NEEDS_PERMISSION) {
                requestShizukuPermission();
            } else {
                refreshTerminalUi();
            }
        });
        statusContent.addView(terminalCheckButton);

        terminalOpenButton = primaryButton("Открыть терминал");
        terminalOpenButton.setOnClickListener(v -> openTerminal());
        statusContent.addView(terminalOpenButton);

        MaterialButton instructions = secondaryButton("Инструкция по настройке");
        instructions.setOnClickListener(v -> showTerminalInstructions());
        statusContent.addView(instructions);

        MaterialButton developerOptions = secondaryButton("Открыть параметры разработчика");
        developerOptions.setOnClickListener(v -> openDeveloperOptions());
        statusContent.addView(developerOptions);

        MaterialButton shizuku = secondaryButton("Открыть Shizuku");
        shizuku.setOnClickListener(v -> openShizuku());
        statusContent.addView(shizuku);
        content.addView(statusCard);

        content.addView(sectionTitle("Рабочая папка"));
        MaterialCardView workspaceCard = card();
        LinearLayout workspaceContent = cardContent(workspaceCard);
        TextView workspace = text(TerminalPreferences.workspacePath(this));
        workspace.setTextSize(12);
        workspace.setTypeface(Typeface.MONOSPACE);
        workspace.setTextIsSelectable(true);
        workspaceContent.addView(workspace);
        workspaceContent.addView(muted("Это папка приложения во внешнем хранилище. "
                + "Shell может в неё писать; при удалении приложения она удаляется. "
                + "Для переноса файлов используй существующие файловые инструменты или SAF."));
        content.addView(workspaceCard);

        content.addView(sectionTitle("Как включить"));
        MaterialCardView setupCard = card();
        LinearLayout setup = cardContent(setupCard);
        setup.addView(muted("1. Открой параметры разработчика. Обычно: Настройки → О телефоне "
                + "→ Номер сборки, нажать 7 раз.\n"
                + "2. В параметрах разработчика включи «Беспроводная отладка». "
                + "Одного USB debugging недостаточно.\n"
                + "3. В Shizuku выбери запуск через Wireless debugging и создай пару по коду. "
                + "Код вводится в Shizuku, не в Voice Assistant.\n"
                + "4. Запусти сервер Shizuku и вернись сюда. Нажми «Проверить Shizuku» "
                + "и разреши Voice Assistant.\n"
                + "5. После перезагрузки сервер Shizuku может потребоваться запустить снова. "
                + "Настройки Android и pairing обычно сохраняются, но некоторые прошивки "
                + "требуют повторить pairing."));
        content.addView(setupCard);

        content.addView(sectionTitle("Агентский терминал"));
        content.addView(muted("В профиле «Агент» появляется terminal_exec. "
                + "Каждая команда требует подтверждения; в диалоге видна команда, папка "
                + "и UID. Голосовой профиль этого инструмента не получает. "
                + "Ручной терминал не спрашивает подтверждение на каждую строку: "
                + "ты сам вводишь команду."));
    }

    private void refreshTerminalUi() {
        if (terminalStatusText == null || terminalToggle == null) return;
        terminalToggleUpdating = true;
        terminalToggle.setChecked(TerminalPreferences.isEnabled(this));
        terminalToggleUpdating = false;
        TerminalManager manager = TerminalManager.get(this);
        terminalStatusText.setText(manager.statusText());
        boolean enabled = TerminalPreferences.isEnabled(this);
        terminalOpenButton.setEnabled(enabled);
        terminalCheckButton.setText(manager.status() == TerminalManager.Status.NEEDS_PERMISSION
                ? "Разрешить Shizuku" : "Проверить Shizuku");
        if (terminalPreferenceButton != null) {
            terminalPreferenceButton.setText("Приоритет: "
                    + TerminalPreferences.preference(this).label);
        }
    }

    private void showTerminalPreferenceDialog() {
        ToolPreference current = TerminalPreferences.preference(this);
        ToolPreference[] values = ToolPreference.values();
        String[] labels = new String[values.length];
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = values[i].label;
            if (values[i] == current) checked = i;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Приоритет терминала")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    TerminalPreferences.setPreference(this, values[which]);
                    dialog.dismiss();
                    refreshTerminalUi();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void setTerminalEnabled(boolean enabled) {
        if (enabled) {
            TerminalPreferences.acceptWarning(this);
            TerminalPreferences.setEnabled(this, true);
        } else {
            TerminalManager.get(this).setEnabled(false);
        }
        terminalToggleUpdating = true;
        if (terminalToggle != null) terminalToggle.setChecked(enabled);
        terminalToggleUpdating = false;
        refreshTerminalUi();
    }

    private void showTerminalWarning() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Включить доступ к shell?")
                .setMessage("Терминал будет выполнять команды от имени Android shell "
                        + "(UID 2000), а не от обычного приложения. Это не root, но shell "
                        + "может менять общие файлы, настройки и состояние приложений. "
                        + "Рабочая папка не ограничивает доступ. Включай режим, только если "
                        + "понимаешь последствия. Разрешение можно отозвать в Shizuku.")
                .setPositiveButton("Включить", (dialog, which) -> setTerminalEnabled(true))
                .setNegativeButton("Отмена", (dialog, which) -> {
                    terminalToggleUpdating = true;
                    if (terminalToggle != null) terminalToggle.setChecked(false);
                    terminalToggleUpdating = false;
                })
                .show();
    }

    private void requestShizukuPermission() {
        try {
            if (!Shizuku.pingBinder()) {
                refreshTerminalUi();
                toast("Shizuku не запущен");
                return;
            }
            if (Shizuku.getUid() != 2000) {
                refreshTerminalUi();
                toast("Shizuku должен быть запущен через ADB shell, не root");
                return;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refreshTerminalUi();
            } else {
                Shizuku.requestPermission(REQ_SHIZUKU_PERMISSION);
            }
        } catch (Throwable error) {
            toast("Ошибка Shizuku: " + error.getMessage());
        }
    }

    private void openTerminal() {
        if (!TerminalPreferences.isEnabled(this)) {
            showTerminalWarning();
            return;
        }
        TerminalManager manager = TerminalManager.get(this);
        if (manager.status() == TerminalManager.Status.NEEDS_PERMISSION) {
            requestShizukuPermission();
            return;
        }
        if (!manager.canUse()) {
            toast(manager.statusText());
            return;
        }
        startActivity(new Intent(this, TerminalActivity.class));
    }

    private void openDeveloperOptions() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (Exception error) {
            toast("Не удалось открыть параметры разработчика");
        }
    }

    private void openShizuku() {
        try {
            Intent launch = getPackageManager()
                    .getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (launch != null) {
                startActivity(launch);
                return;
            }
        } catch (Exception ignored) {
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://shizuku.rikka.app/download/")));
        } catch (Exception error) {
            toast("Не удалось открыть страницу Shizuku");
        }
    }

    private void showTerminalInstructions() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Настройка Shizuku")
                .setMessage("1. Параметры разработчика: Настройки → О телефоне → Номер сборки "
                        + "(7 нажатий).\n\n"
                        + "2. Параметры разработчика → Беспроводная отладка → включить.\n\n"
                        + "3. Открой Shizuku → запуск через Wireless debugging → "
                        + "«Создать пару с помощью кода».\n\n"
                        + "4. В системном экране pairing появится IP, порт и код. "
                        + "Введи код в Shizuku. Не отправляй код в чат.\n\n"
                        + "5. Запусти Shizuku. В Voice Assistant нажми «Проверить Shizuku» "
                        + "и разреши доступ.\n\n"
                        + "После перезагрузки запусти Shizuku снова. На некоторых прошивках "
                        + "wireless debugging и pairing приходится включать заново.")
                .setPositiveButton("Понятно", null)
                .show();
    }

    private void buildLimitsPage(FrameLayout container) {
        LinearLayout content = newPage(container);
        content.addView(sectionTitle("Лимиты выполнения"));
        MaterialCardView introCard = card();
        LinearLayout intro = cardContent(introCard);
        intro.addView(muted("Это страховки, а не целевые значения. Любой исчерпанный "
                + "лимит останавливает выполнение; агент после остановки просит "
                + "модель подвести итог. Значения применяются к новым запускам."));
        content.addView(introCard);

        content.addView(sectionTitle("Агент"));
        MaterialCardView agentCard = card();
        LinearLayout agent = cardContent(agentCard);
        limitAgentTokensButton = secondaryButton("");
        limitAgentTokensButton.setOnClickListener(v -> showIntLimitDialog(
                "Токены агента",
                "Суммарные input+output токены за один run. При исчерпании "
                        + "агент останавливается и просит модель сформулировать итог.",
                limits.agentMaxTokens, 10_000, 50_000_000,
                value -> limits.agentMaxTokens = value));
        agent.addView(limitAgentTokensButton);

        limitAgentTimeButton = secondaryButton("");
        limitAgentTimeButton.setOnClickListener(v -> showIntLimitDialog(
                "Время агента",
                "Максимальная длительность одного run в минутах. После "
                        + "исчерпания запускается финальный шаг с итогом.",
                limits.agentMaxMinutes, 1, 240,
                value -> limits.agentMaxMinutes = value));
        agent.addView(limitAgentTimeButton);

        limitAgentCostButton = secondaryButton("");
        limitAgentCostButton.setOnClickListener(v -> showCostLimitDialog(
                "Стоимость агента",
                "Оценка стоимости run по ценам модели. Если провайдер не "
                        + "публикует цены, этот лимит не срабатывает.",
                limits.agentMaxCostUsd, value -> limits.agentMaxCostUsd = value));
        agent.addView(limitAgentCostButton);

        limitLoopButton = secondaryButton("");
        limitLoopButton.setOnClickListener(v -> showIntLimitDialog(
                "Защита от зацикливания",
                "Сколько одинаковых вызовов подряд допускается. При достижении "
                        + "лимита run останавливается. Меньше — строже, больше — "
                        + "риск повторов side effects.",
                limits.loopRepeatLimit, 2, 10,
                value -> limits.loopRepeatLimit = value));
        agent.addView(limitLoopButton);
        agent.addView(muted("Токены считаются по usage провайдера, а не по "
                + "локальной оценке. Стоимость учитывает также дочерние "
                + "subagent-запуски."));
        content.addView(agentCard);

        content.addView(sectionTitle("Чат"));
        MaterialCardView chatCard = card();
        LinearLayout chat = cardContent(chatCard);
        limitChatStepsButton = secondaryButton("");
        limitChatStepsButton.setOnClickListener(v -> showIntLimitDialog(
                "Шаги чата",
                "Сколько циклов model→tool разрешено в Chat. Это не количество "
                        + "сообщений: один шаг — один ответ модели и его tools.",
                limits.chatMaxSteps, 1, 100,
                value -> limits.chatMaxSteps = value));
        chat.addView(limitChatStepsButton);

        limitChatTokensButton = secondaryButton("");
        limitChatTokensButton.setOnClickListener(v -> showIntLimitDialog(
                "Токены чата",
                "Суммарные токены за один ответ/серию шагов Chat.",
                limits.chatMaxTokens, 10_000, 10_000_000,
                value -> limits.chatMaxTokens = value));
        chat.addView(limitChatTokensButton);

        limitChatTimeButton = secondaryButton("");
        limitChatTimeButton.setOnClickListener(v -> showIntLimitDialog(
                "Время чата",
                "Максимальная длительность ответа Chat в минутах.",
                limits.chatMaxMinutes, 1, 120,
                value -> limits.chatMaxMinutes = value));
        chat.addView(limitChatTimeButton);
        chat.addView(muted("Chat остаётся без терминала и MCP, но получает "
                + "собственные страховки от зацикливания."));
        content.addView(chatCard);

        content.addView(sectionTitle("Subagents"));
        MaterialCardView subagentCard = card();
        LinearLayout subagent = cardContent(subagentCard);
        limitSubagentTokensButton = secondaryButton("");
        limitSubagentTokensButton.setOnClickListener(v -> showIntLimitDialog(
                "Токены subagent",
                "Суммарные input+output токены на один дочерний запуск. "
                        + "При исчерпании subagent останавливается с явной ошибкой.",
                limits.subagentMaxTokens, 10_000, 10_000_000,
                value -> limits.subagentMaxTokens = value));
        subagent.addView(limitSubagentTokensButton);

        limitSubagentTimeButton = secondaryButton("");
        limitSubagentTimeButton.setOnClickListener(v -> showIntLimitDialog(
                "Время subagent",
                "Максимальная длительность дочернего запуска в минутах.",
                limits.subagentMaxMinutes, 1, 120,
                value -> limits.subagentMaxMinutes = value));
        subagent.addView(limitSubagentTimeButton);

        limitSubagentCostButton = secondaryButton("");
        limitSubagentCostButton.setOnClickListener(v -> showCostLimitDialog(
                "Стоимость subagent",
                "Оценка стоимости дочернего запуска по ценам модели. Если "
                        + "провайдер не публикует цены, лимит не срабатывает.",
                limits.subagentMaxCostUsd,
                value -> limits.subagentMaxCostUsd = value));
        subagent.addView(limitSubagentCostButton);

        limitSubagentLoopButton = secondaryButton("");
        limitSubagentLoopButton.setOnClickListener(v -> showIntLimitDialog(
                "Защита subagent от зацикливания",
                "Сколько одинаковых вызовов подряд допускается в дочернем "
                        + "запуске. При достижении лимита subagent останавливается.",
                limits.subagentLoopRepeatLimit, 2, 10,
                value -> limits.subagentLoopRepeatLimit = value));
        subagent.addView(limitSubagentLoopButton);
        subagent.addView(muted("Набор настроек такой же, как у агента: токены, "
                + "время, стоимость и защита от повторов. Subagent не может "
                + "расширить права родителя; лимиты действуют для всех типов "
                + "помощников."));
        content.addView(subagentCard);

        content.addView(sectionTitle("Контекст"));
        MaterialCardView contextCard = card();
        LinearLayout context = cardContent(contextCard);
        limitContextPercentButton = secondaryButton("");
        limitContextPercentButton.setOnClickListener(v -> showIntLimitDialog(
                "Порог сжатия контекста",
                "При каком заполнении окна модели начинать сжатие. Меньше — "
                        + "больше запаса и раньше сжатие; больше — позже и "
                        + "экономнее по вызовам compaction.",
                limits.contextCompactPercent, 50, 100,
                value -> limits.contextCompactPercent = value));
        context.addView(limitContextPercentButton);

        limitContextRecentButton = secondaryButton("");
        limitContextRecentButton.setOnClickListener(v -> showIntLimitDialog(
                "Свежий хвост контекста",
                "Сколько последних токенов диалога не сжимать. Остальное "
                        + "может быть заменено сводкой и artifact-ссылками.",
                limits.contextRecentTokens, 4_000, 100_000,
                value -> limits.contextRecentTokens = value));
        context.addView(limitContextRecentButton);
        context.addView(muted("Настройки контекста применяются к агенту, Chat и "
                + "subagents. Tool-пары не разрываются; полные сокращённые "
                + "результаты сохраняются в artifacts."));
        content.addView(contextCard);

        MaterialButton reset = secondaryButton("Сбросить лимиты к значениям по умолчанию");
        reset.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                .setTitle("Сбросить лимиты?")
                .setMessage("Будут восстановлены значения: агент 1M/30 мин/$1, "
                        + "чат 6 шагов/200k/10 мин, subagent 180k/4 мин/$1, "
                        + "контекст 70%/15k.")
                .setPositiveButton("Сбросить", (dialog, which) -> {
                    limits.reset();
                    limits.save(this);
                    refreshLimitsUi();
                    setStatus("Лимиты сброшены");
                })
                .setNegativeButton("Отмена", null)
                .show());
        content.addView(reset);

        refreshLimitsUi();
    }

    private void refreshLimitsUi() {
        if (limits == null) limits = RunLimits.load(this);
        if (limitAgentTokensButton != null) {
            limitAgentTokensButton.setText("Токены за run: "
                    + number(limits.agentMaxTokens));
            limitAgentTimeButton.setText("Время за run: "
                    + limits.agentMaxMinutes + " мин");
            limitAgentCostButton.setText("Стоимость за run: "
                    + formatCost(limits.agentMaxCostUsd));
            limitLoopButton.setText("Повторов одного вызова: "
                    + limits.loopRepeatLimit);
            limitChatStepsButton.setText("Шагов: " + limits.chatMaxSteps);
            limitChatTokensButton.setText("Токенов: "
                    + number(limits.chatMaxTokens));
            limitChatTimeButton.setText("Время: "
                    + limits.chatMaxMinutes + " мин");
            limitSubagentTokensButton.setText("Токенов: "
                    + number(limits.subagentMaxTokens));
            limitSubagentTimeButton.setText("Время: "
                    + limits.subagentMaxMinutes + " мин");
            limitSubagentCostButton.setText("Стоимость: "
                    + formatCost(limits.subagentMaxCostUsd));
            limitSubagentLoopButton.setText("Повторов одного вызова: "
                    + limits.subagentLoopRepeatLimit);
            limitContextPercentButton.setText("Сжатие при: "
                    + limits.contextCompactPercent + "% окна");
            limitContextRecentButton.setText("Свежий хвост: "
                    + number(limits.contextRecentTokens) + " токенов");
        }
    }

    private void saveLimits() {
        if (limits == null) limits = new RunLimits();
        limits.save(this);
        refreshLimitsUi();
        setStatus("Лимиты сохранены");
    }

    private void showIntLimitDialog(String title, String explanation, int current,
                                    int min, int max, IntConsumer onSave) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(8), dp(20), 0);
        TextInputLayout valueLayout = field("Значение");
        TextInputEditText valueInput = input(valueLayout, null);
        valueInput.setSingleLine(true);
        valueInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        valueInput.setText(String.valueOf(current));
        valueInput.setSelection(valueInput.getText() == null
                ? 0 : valueInput.getText().length());
        body.addView(valueLayout);
        body.addView(muted(explanation));

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setView(body)
                .setPositiveButton("Сохранить", null)
                .setNegativeButton("Отмена", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String raw = valueInput.getText() == null
                            ? "" : valueInput.getText().toString().trim();
                    int value;
                    try {
                        value = Integer.parseInt(raw);
                    } catch (Exception e) {
                        valueLayout.setError("Введите целое число");
                        return;
                    }
                    if (value < min || value > max) {
                        valueLayout.setError("Допустимо от " + min + " до " + max);
                        return;
                    }
                    valueLayout.setError(null);
                    onSave.accept(value);
                    saveLimits();
                    dialog.dismiss();
                }));
        dialog.show();
    }

    private void showCostLimitDialog(String title, String explanation,
                                     float current, FloatConsumer onSave) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(8), dp(20), 0);
        TextInputLayout valueLayout = field("Стоимость, USD");
        TextInputEditText valueInput = input(valueLayout, null);
        valueInput.setSingleLine(true);
        valueInput.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        valueInput.setText(String.format(Locale.US, "%.2f", current));
        valueInput.setSelection(valueInput.getText() == null
                ? 0 : valueInput.getText().length());
        body.addView(valueLayout);
        body.addView(muted(explanation));

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setView(body)
                .setPositiveButton("Сохранить", null)
                .setNegativeButton("Отмена", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String raw = valueInput.getText() == null
                            ? "" : valueInput.getText().toString().trim()
                            .replace(',', '.');
                    float value;
                    try {
                        value = Float.parseFloat(raw);
                    } catch (Exception e) {
                        valueLayout.setError("Введите число");
                        return;
                    }
                    if (value < 0.01f || value > 100f) {
                        valueLayout.setError("Допустимо от $0.01 до $100");
                        return;
                    }
                    valueLayout.setError(null);
                    onSave.accept(value);
                    saveLimits();
                    dialog.dismiss();
                }));
        dialog.show();
    }

    private void buildThemePage(FrameLayout container) {
        LinearLayout content = newPage(container);
        content.addView(sectionTitle("Тема приложения"));
        content.addView(muted("Выберите палитру. Превью показывает фон, поверхность и акцент."));

        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gridLp.topMargin = dp(8);
        content.addView(grid, gridLp);

        String selected = ThemeManager.current(this);
        for (int i = 0; i < ThemeManager.IDS.length; i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = dp(8);
            row.setLayoutParams(rowLp);

            MaterialCardView left = themeCard(ThemeManager.IDS[i], ThemeManager.LABELS[i],
                    ThemeManager.IDS[i].equals(selected));
            row.addView(left, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (i + 1 < ThemeManager.IDS.length) {
                MaterialCardView right = themeCard(ThemeManager.IDS[i + 1],
                        ThemeManager.LABELS[i + 1], ThemeManager.IDS[i + 1].equals(selected));
                LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                rightLp.leftMargin = dp(8);
                row.addView(right, rightLp);
            }
            grid.addView(row);
        }

        content.addView(muted("Тема меняет фон, акцент, карточки и системные элементы. Применяется сразу."));

        content.addView(sectionTitle("Чат"));
        MaterialCardView chatDisplayCard = card();
        LinearLayout chatDisplayContent = cardContent(chatDisplayCard);
        showAgentDetailsSwitch = new SwitchMaterial(this);
        showAgentDetailsSwitch.setText("Показывать подробности агента");
        showAgentDetailsSwitch.setTextSize(14);
        showAgentDetailsSwitch.setChecked(
                ChatDisplayPreferences.showAgentDetails(this));
        showAgentDetailsSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            ChatDisplayPreferences.setShowAgentDetails(this, checked);
            setStatus("Подробности агента " + (checked ? "включены" : "скрыты"));
        });
        chatDisplayContent.addView(showAgentDetailsSwitch);
        chatDisplayContent.addView(muted("Свёрнутый блок показывает одной строкой текущее действие; нажмите на него, чтобы раскрыть план, действия, инструменты и файлы. Если выключить, блоки выполнения агента в чате скрываются."));
        content.addView(chatDisplayCard);

        content.addView(sectionTitle("Анимация голоса и записи"));
        MaterialCardView animationCard = card();
        LinearLayout animationContent = cardContent(animationCard);
        LinearLayout previewRow = new LinearLayout(this);
        previewRow.setOrientation(LinearLayout.HORIZONTAL);
        previewRow.setGravity(Gravity.CENTER);
        previewRow.setPadding(0, dp(2), 0, dp(2));
        animationPreviewOrb = new VoiceOrbView(this);
        animationPreviewOrb.setClickable(false);
        animationPreviewOrb.setFocusable(false);
        animationPreviewOrb.setContentDescription("Предпросмотр анимации сферы");
        previewRow.addView(animationPreviewOrb,
                new LinearLayout.LayoutParams(dp(136), dp(136)));
        FrameLayout buttonPreview = new FrameLayout(this);
        buttonPreview.setClipChildren(false);
        animationPreviewWave = new VoiceWaveRingView(this);
        animationPreviewWave.setCoreRadiusDp(22f);
        animationPreviewWave.setReach(2.8f);
        buttonPreview.addView(animationPreviewWave, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View previewCore = new View(this);
        GradientDrawable previewCoreBg = new GradientDrawable();
        previewCoreBg.setColor(ThemeManager.color(this, R.color.primary));
        previewCoreBg.setCornerRadius(dp(22));
        previewCore.setBackground(previewCoreBg);
        FrameLayout.LayoutParams previewCoreLp =
                new FrameLayout.LayoutParams(dp(44), dp(44));
        previewCoreLp.gravity = Gravity.CENTER;
        buttonPreview.addView(previewCore, previewCoreLp);
        ImageButton previewMic = new ImageButton(this);
        previewMic.setImageResource(R.drawable.ic_mic_send);
        previewMic.setBackgroundColor(0x00000000);
        previewMic.setColorFilter(ThemeManager.color(this, R.color.on_primary));
        previewMic.setPadding(dp(8), dp(8), dp(8), dp(8));
        previewMic.setClickable(false);
        previewMic.setFocusable(false);
        previewMic.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams previewMicLp =
                new FrameLayout.LayoutParams(dp(44), dp(44));
        previewMicLp.gravity = Gravity.CENTER;
        buttonPreview.addView(previewMic, previewMicLp);
        previewRow.addView(buttonPreview,
                new LinearLayout.LayoutParams(dp(136), dp(136)));
        animationContent.addView(previewRow);
        animationStyleButton = secondaryButton("");
        animationStyleButton.setOnClickListener(v -> showAnimationStyleDialog());
        animationContent.addView(animationStyleButton);
        animationStyleSummary = muted("");
        animationContent.addView(animationStyleSummary);
        animationContent.addView(muted("Предпросмотр сам показывает покой, реакцию на голос и озвучку. Выберите вариант — он применится к сфере и кнопке записи."));
        content.addView(animationCard);
        updateAnimationStyleUi();

    }

    private MaterialCardView themeCard(String id, String label, boolean selected) {
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(ThemeManager.color(this, R.color.surface));
        card.setRadius(dp(18));
        card.setStrokeWidth(dp(selected ? 2 : 1));
        card.setStrokeColor(ThemeManager.color(this,
                selected ? R.color.primary : R.color.outline));
        card.setCardElevation(0);
        card.setClickable(true);
        card.setFocusable(true);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(8), dp(8), dp(8), dp(10));

        FrameLayout preview = new FrameLayout(this);
        GradientDrawable previewBg = new GradientDrawable();
        previewBg.setColor(ThemeManager.previewBackground(id));
        previewBg.setCornerRadius(dp(13));
        previewBg.setStroke(dp(1), ThemeManager.previewSurface(id));
        preview.setBackground(previewBg);
        TextView previewText = new TextView(this);
        previewText.setText("Aa");
        previewText.setTextSize(22);
        previewText.setTypeface(Typeface.DEFAULT_BOLD);
        previewText.setTextColor(ThemeManager.previewPrimary(id));
        FrameLayout.LayoutParams textLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textLp.gravity = Gravity.CENTER;
        preview.addView(previewText, textLp);
        content.addView(preview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));

        LinearLayout labelRow = new LinearLayout(this);
        labelRow.setOrientation(LinearLayout.HORIZONTAL);
        labelRow.setGravity(Gravity.CENTER_VERTICAL);
        labelRow.setPadding(0, dp(6), 0, 0);
        TextView labelView = new TextView(this);
        labelView.setText(label);
        labelView.setTextSize(13);
        labelView.setTextColor(ThemeManager.color(this, R.color.text));
        labelRow.addView(labelView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (selected) {
            TextView check = new TextView(this);
            check.setText("✓");
            check.setTextSize(15);
            check.setTextColor(ThemeManager.color(this, R.color.primary));
            labelRow.addView(check);
        }
        content.addView(labelRow);

        card.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.setOnClickListener(v -> {
            if (id.equals(ThemeManager.current(this))) return;
            pendingTabScrollX = tabLayout == null ? -1 : tabLayout.getScrollX();
            prefs.edit().putString(ThemeManager.KEY, id).apply();
            recreate();
        });
        return card;
    }

    private void loadStats() {
        if (statsContainer == null) return;
        statsContainer.removeAllViews();
        TextView loading = muted("Загружаю статистику...");
        loading.setPadding(0, dp(16), 0, dp(8));
        statsContainer.addView(loading);
        JSONObject json = LocalStats.snapshot(this, new ChatStore(this).list().size());
        {
            int requests = json.optInt("requests", 0);
            int voice = json.optInt("voiceRequests", 0);
            int failed = json.optInt("failedRequests", 0);
            long prompt = json.optLong("promptTokens", 0);
            long completion = json.optLong("completionTokens", 0);
            long total = json.optLong("totalTokens", 0);
            int tools = json.optInt("toolCalls", 0);
            int sessions = json.optInt("sessions", 0);
            double minutes = json.optDouble("voiceMinutes", 0);
            double cost = json.optDouble("costUsd", 0);

            statsContainer.removeAllViews();
            statsContainer.addView(metricRow(
                    metricCard("Запросы", number(requests), "голосовых: " + number(voice), ThemeManager.color(this, R.color.primary)),
                    metricCard("Ошибки", number(failed), "из " + number(requests), ThemeManager.color(this, R.color.error))
            ));
            statsContainer.addView(metricRow(
                    metricCard("Токены", compactNumber(total),
                            "prompt " + compactNumber(prompt) + " · completion "
                                    + compactNumber(completion)
                                    + (cost > 0 ? " · ≈ " + formatCost(cost) : ""),
                            ThemeManager.color(this, R.color.primary)),
                    metricCard("Голос", String.format(Locale.getDefault(), "%.1f мин", minutes),
                            "аудио: " + String.format(Locale.getDefault(), "%.0f с", json.optDouble("audioSeconds", 0)),
                            ThemeManager.color(this, R.color.primary_dim))
            ));
            statsContainer.addView(metricRow(
                    metricCard("Инструменты", number(tools), "MCP не используются", ThemeManager.color(this, R.color.primary)),
                    metricCard("Сессии", number(sessions), "сохранено на телефоне", ThemeManager.color(this, R.color.text_muted))
            ));

            if (total > 0) {
                MaterialCardView tokenCard = card();
                LinearLayout tokenContent = cardContent(tokenCard);
                tokenContent.addView(cardTitle("Структура токенов"));
                tokenContent.addView(statBar("Prompt", prompt, total, ThemeManager.color(this, R.color.primary)));
                tokenContent.addView(statBar("Completion", completion, total, ThemeManager.color(this, R.color.primary_dim)));
                statsContainer.addView(tokenCard);
            }

            JSONArray byModel = json.optJSONArray("byModel");
            if (byModel != null && byModel.length() > 0) {
                long maxTokens = 1;
                for (int i = 0; i < byModel.length(); i++) {
                    JSONObject item = byModel.optJSONObject(i);
                    if (item != null) maxTokens = Math.max(maxTokens, item.optLong("totalTokens", 0));
                }
                MaterialCardView modelsCard = card();
                LinearLayout modelsContent = cardContent(modelsCard);
                modelsContent.addView(cardTitle("По моделям"));
                for (int i = 0; i < byModel.length(); i++) {
                    JSONObject item = byModel.optJSONObject(i);
                    if (item == null) continue;
                    TextView model = new TextView(this);
                    model.setText(item.optString("model", "?"));
                    model.setTextSize(13);
                    model.setTextColor(ThemeManager.color(this, R.color.text));
                    model.setPadding(0, dp(7), 0, dp(2));
                    modelsContent.addView(model);
                    double modelCost = item.optDouble("costUsd", 0);
                    modelsContent.addView(statBar(
                            item.optInt("requests", 0) + " запросов · "
                                    + compactNumber(item.optLong("totalTokens", 0)) + " токенов"
                                    + (modelCost > 0 ? " · ≈ " + formatCost(modelCost) : ""),
                            item.optLong("totalTokens", 0), maxTokens,
                            ThemeManager.color(this, R.color.primary)));
                }
                statsContainer.addView(modelsCard);
            }
        }
    }

    private LinearLayout metricRow(MaterialCardView left, MaterialCardView right) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        row.setLayoutParams(lp);
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(left, leftLp);
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rightLp.leftMargin = dp(8);
        row.addView(right, rightLp);
        return row;
    }

    private MaterialCardView metricCard(String label, String value, String sub, int accent) {
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(ThemeManager.color(this, R.color.surface));
        card.setRadius(dp(20));
        card.setStrokeColor(ThemeManager.color(this, R.color.outline));
        card.setStrokeWidth(dp(1));
        card.setMinimumHeight(dp(104));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(15), dp(13), dp(15), dp(13));
        TextView labelView = new TextView(this);
        labelView.setText(label.toUpperCase(Locale.getDefault()));
        labelView.setTextSize(10);
        labelView.setLetterSpacing(0.08f);
        labelView.setTextColor(ThemeManager.color(this, R.color.text_muted));
        content.addView(labelView);
        TextView valueView = new TextView(this);
        valueView.setText(value);
        valueView.setTextSize(25);
        valueView.setTypeface(Typeface.DEFAULT_BOLD);
        valueView.setTextColor(accent);
        valueView.setPadding(0, dp(2), 0, dp(1));
        content.addView(valueView);
        TextView subView = new TextView(this);
        subView.setText(sub);
        subView.setTextSize(11);
        subView.setTextColor(ThemeManager.color(this, R.color.text_muted));
        content.addView(subView);
        card.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private LinearLayout statBar(String label, long value, long max, int color) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, dp(8), 0, dp(2));
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(12);
        name.setTextColor(ThemeManager.color(this, R.color.text_muted));
        header.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView percent = new TextView(this);
        int pct = max <= 0 ? 0 : (int) Math.round(value * 100.0 / max);
        percent.setText(pct + "%");
        percent.setTextSize(12);
        percent.setTextColor(color);
        header.addView(percent);
        block.addView(header);
        LinearProgressIndicator bar = new LinearProgressIndicator(this);
        bar.setMax(100);
        bar.setProgressCompat(Math.max(0, Math.min(100, pct)), false);
        bar.setTrackColor(ThemeManager.color(this, R.color.outline));
        bar.setIndicatorColor(color);
        bar.setTrackThickness(dp(6));
        block.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return block;
    }

    private TextView cardTitle(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(14);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setTextColor(ThemeManager.color(this, R.color.text));
        return view;
    }

    private String number(long value) {
        return String.format(Locale.getDefault(), "%,d", value);
    }

    private String compactNumber(long value) {
        if (value < 1_000) return String.valueOf(value);
        if (value < 1_000_000) {
            return String.format(Locale.getDefault(), "%.1fK", value / 1000.0);
        }
        return String.format(Locale.getDefault(), "%.1fM", value / 1_000_000.0);
    }

    private String formatCost(double usd) {
        if (usd <= 0) return "$0";
        if (usd < 0.0001) return "<$0.0001";
        if (usd < 0.01) return String.format(Locale.US, "$%.4f", usd);
        if (usd < 1) return String.format(Locale.US, "$%.3f", usd);
        return String.format(Locale.US, "$%.2f", usd);
    }

    private void confirmResetStats() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Сбросить статистику?")
                .setMessage("Токены, запросы и голосовые секунды будут обнулены. История сессий останется.")
                .setPositiveButton("Сбросить", (dialog, which) -> {
                    LocalStats.reset(this);
                    setStatus("Статистика сброшена");
                    loadStats();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showPage(int index) {
        for (int i = 0; i < pages.size(); i++) {
            pages.get(i).setVisibility(i == index ? View.VISIBLE : View.GONE);
        }
    }

    private LinearLayout newPage(FrameLayout container) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), dp(28));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        container.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pages.add(scroll);
        return content;
    }

    private MaterialCardView card() {
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(ThemeManager.color(this, R.color.surface));
        card.setRadius(dp(24));
        card.setStrokeColor(ThemeManager.color(this, R.color.outline));
        card.setStrokeWidth(dp(1));
        card.setCardElevation(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    private LinearLayout cardContent(MaterialCardView card) {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return content;
    }

    private TextView sectionTitle(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(13);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setTextColor(ThemeManager.color(this, R.color.primary));
        view.setLetterSpacing(0.06f);
        view.setPadding(0, dp(18), 0, dp(2));
        return view;
    }

    private TextView text(String value) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(15);
        view.setTextColor(ThemeManager.color(this, R.color.text));
        return view;
    }

    private TextView muted(String value) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(12);
        view.setTextColor(ThemeManager.color(this, R.color.text_muted));
        view.setLineSpacing(dp(2), 1f);
        view.setPadding(0, dp(8), 0, 0);
        return view;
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

    private MaterialButton primaryButton(String value) {
        MaterialButton button = new MaterialButton(this);
        button.setText(value);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setCornerRadius(dp(16));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setBackgroundTintList(ColorStateList.valueOf(ThemeManager.color(this, R.color.primary)));
        button.setTextColor(ThemeManager.color(this, R.color.on_primary));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        button.setLayoutParams(lp);
        return button;
    }

    private MaterialButton secondaryButton(String value) {
        MaterialButton button = new MaterialButton(this);
        button.setText(value);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setCornerRadius(dp(16));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setBackgroundTintList(ColorStateList.valueOf(ThemeManager.color(this, R.color.surface_high)));
        button.setTextColor(ThemeManager.color(this, R.color.text));
        button.setStrokeColor(ColorStateList.valueOf(ThemeManager.color(this, R.color.outline)));
        button.setStrokeWidth(dp(1));
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        button.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        button.setLayoutParams(lp);
        return button;
    }

    private TextInputLayout field(String hint) {
        TextInputLayout layout = new TextInputLayout(this);
        layout.setHint(hint);
        layout.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        layout.setBoxBackgroundColor(ThemeManager.color(this, R.color.surface_high));
        layout.setBoxStrokeColor(ThemeManager.color(this, R.color.outline));
        layout.setBoxStrokeWidth(dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        layout.setLayoutParams(lp);
        return layout;
    }

    private TextInputEditText input(TextInputLayout layout, String hint) {
        TextInputEditText edit = new TextInputEditText(this);
        if (hint != null && !hint.isEmpty()) edit.setHint(hint);
        edit.setTextSize(15);
        edit.setTextColor(ThemeManager.color(this, R.color.text));
        edit.setHintTextColor(ThemeManager.color(this, R.color.text_muted));
        edit.setPadding(dp(14), dp(12), dp(14), dp(12));
        layout.addView(edit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return edit;
    }

    private Slider addSlider(LinearLayout parent, String title, float min, float max, float step,
                             float initial, int decimals, FloatConsumer onChange) {
        float value = Math.round((initial - min) / step) * step + min;
        value = Math.max(min, Math.min(max, value));

        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, dp(10), 0, 0);

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.HORIZONTAL);
        labels.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText(title);
        name.setTextSize(14);
        name.setTextColor(ThemeManager.color(this, R.color.text));
        labels.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView valueView = new TextView(this);
        valueView.setText(format(value, decimals));
        valueView.setTextSize(14);
        valueView.setTextColor(ThemeManager.color(this, R.color.primary));
        labels.addView(valueView);
        block.addView(labels);

        Slider slider = new Slider(this);
        slider.setValueFrom(min);
        slider.setValueTo(max);
        slider.setStepSize(step);
        slider.setValue(value);
        slider.addOnChangeListener((s, v, fromUser) -> {
            valueView.setText(format(v, decimals));
            onChange.accept(v);
        });
        block.addView(slider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(block);
        return slider;
    }

    private String format(float value, int decimals) {
        return String.format(Locale.getDefault(), "%." + decimals + "f", value);
    }

    private void updateSelectionButtons() {
        if (providerButton == null) return;
        ProviderStore.Provider provider = activeProvider();
        providerButton.setText("Провайдер: " + provider.name);
        if (providerEditButton != null) {
            providerEditButton.setText("Настроить провайдера");
        }
        modelButton.setText("Модель: " + ProviderClient.displayModel(provider));
        updateRoleButtons();
        updateConnectionProviderText(provider);
        updateInputButtons();
        applyModelParamsUi(provider);
    }

    private void updateRoleButtons() {
        if (roleExploreButton != null) {
            roleExploreButton.setText("Помощник explore: "
                    + roleModelLabel(AgentRoleStore.ROLE_EXPLORE));
        }
        if (roleWriterButton != null) {
            roleWriterButton.setText("Помощник writer: "
                    + roleModelLabel(AgentRoleStore.ROLE_WRITER));
        }
        if (roleCompactionButton != null) {
            roleCompactionButton.setText("Модель compaction: "
                    + roleModelLabel(AgentRoleStore.ROLE_COMPACTION));
        }
    }

    private String roleModelLabel(String role) {
        AgentRoleStore.RoleModel roleModel = AgentRoleStore.get(this, role);
        if (roleModel == null) return "как у агента";
        AgentRoleStore.ModelConfig config = roleModel.pick();
        if (config == null) return "как у агента";
        ProviderStore.Provider provider = providerStore.get(config.providerId);
        String suffix = provider == null ? "" : " · " + provider.name;
        return (roleModel.auto ? "авто: " : "") + config.model + suffix;
    }

    private ProviderStore.Provider activeProvider() {
        return providerStore == null ? new ProviderStore(this).active() : providerStore.active();
    }

    private void loadConnectionInputs() {
        if (urlInput == null || tokenInput == null) return;
        ProviderStore.Provider provider = activeProvider();
        urlInput.setText(provider.baseUrl);
        tokenInput.setText(provider.key);
        if (connectionProviderText != null) {
            updateConnectionProviderText(provider);
        }
    }

    private void updateConnectionProviderText(ProviderStore.Provider provider) {
        if (connectionProviderText == null) return;
        connectionProviderText.setText("Активный провайдер: " + provider.name + "\n"
                + "Модель: " + ProviderClient.displayModel(provider));
    }

    private void updateTtsButtons() {
        if (ttsEngineButton == null || ttsVoiceButton == null) return;
        if (tts == null) {
            ttsEngineButton.setText("Android-движок: системный");
            ttsVoiceButton.setText("Android-голос: системный");
            if (localVoiceButton != null) {
                localVoiceButton.setText("Голос: " + LocalTts.voices().get(0).displayName());
            }
        } else {
            ttsEngineButton.setText("Android-движок: " + tts.getEngineLabel());
            ttsVoiceButton.setText("Android-голос: " + tts.getVoiceLabel());
            if (localVoiceButton != null) {
                localVoiceButton.setText("Голос: " + tts.getLocalVoiceLabel());
            }
        }
        updateInputButtons();
        updateTestVoiceUi(tts != null && tts.isSpeaking());
    }

    private void testVoice() {
        if (tts == null) return;
        if (tts.isSpeaking()) {
            tts.stop();
            updateTestVoiceUi(false);
            setStatus("Озвучка остановлена");
            return;
        }
        tts.speak("Проверка голоса. Это тестовая фраза.");
        updateTestVoiceUi(true);
        setStatus("Озвучивание...");
    }

    private void updateTestVoiceUi(boolean speaking) {
        if (testVoiceButton != null) {
            testVoiceButton.setText(speaking ? "Остановить озвучку" : "Проверить голос");
        }
        if (testVoiceWave != null) {
            testVoiceWave.setActive(speaking);
        }
    }

    private void showTtsEngineDialog() {
        if (tts == null) return;
        final List<TextToSpeech.EngineInfo> engines = tts.getEngines();
        if (engines.isEmpty()) {
            toast("TTS-движки не найдены");
            return;
        }
        final List<String> labels = new ArrayList<>();
        labels.add("Системный движок");
        int selected = 0;
        for (int i = 0; i < engines.size(); i++) {
            TextToSpeech.EngineInfo engine = engines.get(i);
            labels.add(engine.label + " (" + engine.name + ")");
            if (engine.name.equals(tts.getEngine())) selected = i + 1;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("TTS-движок")
                .setSingleChoiceItems(labels.toArray(new String[0]), selected, (dialog, which) -> {
                    tts.selectEngine(which == 0 ? "" : engines.get(which - 1).name);
                    updateTtsButtons();
                    dialog.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showLocalTtsVoiceDialog() {
        final List<LocalTts.Voice> voices = new ArrayList<>();
        for (LocalTts.Voice voice : LocalTts.voices()) {
            if (LocalModels.isLocalVoiceAvailable(this, voice)) voices.add(voice);
        }
        if (voices.isEmpty()) {
            toast("Локальные голоса не загружены");
            return;
        }
        final List<String> labels = new ArrayList<>();
        String currentId = tts != null ? tts.getLocalVoiceId() : LocalTts.DEFAULT_VOICE;
        int selected = 0;
        for (int i = 0; i < voices.size(); i++) {
            labels.add(voices.get(i).displayName());
            if (voices.get(i).id.equals(currentId)) selected = i;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Голос локальной нейросети")
                .setSingleChoiceItems(labels.toArray(new String[0]), selected,
                        (dialog, which) -> {
                            LocalTts.Voice picked = voices.get(which);
                            if (tts != null) {
                                tts.selectLocalVoice(picked.id);
                            } else {
                                LocalTts.saveVoice(this, picked.id);
                            }
                            updateTtsButtons();
                            setStatus("Голос: " + picked.displayName());
                            dialog.dismiss();
                        })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showVoiceDialog() {
        if (tts == null) return;
        final List<Voice> voices = tts.getVoices();
        if (voices.isEmpty()) {
            toast("Голоса ещё не загружены");
            return;
        }
        final List<String> labels = new ArrayList<>();
        labels.add("Системный голос (ru-RU)");
        int selected = 0;
        for (int i = 0; i < voices.size(); i++) {
            Voice voice = voices.get(i);
            labels.add(TtsManager.voiceLabel(voice));
            if (voice.getName().equals(tts.getVoice())) selected = i + 1;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Голос TTS")
                .setSingleChoiceItems(labels.toArray(new String[0]), selected, (dialog, which) -> {
                    tts.selectVoice(which == 0 ? "" : voices.get(which - 1).getName());
                    updateTtsButtons();
                    dialog.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showSttSourceDialog() {
        ProviderStore.Provider provider = activeProvider();
        final List<String> labels = new ArrayList<>();
        final List<String> values = new ArrayList<>();
        labels.add("Android · системное распознавание (экономный способ)");
        values.add(SpeechInput.SOURCE_ANDROID);
        boolean localAvailable = SpeechInput.localModelsAvailable(this);
        if (localAvailable) {
            boolean giga = SpeechInput.useGigaAm(this);
            labels.add(giga ? "Vosk + GigaAM · офлайн (рекомендуется)"
                    : "Vosk · офлайн (лёгкий режим)");
            values.add(SpeechInput.SOURCE_LOCAL);
        }
        labels.add(provider.name);
        values.add(SpeechInput.SOURCE_PROVIDER);
        String selectedValue = SpeechInput.selectedSource(this);
        int selected = Math.max(0, values.indexOf(selectedValue));
        new MaterialAlertDialogBuilder(this)
                .setTitle("Источник распознавания")
                .setSingleChoiceItems(labels.toArray(new String[0]), selected,
                        (dialog, which) -> {
                            dialog.dismiss();
                            String picked = values.get(which);
                            provider.supportsStt = SpeechInput.SOURCE_PROVIDER.equals(picked);
                            if (provider.supportsStt
                                    && (provider.sttModel == null
                                    || provider.sttModel.trim().isEmpty())) {
                                String presetModel =
                                        ProviderPresets.find(provider.presetId).sttModel;
                                if (!presetModel.isEmpty()) {
                                    provider.sttModel = presetModel;
                                }
                            }
                            prefs.edit().putString(SpeechInput.PREF_SOURCE, picked).apply();
                            providerStore.update(provider);
                            updateInputButtons();
                            String label;
                            if (SpeechInput.SOURCE_ANDROID.equals(picked)) {
                                label = "Android (системное)";
                            } else if (SpeechInput.SOURCE_LOCAL.equals(picked)) {
                                label = localRecognitionLabel();
                            } else {
                                label = provider.name;
                            }
                            setStatus("Распознавание: " + label);
                        })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showTtsSourceDialog() {
        ProviderStore.Provider provider = activeProvider();
        String current = currentTtsSource();
        final List<String> labels = new ArrayList<>();
        final List<String> values = new ArrayList<>();
        if (LocalModels.isLocalTtsAvailable(this)) {
            labels.add("Локальная нейросеть (Silero v5.6 / Piper, офлайн)");
            values.add(TtsManager.SOURCE_LOCAL);
        }
        labels.add("Android TTS");
        values.add(TtsManager.SOURCE_ANDROID);
        labels.add(provider.name);
        values.add(TtsManager.SOURCE_PROVIDER);
        int selected = Math.max(0, values.indexOf(current));
        new MaterialAlertDialogBuilder(this)
                .setTitle("Источник озвучивания")
                .setSingleChoiceItems(labels.toArray(new String[0]), selected,
                        (dialog, which) -> {
                            dialog.dismiss();
                            String selectedSource = values.get(which);
                            if (TtsManager.SOURCE_PROVIDER.equals(selectedSource)) {
                                provider.supportsTts = true;
                                ProviderPresets.Preset preset =
                                        ProviderPresets.find(provider.presetId);
                                if (provider.ttsModel == null
                                        || provider.ttsModel.trim().isEmpty()) {
                                    provider.ttsModel = preset.ttsModel;
                                }
                                if (provider.ttsVoice == null
                                        || provider.ttsVoice.trim().isEmpty()) {
                                    provider.ttsVoice = preset.ttsVoice;
                                }
                            } else {
                                provider.supportsTts = false;
                            }
                            providerStore.update(provider);
                            if (tts != null) tts.selectSource(selectedSource);
                            else prefs.edit().putString("ttsSource", selectedSource).apply();
                            updateInputButtons();
                            updateTtsButtons();
                            String label = TtsManager.SOURCE_LOCAL.equals(selectedSource)
                                    ? "Локальная нейросеть"
                                    : TtsManager.SOURCE_ANDROID.equals(selectedSource)
                                    ? "Android TTS" : provider.name;
                            setStatus("Озвучивание: " + label);
                        })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showProviderSpeechModelDialog(boolean stt) {
        ProviderStore.Provider provider = activeProvider();
        if (!provider.hasKey() || ProviderClient.normalizeBaseUrl(provider.baseUrl).isEmpty()) {
            showManualSpeechModelDialog(provider, stt);
            return;
        }
        setStatus("Загружаю модели " + (stt ? "STT" : "TTS") + "...");
        executor.execute(() -> {
            try {
                List<ProviderClient.ModelInfo> models =
                        ProviderClient.listSpeechModels(provider, stt);
                runOnUiThread(() -> {
                    if (models.isEmpty()) {
                        setStatus("Провайдер не сообщает " + (stt ? "STT" : "TTS") + "-модели");
                        showManualSpeechModelDialog(provider, stt);
                        return;
                    }
                    List<String> items = new ArrayList<>();
                    int selected = -1;
                    String current = stt ? provider.sttModel : provider.ttsModel;
                    for (int i = 0; i < models.size(); i++) {
                        ProviderClient.ModelInfo info = models.get(i);
                        items.add(info.name == null || info.name.isEmpty()
                                || info.name.equals(info.id)
                                ? info.id : info.id + " · " + info.name);
                        if (info.id.equals(current)) selected = i;
                    }
                    items.add("Ввести вручную…");
                    new MaterialAlertDialogBuilder(this)
                            .setTitle((stt ? "Модели STT" : "Модели TTS") + " · " + provider.name)
                            .setSingleChoiceItems(items.toArray(new String[0]), selected,
                                    (dialog, which) -> {
                                        dialog.dismiss();
                                        if (which >= models.size()) {
                                            showManualSpeechModelDialog(provider, stt);
                                            return;
                                        }
                                        String value = models.get(which).id;
                                        if (stt) {
                                            provider.sttModel = value;
                                        } else {
                                            provider.ttsModel = value;
                                        }
                                        providerStore.update(provider);
                                        updateInputButtons();
                                        setStatus((stt ? "Модель STT: " : "Модель TTS: ") + value);
                                    })
                            .setNegativeButton("Отмена", null)
                            .show();
                });
            } catch (Exception e) {
                String message = ProviderClient.friendlyError(e, provider.name);
                runOnUiThread(() -> {
                    setStatus("Ошибка: " + message);
                    showManualSpeechModelDialog(provider, stt);
                });
            }
        });
    }

    private void showManualSpeechModelDialog(ProviderStore.Provider provider, boolean stt) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(4), dp(20), dp(16));
        TextInputLayout layout = field(stt ? "Модель STT" : "Модель TTS");
        TextInputEditText input = input(layout, null);
        input.setSingleLine(true);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setText(stt ? provider.sttModel : provider.ttsModel);
        form.addView(layout);
        form.addView(muted(stt
                ? "Например whisper-1 или gpt-4o-transcribe для OpenAI."
                : "Например gpt-4o-mini-tts или tts-1 для OpenAI."));
        new MaterialAlertDialogBuilder(this)
                .setTitle(stt ? "Модель распознавания" : "Модель озвучивания")
                .setView(form)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    String value = input.getText() == null
                            ? "" : input.getText().toString().trim();
                    if (stt) {
                        provider.sttModel = value;
                    } else {
                        provider.ttsModel = value;
                    }
                    providerStore.update(provider);
                    updateInputButtons();
                    setStatus((stt ? "Модель STT: " : "Модель TTS: ")
                            + (value.isEmpty() ? "не задана" : value));
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showProviderTtsVoiceDialog() {
        ProviderStore.Provider provider = activeProvider();
        List<String> known = ProviderPresets.ttsVoices(provider.presetId);
        if (!known.isEmpty()) {
            showTtsVoiceChoiceDialog(provider, known);
            return;
        }
        if (!provider.hasKey() || ProviderClient.normalizeBaseUrl(provider.baseUrl).isEmpty()
                || provider.ttsModel == null || provider.ttsModel.trim().isEmpty()) {
            showManualTtsVoiceDialog(provider);
            return;
        }
        setStatus("Загружаю голоса TTS...");
        executor.execute(() -> {
            try {
                List<String> voices = new ArrayList<>();
                for (ProviderClient.ModelInfo info : ProviderClient.listModelInfo(provider)) {
                    if (provider.ttsModel.equals(info.id)) {
                        voices.addAll(info.voices);
                        break;
                    }
                }
                runOnUiThread(() -> {
                    if (voices.isEmpty()) {
                        setStatus("Провайдер не сообщает голоса TTS");
                        showManualTtsVoiceDialog(provider);
                    } else {
                        showTtsVoiceChoiceDialog(provider, voices);
                    }
                });
            } catch (Exception e) {
                String message = ProviderClient.friendlyError(e, provider.name);
                runOnUiThread(() -> {
                    setStatus("Ошибка: " + message);
                    showManualTtsVoiceDialog(provider);
                });
            }
        });
    }

    private void showTtsVoiceChoiceDialog(ProviderStore.Provider provider, List<String> voices) {
        List<String> items = new ArrayList<>(voices);
        items.add("Ввести вручную…");
        int selected = voices.indexOf(provider.ttsVoice);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Голос TTS · " + provider.name)
                .setSingleChoiceItems(items.toArray(new String[0]), selected,
                        (dialog, which) -> {
                            dialog.dismiss();
                            if (which >= voices.size()) {
                                showManualTtsVoiceDialog(provider);
                                return;
                            }
                            provider.ttsVoice = voices.get(which);
                            providerStore.update(provider);
                            updateInputButtons();
                            setStatus("Голос TTS: " + provider.ttsVoice);
                        })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showManualTtsVoiceDialog(ProviderStore.Provider provider) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(4), dp(20), dp(16));
        TextInputLayout layout = field("Голос TTS");
        TextInputEditText input = input(layout, null);
        input.setSingleLine(true);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setText(provider.ttsVoice);
        form.addView(layout);
        form.addView(muted("Например alloy, marin или cedar для OpenAI."));
        new MaterialAlertDialogBuilder(this)
                .setTitle("Голос озвучивания")
                .setView(form)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    String value = input.getText() == null
                            ? "" : input.getText().toString().trim();
                    provider.ttsVoice = value;
                    providerStore.update(provider);
                    updateInputButtons();
                    setStatus("Голос TTS: " + (value.isEmpty() ? "не задан" : value));
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private ProviderStore.Provider saveConnection() {
        ProviderStore.Provider provider = activeProvider();
        if (urlInput == null || tokenInput == null) return provider;
        String base = ProviderClient.normalizeBaseUrl(
                urlInput.getText() == null ? "" : urlInput.getText().toString());
        String key = tokenInput.getText() == null ? "" : tokenInput.getText().toString().trim();
        boolean baseChanged = !base.equals(provider.baseUrl == null ? "" : provider.baseUrl);
        if (baseChanged || !key.equals(provider.key == null ? "" : provider.key)) {
            provider.baseUrl = base;
            provider.key = key;
            if (baseChanged) provider.clearModelConfig(false);
            providerStore.update(provider);
        }
        return provider;
    }

    private void checkConnection() {
        ProviderStore.Provider provider = saveConnection();
        String key = provider.key == null ? "" : provider.key.trim();
        if (key.isEmpty()) {
            setStatus("Укажите ключ " + provider.name);
            if (connectionText != null) connectionText.setText("Ключ не указан");
            return;
        }
        if (ProviderClient.normalizeBaseUrl(provider.baseUrl).isEmpty()) {
            setStatus("Укажите base URL " + provider.name);
            return;
        }
        checkingConnection = true;
        setStatus("Проверяю ключ...");
        if (connectionText != null) connectionText.setText("Проверяю...");
        executor.execute(() -> {
            try {
                List<ProviderClient.ModelInfo> models = ProviderClient.listModelInfo(provider);
                ProviderClient.ModelInfo current = findModelInfo(models,
                        ProviderClient.apiModel(provider));
                runOnUiThread(() -> {
                    checkingConnection = false;
                    if (current != null) {
                        provider.applyModelConfig(current);
                    } else if (!ProviderClient.apiModel(provider).isEmpty()) {
                        provider.clearModelConfig(true);
                    }
                    providerStore.update(provider);
                    updateSelectionButtons();
                    applyModelParamsUi(provider);
                    if (connectionText != null) {
                        String summary = provider.name + " доступен\n"
                                + "Моделей: " + models.size() + "\n"
                                + "Текущая: " + ProviderClient.displayModel(provider);
                        if (current != null && current.configKnown) {
                            summary += "\nПараметры: " + capabilitySummary(current);
                        } else if (current != null) {
                            summary += "\nПровайдер не сообщает параметры модели";
                        }
                        connectionText.setText(summary);
                    }
                    setStatus("Онлайн · " + provider.name);
                });
            } catch (Exception e) {
                String message = ProviderClient.friendlyError(e, provider.name);
                runOnUiThread(() -> {
                    checkingConnection = false;
                    if (connectionText != null) {
                        connectionText.setText("Не удалось проверить ключ\n" + message);
                    }
                    setStatus("Ошибка: " + message);
                });
            }
        });
    }

    private void showRoleModelDialog(String role) {
        ProviderStore.Provider provider = saveConnection();
        String key = provider.key == null ? "" : provider.key.trim();
        if (key.isEmpty()) {
            setStatus("Сначала укажите ключ провайдера в блоке «Подключение»");
            return;
        }
        setStatus("Загружаю модели...");
        executor.execute(() -> {
            try {
                final List<ProviderClient.ModelInfo> infos =
                        ProviderClient.listModelInfo(provider);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    showRoleModelChooser(role, provider, infos);
                });
            } catch (Exception e) {
                String message = ProviderClient.friendlyError(e, provider.name);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setStatus("Ошибка: " + message);
                    showManualRoleModelDialog(role, provider.id);
                });
            }
        });
    }

    private void showRoleModelChooser(String role, ProviderStore.Provider provider,
                                      List<ProviderClient.ModelInfo> infos) {
        boolean compaction = AgentRoleStore.ROLE_COMPACTION.equals(role);
        List<ProviderClient.ModelInfo> models = new ArrayList<>();
        for (ProviderClient.ModelInfo info : infos) {
            String type = info.type == null ? "" : info.type.toLowerCase(Locale.ROOT);
            if (!type.isEmpty() && !"chat".equals(type)) continue;
            if (!compaction && info.configKnown && !info.toolsSupported) continue;
            models.add(info);
        }
        if (models.isEmpty()) models.addAll(infos);
        List<String> items = new ArrayList<>();
        items.add("Как у основного агента");
        items.add(compaction
                ? "Авто: самая дешёвая модель"
                : "Авто: самая дешёвая с инструментами");
        for (ProviderClient.ModelInfo info : models) {
            StringBuilder label = new StringBuilder(info.id);
            if (info.priceKnown) {
                label.append(" · ").append(String.format(Locale.US,
                        "$%.2f/$%.2f", info.inputPrice, info.outputPrice));
            }
            items.add(label.toString());
        }
        items.add("Ввести вручную…");
        new MaterialAlertDialogBuilder(this)
                .setTitle(compaction ? "Модель compaction" : "Помощник " + role)
                .setSingleChoiceItems(items.toArray(new String[0]), -1,
                        (dialog, which) -> {
                            dialog.dismiss();
                            if (which == 0) {
                                AgentRoleStore.clear(this, role);
                                updateRoleButtons();
                                setStatus((compaction ? "Compaction" : "Помощник " + role)
                                        + ": как у агента");
                                return;
                            }
                            if (which == 1) {
                                AgentRoleStore.RoleModel auto =
                                        AgentRoleStore.automatic(provider.id, models,
                                                !compaction);
                                if (auto.candidates.isEmpty()) {
                                    toast(compaction
                                            ? "Нет моделей с ценой"
                                            : "Нет моделей с ценой и поддержкой инструментов");
                                    return;
                                }
                                AgentRoleStore.set(this, role, auto);
                                updateRoleButtons();
                                setStatus((compaction ? "Compaction" : "Помощник " + role)
                                        + ": " + auto.label());
                                return;
                            }
                            if (which < models.size() + 2) {
                                ProviderClient.ModelInfo info = models.get(which - 2);
                                AgentRoleStore.set(this, role,
                                        AgentRoleStore.manual(provider.id, info));
                                updateRoleButtons();
                                setStatus((compaction ? "Compaction" : "Помощник " + role)
                                        + ": " + info.id);
                                return;
                            }
                            showManualRoleModelDialog(role, provider.id);
                        })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showManualRoleModelDialog(String role, String providerId) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(4), dp(20), dp(16));
        TextInputLayout layout = field("ID модели");
        TextInputEditText input = input(layout, null);
        input.setSingleLine(true);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        form.addView(layout);
        new MaterialAlertDialogBuilder(this)
                .setTitle(AgentRoleStore.ROLE_COMPACTION.equals(role)
                        ? "Модель compaction" : "Помощник " + role)
                .setView(form)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    String value = input.getText() == null
                            ? "" : input.getText().toString().trim();
                    if (value.isEmpty()) {
                        toast("Укажите ID модели");
                        return;
                    }
                    ProviderClient.ModelInfo info = new ProviderClient.ModelInfo();
                    info.id = value;
                    info.name = value;
                    AgentRoleStore.set(this, role,
                            AgentRoleStore.manual(providerId, info));
                    updateRoleButtons();
                    setStatus(AgentRoleStore.ROLE_COMPACTION.equals(role)
                            ? "Compaction: " + value
                            : "Помощник " + role + ": " + value);
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void fetchDirectModels() {
        ProviderStore.Provider provider = saveConnection();
        String key = provider.key == null ? "" : provider.key.trim();
        if (key.isEmpty()) {
            setStatus("Сначала укажите ключ провайдера в блоке «Подключение»");
            return;
        }
        setStatus("Загружаю модели...");
        executor.execute(() -> {
            try {
                final List<ProviderClient.ModelInfo> infos = ProviderClient.listModelInfo(provider);
                runOnUiThread(() -> {
                    if (infos.isEmpty()) {
                        setStatus(provider.name + " не вернул модели");
                        showManualModelDialog(provider);
                        return;
                    }
                    ProviderClient.ModelInfo currentInfo = findModelInfo(infos,
                            ProviderClient.apiModel(provider));
                    if (currentInfo != null) {
                        provider.applyModelConfig(currentInfo);
                        providerStore.update(provider);
                        updateSelectionButtons();
                        applyModelParamsUi(provider);
                    }
                    List<String> items = new ArrayList<>();
                    for (ProviderClient.ModelInfo info : infos) {
                        StringBuilder label = new StringBuilder(info.id);
                        if (info.priceKnown) {
                            label.append(" · ").append(String.format(Locale.US,
                                    "$%.2f/$%.2f", info.inputPrice, info.outputPrice));
                        }
                        items.add(label.toString());
                    }
                    items.add("Ввести вручную…");
                    int selected = -1;
                    for (int i = 0; i < infos.size(); i++) {
                        if (infos.get(i).id.equals(ProviderClient.apiModel(provider))) {
                            selected = i;
                            break;
                        }
                    }
                    new MaterialAlertDialogBuilder(this)
                            .setTitle("Модель · " + provider.name)
                            .setSingleChoiceItems(items.toArray(new String[0]), selected,
                                    (dialog, which) -> {
                                        dialog.dismiss();
                                        if (which >= infos.size()) {
                                            showManualModelDialog(provider);
                                            return;
                                        }
                                        ProviderClient.ModelInfo info = infos.get(which);
                                        provider.model = info.id;
                                        provider.applyModelConfig(info);
                                        modelConfigError = "";
                                        providerStore.update(provider);
                                        updateSelectionButtons();
                                        applyModelParamsUi(provider);
                                        setStatus("Модель: " + provider.model);
                                    })
                            .setNegativeButton("Отмена", (d, w) ->
                                    setStatus("Модель: " + ProviderClient.displayModel(provider)))
                            .show();
                });
            } catch (Exception e) {
                String message = ProviderClient.friendlyError(e, provider.name);
                runOnUiThread(() -> {
                    setStatus("Ошибка: " + message);
                    showManualModelDialog(provider);
                });
            }
        });
    }

    private ProviderClient.ModelInfo findModelInfo(List<ProviderClient.ModelInfo> models,
                                                    String id) {
        if (id == null || id.isEmpty()) return null;
        for (ProviderClient.ModelInfo info : models) {
            if (id.equals(info.id)) return info;
        }
        return null;
    }

    private String capabilitySummary(ProviderClient.ModelInfo info) {
        List<String> parts = new ArrayList<>();
        if (info.reasoningSupported && !info.reasoningEfforts.isEmpty()) {
            parts.add("reasoning_effort=" + String.join(", ", info.reasoningEfforts));
        }
        if (info.supportsTemperature) parts.add("temperature");
        if (info.supportsTopP) parts.add("top_p");
        if (info.supportsTopK) parts.add("top_k");
        return parts.isEmpty() ? "нет настраиваемых параметров" : String.join(" · ", parts);
    }

    private void showManualModelDialog(ProviderStore.Provider provider) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(4), dp(20), dp(16));
        TextInputLayout layout = field("ID модели");
        TextInputEditText input = input(layout, null);
        input.setSingleLine(true);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setText(ProviderClient.apiModel(provider));
        form.addView(layout);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Модель · " + provider.name)
                .setView(form)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    String value = input.getText() == null ? "" : input.getText().toString().trim();
                    if (value.isEmpty()) {
                        toast("Укажите ID модели");
                        return;
                    }
                    provider.model = value;
                    provider.clearModelConfig(false);
                    providerStore.update(provider);
                    updateSelectionButtons();
                    applyModelParamsUi(provider);
                    setStatus("Модель: " + value);
                    refreshModelConfigIfNeeded();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showProviderDialog() {
        saveConnection();
        saveModelParams();
        final List<ProviderStore.Provider> providers = providerStore.list();
        if (providers.isEmpty()) return;
        String[] labels = new String[providers.size()];
        String activeId = activeProvider().id;
        int selected = 0;
        for (int i = 0; i < providers.size(); i++) {
            ProviderStore.Provider provider = providers.get(i);
            labels[i] = provider.name + (provider.id.equals(activeId) ? "  ✓" : "");
            if (provider.id.equals(activeId)) selected = i;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Провайдер")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    dialog.dismiss();
                    ProviderStore.Provider provider = providers.get(which);
                    providerStore.setActive(provider.id);
                    modelConfigError = "";
                    loadConnectionInputs();
                    updateSelectionButtons();
                    applyModelParamsUi(provider);
                    refreshModelConfigIfNeeded();
                    if (connectionText != null) connectionText.setText("Проверка ещё не выполнялась");
                    setStatus("Провайдер: " + provider.name);
                })
                .setNeutralButton("Добавить", (dialog, which) -> showPresetDialog())
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showPresetDialog() {
        final List<ProviderPresets.Preset> presets = ProviderPresets.all();
        String[] labels = new String[presets.size()];
        for (int i = 0; i < presets.size(); i++) {
            ProviderPresets.Preset preset = presets.get(i);
            labels[i] = preset.name + (preset.description.isEmpty() ? "" : " · " + preset.description);
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Новый провайдер")
                .setItems(labels, (dialog, which) ->
                        showProviderEditor(providerStore.createFromPreset(presets.get(which).id), true))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showProviderEditor(ProviderStore.Provider provider, boolean isNew) {
        if (!isNew) {
            saveConnection();
            saveModelParams();
        }
        boolean existed = providerStore.get(provider.id) != null;
        String oldBase = provider.baseUrl == null ? "" : provider.baseUrl;
        String oldModel = provider.model == null ? "" : provider.model;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(4), dp(20), dp(16));

        TextInputLayout nameLayout = field("Название");
        TextInputEditText nameInput = input(nameLayout, null);
        nameInput.setSingleLine(true);
        nameInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        nameInput.setText(provider.name);
        form.addView(nameLayout);

        TextInputLayout urlLayout = field("Base URL (OpenAI-совместимый)");
        TextInputEditText urlField = input(urlLayout, null);
        urlField.setSingleLine(true);
        urlField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlField.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        urlField.setText(provider.baseUrl);
        form.addView(urlLayout);

        TextInputLayout modelLayout = field("Модель");
        TextInputEditText modelField = input(modelLayout, null);
        modelField.setSingleLine(true);
        modelField.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        modelField.setText(provider.model);
        form.addView(modelLayout);

        TextInputLayout keyLayout = field("Ключ API");
        TextInputEditText keyField = input(keyLayout, null);
        keyField.setSingleLine(true);
        keyField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyField.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        keyField.setText(provider.key);
        form.addView(keyLayout);

        form.addView(muted("Ключ и base URL относятся только к этому провайдеру. Модель можно выбрать из списка или ввести вручную. Параметры STT/TTS настраиваются на вкладке «Голос»."));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(form, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle(isNew ? "Новый провайдер" : "Провайдер")
                .setView(scroll)
                .setPositiveButton("Сохранить", null)
                .setNegativeButton("Отмена", null);
        if (existed && providerStore.list().size() > 1) {
            builder.setNeutralButton("Удалить", null);
        }
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String name = nameInput.getText() == null
                        ? "" : nameInput.getText().toString().trim();
                String base = ProviderClient.normalizeBaseUrl(urlField.getText() == null
                        ? "" : urlField.getText().toString());
                String model = modelField.getText() == null
                        ? "" : modelField.getText().toString().trim();
                String key = keyField.getText() == null
                        ? "" : keyField.getText().toString().trim();
                if (base.isEmpty()) {
                    toast("Укажите base URL провайдера");
                    return;
                }
                if (name.isEmpty()) name = provider.name;
                provider.name = name;
                provider.baseUrl = base;
                provider.model = model;
                provider.key = key;
                if (!base.equals(oldBase) || !model.equals(oldModel)) {
                    provider.clearModelConfig(false);
                }
                boolean makeActive = isNew || provider.id.equals(activeProvider().id);
                if (existed) {
                    providerStore.update(provider);
                    if (makeActive) providerStore.setActive(provider.id);
                } else {
                    providerStore.add(provider, true);
                }
                loadConnectionInputs();
                updateSelectionButtons();
                applyModelParamsUi(provider);
                refreshModelConfigIfNeeded();
                setStatus("Провайдер сохранён: " + provider.name);
                dialog.dismiss();
            });
            if (dialog.getButton(AlertDialog.BUTTON_NEUTRAL) != null) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                    dialog.dismiss();
                    confirmDeleteProvider(provider);
                });
            }
        });
        dialog.show();
    }

    private void confirmDeleteProvider(ProviderStore.Provider provider) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Удалить провайдера?")
                .setMessage(provider.name)
                .setPositiveButton("Удалить", (dialog, which) -> {
                    providerStore.delete(provider.id);
                    loadConnectionInputs();
                    updateSelectionButtons();
                    applyModelParamsUi(activeProvider());
                    refreshModelConfigIfNeeded();
                    if (connectionText != null) connectionText.setText("Проверка ещё не выполнялась");
                    setStatus("Провайдер удалён");
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private float initialTtsRate() {
        float value;
        if (prefs.contains("ttsSource")) {
            value = TtsManager.SOURCE_LOCAL.equals(currentTtsSource())
                    ? prefs.getFloat(LocalTts.PREF_RATE, LocalTts.DEFAULT_RATE)
                    : prefs.getFloat("ttsRate", 1.0f);
        } else {
            value = prefs.getFloat(LocalTts.PREF_RATE, LocalTts.DEFAULT_RATE);
        }
        return Math.max(0.5f, Math.min(1.5f, value));
    }

    private void syncTtsRateSlider() {
        if (ttsRateSlider == null) return;
        float value = TtsManager.SOURCE_LOCAL.equals(currentTtsSource())
                ? prefs.getFloat(LocalTts.PREF_RATE, LocalTts.DEFAULT_RATE)
                : prefs.getFloat("ttsRate", 1.0f);
        value = Math.max(0.5f, Math.min(1.5f, value));
        if (Math.abs(ttsRateSlider.getValue() - value) < 0.001f) return;
        updatingTtsRate = true;
        try {
            ttsRateSlider.setValue(value);
        } catch (Exception ignored) {
            // slider rejected an out-of-step persisted value
        } finally {
            updatingTtsRate = false;
        }
    }

    private String currentTtsSource() {
        if (tts != null) return tts.getSource();
        boolean localAvailable = LocalModels.isLocalTtsAvailable(this);
        String saved = prefs.getString("ttsSource", "");
        if (TtsManager.SOURCE_ANDROID.equals(saved)) return TtsManager.SOURCE_ANDROID;
        if (TtsManager.SOURCE_PROVIDER.equals(saved)) return TtsManager.SOURCE_PROVIDER;
        if (TtsManager.SOURCE_LOCAL.equals(saved)) {
            return localAvailable ? TtsManager.SOURCE_LOCAL : TtsManager.SOURCE_ANDROID;
        }
        ProviderStore.Provider provider = activeProvider();
        if (provider != null && provider.supportsTts) return TtsManager.SOURCE_PROVIDER;
        return localAvailable ? TtsManager.SOURCE_LOCAL : TtsManager.SOURCE_ANDROID;
    }

    private void updateInputButtons() {
        ProviderStore.Provider provider = activeProvider();
        String sttSelected = SpeechInput.selectedSource(this);
        String sttEffective = SpeechInput.effectiveSource(this);
        boolean providerStt = SpeechInput.SOURCE_PROVIDER.equals(sttSelected);
        boolean localAvailable = SpeechInput.localModelsAvailable(this);
        boolean localFull = LocalModels.isVoskInstalled(this)
                && LocalModels.isGigaAmInstalled(this);
        String ttsSource = currentTtsSource();
        boolean providerTts = TtsManager.SOURCE_PROVIDER.equals(ttsSource);
        boolean localTts = TtsManager.SOURCE_LOCAL.equals(ttsSource);
        boolean androidTts = TtsManager.SOURCE_ANDROID.equals(ttsSource);
        boolean localTtsAvailable = LocalModels.isLocalTtsAvailable(this);

        if (sttSourceButton != null) {
            String sttLabel;
            if (providerStt) {
                sttLabel = provider.name;
            } else if (SpeechInput.SOURCE_ANDROID.equals(sttSelected)) {
                sttLabel = "Android (системное)";
            } else {
                sttLabel = localRecognitionLabel();
            }
            sttSourceButton.setText("Распознавание: " + sttLabel);
        }
        if (localDecoderButton != null) {
            updateLocalDecoderButton();
            localDecoderButton.setVisibility(localFull ? View.VISIBLE : View.GONE);
        }
        if (sttProviderModelButton != null) {
            sttProviderModelButton.setVisibility(providerStt ? View.VISIBLE : View.GONE);
            sttProviderModelButton.setText("Модель STT: "
                    + (provider.sttModel == null || provider.sttModel.trim().isEmpty()
                    ? "не задана" : provider.sttModel));
        }
        if (speechRouteText != null) {
            if (providerStt && provider.cloudSttReady()) {
                speechRouteText.setText("Источник: " + provider.name + " · " + provider.sttModel
                        + ". Используется OpenAI-совместимый /audio/transcriptions.");
            } else if (providerStt) {
                String fallback = localAvailable ? localRecognitionSummary()
                        : "Android · системное распознавание (экономный способ)";
                speechRouteText.setText("Выбран провайдер " + provider.name
                        + ", но не хватает ключа или модели STT. Сейчас используется "
                        + fallback + ".");
            } else if (SpeechInput.SOURCE_ANDROID.equals(sttEffective)) {
                speechRouteText.setText("Источник: Android · системное распознавание "
                        + "(экономный способ) — без загрузки моделей. Качество и "
                        + "доступность зависят от системного сервиса распознавания речи.");
            } else {
                speechRouteText.setText("Источник: " + localRecognitionSummary()
                        + " · локальные русские модели · работает полностью офлайн.");
            }
        }

        if (ttsSourceButton != null) {
            String sourceLabel = providerTts ? provider.name
                    : localTts ? "Локальная нейросеть" : "Android TTS";
            ttsSourceButton.setText("Озвучивание: " + sourceLabel);
        }
        if (ttsProviderModelButton != null) {
            ttsProviderModelButton.setVisibility(providerTts ? View.VISIBLE : View.GONE);
            ttsProviderModelButton.setText("Модель TTS: "
                    + (provider.ttsModel == null || provider.ttsModel.trim().isEmpty()
                    ? "не задана" : provider.ttsModel));
        }
        if (ttsProviderVoiceButton != null) {
            ttsProviderVoiceButton.setVisibility(providerTts ? View.VISIBLE : View.GONE);
            ttsProviderVoiceButton.setText("Голос TTS: "
                    + (provider.ttsVoice == null || provider.ttsVoice.trim().isEmpty()
                    ? "не задан" : provider.ttsVoice));
        }
        if (localTtsGroup != null) {
            localTtsGroup.setVisibility(localTts ? View.VISIBLE : View.GONE);
        }
        if (androidTtsGroup != null) {
            androidTtsGroup.setVisibility(androidTts ? View.VISIBLE : View.GONE);
        }
        if (ttsRateBlock != null) {
            ttsRateBlock.setVisibility((localTts || androidTts) ? View.VISIBLE : View.GONE);
        }
        syncTtsRateSlider();
        if (ttsPitchBlock != null) {
            ttsPitchBlock.setVisibility(androidTts ? View.VISIBLE : View.GONE);
        }
        if (ttsRouteText != null) {
            if (providerTts && provider.cloudTtsReady()) {
                ttsRouteText.setText("Источник: " + provider.name + " · " + provider.ttsModel
                        + (provider.ttsVoice == null || provider.ttsVoice.isEmpty()
                        ? "" : " · " + provider.ttsVoice)
                        + ". При ошибке автоматически используется Android TTS.");
            } else if (providerTts) {
                ttsRouteText.setText("Выбран провайдер " + provider.name
                        + ", но не хватает ключа, модели или голоса TTS. Сейчас используется Android TTS.");
            } else if (localTts) {
                String voice = tts != null ? tts.getLocalVoiceLabel()
                        : LocalTts.voices().get(0).displayName();
                ttsRouteText.setText("Источник: локальная нейросеть · " + voice
                        + " · локальная русская модель · работает полностью офлайн. "
                        + "При ошибке автоматически используется Android TTS.");
            } else {
                ttsRouteText.setText("Источник: Android TTS"
                        + (tts != null ? " · " + tts.getEngineLabel()
                        + " · " + tts.getVoiceLabel() : "")
                        + ". Локальную нейросеть и провайдерское озвучивание можно выбрать выше."
                        + (localTtsAvailable ? "" : " Локальная нейросеть появится после загрузки моделей."));
            }
        }
        updateEndpointUi();
    }

    private void setStatus(String value) {
        if (statusText != null) statusText.setText(value);
    }

    private String shortModel(String model) {
        if (model == null) return "";
        int idx = model.lastIndexOf('/');
        return idx >= 0 ? model.substring(idx + 1) : model;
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

    private void toast(String value) {
        Toast.makeText(this, value, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onPause() {
        ModelDownloadManager.get().removeListener(modelDownloadListener);
        stopAnimationPreview();
        saveModelParams();
        saveConnection();
        if (instructionInput != null && instructionInput.getText() != null) {
            prefs.edit()
                    .putString("customInstruction", instructionInput.getText().toString().trim())
                    .apply();
        }
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putInt("settings_tab", selectedTabIndex);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onDestroy() {
        ModelDownloadManager.get().removeListener(modelDownloadListener);
        stopAnimationPreview();
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener);
        executor.shutdownNow();
        if (testVoiceWave != null) {
            testVoiceWave.setActive(false);
            testVoiceWave = null;
        }
        if (tts != null) {
            tts.shutdown();
            tts = null;
        }
        super.onDestroy();
    }

}
