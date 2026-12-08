package com.opencode.voice;

import android.Manifest;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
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
import android.widget.LinearLayout;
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

import org.json.JSONArray;
import org.json.JSONObject;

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

    private TextInputEditText urlInput;
    private TextInputEditText tokenInput;
    private TextView statusText;
    private TextView connectionText;

    private MaterialButton providerButton;
    private MaterialButton modelButton;
    private MaterialButton mcpButton;
    private MaterialButton styleButton;
    private MaterialButton sessionOpenButton;
    private MaterialButton startScreenButton;
    private TextInputEditText instructionInput;
    private MaterialButton ttsEngineButton;
    private MaterialButton ttsVoiceButton;
    private MaterialButton offlineSpeechButton;
    private LinearLayout androidTtsGroup;
    private MaterialButton checkButton;
    private MaterialButton roleButton;
    private TextView roleStatusText;
    private MaterialButton testVoiceButton;
    private MaterialButton refreshStatsButton;
    private LinearLayout statsContainer;
    private LinearLayout mcpContainer;
    private McpManager mcpManager;
    private TextView locationStatusText;
    private MaterialButton locationPermissionButton;

    private TabLayout tabLayout;
    private final List<View> pages = new ArrayList<>();

    private SharedPreferences prefs;
    private String selectedProvider = "";
    private String selectedModel = "";
    private final LinkedHashSet<String> selectedMcp = new LinkedHashSet<>();

    private TtsManager tts;
    private boolean checkingConnection = false;
    private String appliedTheme = "";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private interface FloatConsumer {
        void accept(float value);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeManager.themeRes(this));
        super.onCreate(savedInstanceState);
        appliedTheme = ThemeManager.current(this);
        prefs = getSharedPreferences("opencode_voice", MODE_PRIVATE);
        mcpManager = new McpManager(this);
        selectedProvider = prefs.getString("provider", "");
        selectedModel = prefs.getString("model", "");
        selectedMcp.clear();
        selectedMcp.addAll(prefs.getStringSet("mcpServers", Collections.emptySet()));

        buildUi();
        tts = new TtsManager(this, new TtsManager.Listener() {
            @Override
            public void onTtsStateChanged() {
                if (isFinishing() || isDestroyed()) return;
                updateTtsButtons();
            }

            @Override
            public void onSpeakingChanged(boolean speaking) {
                // no special UI in settings
            }
        });
        updateTtsButtons();
        updateSelectionButtons();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!appliedTheme.equals(ThemeManager.current(this))) {
            recreate();
            return;
        }
        if (tts != null) tts.refresh();
        updateTtsButtons();
        updateRoleStatus();
        updateLocationPermissionUi();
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
        root.addView(tabLayout, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout pagesContainer = new FrameLayout(this);
        root.addView(pagesContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        buildModelPage(pagesContainer);
        buildChatPage(pagesContainer);
        buildVoicePage(pagesContainer);
        buildConnectionPage(pagesContainer);
        buildStatsPage(pagesContainer);
        buildMcpPage(pagesContainer);
        buildThemePage(pagesContainer);

        tabLayout.setTabMode(TabLayout.MODE_SCROLLABLE);
        tabLayout.addTab(tabLayout.newTab().setText("Модель"));
        tabLayout.addTab(tabLayout.newTab().setText("Чаты"));
        tabLayout.addTab(tabLayout.newTab().setText("Голос"));
        tabLayout.addTab(tabLayout.newTab().setText("Связь"));
        tabLayout.addTab(tabLayout.newTab().setText("Статистика"));
        tabLayout.addTab(tabLayout.newTab().setText("MCP"));
        tabLayout.addTab(tabLayout.newTab().setText("Вид"));
        tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                showPage(tab.getPosition());
                if (tab.getPosition() == 4) loadStats();
                if (tab.getPosition() == 5) refreshMcpList();
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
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
        tabLayout.selectTab(tabLayout.getTabAt(0));
        showPage(0);
    }

    private void buildModelPage(FrameLayout container) {
        LinearLayout content = newPage(container);
        content.addView(sectionTitle("Провайдер и модель"));
        MaterialCardView card = card();
        LinearLayout cardContent = cardContent(card);

        providerButton = secondaryButton("Провайдер: OpenCode Go");
        providerButton.setEnabled(false);
        cardContent.addView(providerButton);

        modelButton = secondaryButton("Модель: " + OpenCodeClient.displayModel(selectedModel));
        modelButton.setOnClickListener(v -> fetchDirectModels());
        cardContent.addView(modelButton);

        mcpButton = secondaryButton("MCP: 0 включено");
        mcpButton.setOnClickListener(v -> {
            if (tabLayout == null) return;
            TabLayout.Tab tab = tabLayout.getTabAt(5);
            if (tab != null) tab.select();
        });
        cardContent.addView(mcpButton);

        cardContent.addView(muted("MCP-серверы включаются в отдельной вкладке. Встроенные инструменты работают без ключей, свой сервер можно добавить по HTTP."));
        content.addView(card);

        content.addView(sectionTitle("Параметры ответа"));
        MaterialCardView paramsCard = card();
        LinearLayout params = cardContent(paramsCard);
        addSlider(params, "Температура", 0f, 1.5f, 0.05f,
                prefs.getFloat("temperature", 0.3f), 2, value ->
                        prefs.edit().putFloat("temperature", value).apply());
        params.addView(muted("Для коротких голосовых ответов обычно достаточно температуры 0.2–0.5."));
        content.addView(paramsCard);

        content.addView(sectionTitle("Сессии"));
        MaterialCardView sessionCard = card();
        LinearLayout sessionContent = cardContent(sessionCard);
        sessionContent.addView(muted("Диалоги, история, создание, переименование и удаление — в меню на главном экране."));
        content.addView(sessionCard);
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

        content.addView(sectionTitle("Вложения"));
        MaterialCardView filesCard = card();
        LinearLayout files = cardContent(filesCard);
        files.addView(muted("В чате можно прикрепить фото, текст, JSON, CSV или другой файл до 5 МБ. Текстовые файлы передаются модели как текст, изображения — как изображения; для фото нужна модель с поддержкой vision."));
        content.addView(filesCard);

        updateChatButtons();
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

    private void buildVoicePage(FrameLayout container) {
        LinearLayout content = newPage(container);

        content.addView(sectionTitle("Ввод и вывод"));
        MaterialCardView routeCard = card();
        LinearLayout routeContent = cardContent(routeCard);
        routeContent.addView(text("Приложение всегда использует активное устройство."));
        routeContent.addView(muted("Если подключены Bluetooth-наушники с микрофоном, запись идёт с их микрофона, а ответ звучит в наушники. Если наушников нет — используется микрофон и динамик телефона. Отдельного переключателя нет."));
        content.addView(routeCard);

        content.addView(sectionTitle("Озвучивание ответов"));
        MaterialCardView ttsCard = card();
        LinearLayout ttsContent = cardContent(ttsCard);

        androidTtsGroup = new LinearLayout(this);
        androidTtsGroup.setOrientation(LinearLayout.VERTICAL);

        ttsEngineButton = secondaryButton("Android-движок: системный");
        ttsEngineButton.setOnClickListener(v -> showTtsEngineDialog());
        androidTtsGroup.addView(ttsEngineButton);

        ttsVoiceButton = secondaryButton("Android-голос: системный");
        ttsVoiceButton.setOnClickListener(v -> showVoiceDialog());
        androidTtsGroup.addView(ttsVoiceButton);
        ttsContent.addView(androidTtsGroup);

        offlineSpeechButton = secondaryButton("");
        offlineSpeechButton.setOnClickListener(v -> {
            boolean next = !prefs.getBoolean("speechOffline", false);
            prefs.edit().putBoolean("speechOffline", next).apply();
            updateInputButtons();
        });
        ttsContent.addView(offlineSpeechButton);
        ttsContent.addView(muted("Распознавание выполняет системный сервис Android на телефоне. Офлайн-режим работает, только если на устройстве установлен офлайн-пакет распознавания."));

        addSlider(ttsContent, "Скорость речи", 0.5f, 1.5f, 0.05f,
                prefs.getFloat("ttsRate", 1.0f), 1, value -> {
                    prefs.edit().putFloat("ttsRate", value).apply();
                    if (tts != null) tts.setRate(value);
                });
        addSlider(ttsContent, "Высота голоса (Android)", 0.5f, 1.5f, 0.05f,
                prefs.getFloat("ttsPitch", 1.0f), 1, value -> {
                    if (tts != null) tts.setPitch(value);
                });

        testVoiceButton = secondaryButton("Проверить голос");
        testVoiceButton.setOnClickListener(v -> testVoice());
        ttsContent.addView(testVoiceButton);
        ttsContent.addView(muted("Озвучивание идёт через системный TTS-движок. Нейросетевые голоса Google доступны, если они установлены на телефоне."));
        content.addView(ttsCard);
        updateInputButtons();
    }

    private void buildConnectionPage(FrameLayout container) {
        LinearLayout content = newPage(container);
        content.addView(sectionTitle("Подключение"));
        MaterialCardView card = card();
        LinearLayout cardContent = cardContent(card);

        TextInputLayout urlLayout = field("Базовый URL OpenCode");
        urlInput = input(urlLayout, null);
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setText(prefs.getString("apiBaseUrl", OpenCodeClient.DEFAULT_BASE_URL));
        cardContent.addView(urlLayout);

        TextInputLayout tokenLayout = field("Ключ OpenCode");
        tokenInput = input(tokenLayout, null);
        tokenInput.setSingleLine(true);
        tokenInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        tokenInput.setText(prefs.getString("apiKey", ""));
        cardContent.addView(tokenLayout);

        checkButton = primaryButton("Проверить ключ");
        checkButton.setOnClickListener(v -> checkConnection());
        cardContent.addView(checkButton);

        connectionText = new TextView(this);
        connectionText.setText("Проверка ещё не выполнялась");
        connectionText.setTextSize(13);
        connectionText.setTextColor(ThemeManager.color(this, R.color.text_muted));
        connectionText.setLineSpacing(dp(2), 1f);
        connectionText.setPadding(0, dp(10), 0, 0);
        cardContent.addView(connectionText);
        cardContent.addView(muted("Ключ хранится только в приватных настройках телефона и отправляется напрямую в OpenCode. Компьютер, runtime, Whisper и Cloudflare-туннель больше не нужны."));
        content.addView(card);

        content.addView(sectionTitle("Системная интеграция"));
        MaterialCardView roleCard = card();
        LinearLayout roleContent = cardContent(roleCard);
        roleStatusText = muted("");
        roleContent.addView(roleStatusText);
        roleButton = secondaryButton("Сделать ассистентом по умолчанию");
        roleButton.setOnClickListener(v -> requestAssistantRole());
        roleContent.addView(roleButton);
        roleContent.addView(muted("Роль ассистента — стандартный механизм Android. Если телефон поддерживает жест или кнопку вызова ассистента, система будет открывать Voice Assistant."));
        roleContent.addView(muted("Always-on wake word для обычного APK недоступен: Android отдаёт системный hotword только привилегированным/системным приложениям. Здесь используются системный жест и кнопка наушников."));
        content.addView(roleCard);
        updateRoleStatus();

        content.addView(sectionTitle("Триггер"));
        MaterialCardView triggerCard = card();
        LinearLayout triggerContent = cardContent(triggerCard);
        triggerContent.addView(muted("Долгое нажатие на сенсор наушников обрабатывает сам наушник: он отправляет системе команду VOICE_COMMAND. Приложение зарегистрировано как обработчик этой команды и как ассистент по умолчанию. Другие гарнитуры могут отправлять её своей кнопкой ассистента."));
        content.addView(triggerCard);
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
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_LOCATION_PERMISSION) {
            updateLocationPermissionUi();
            boolean granted = false;
            for (int result : grantResults) {
                if (result == PackageManager.PERMISSION_GRANTED) {
                    granted = true;
                    break;
                }
            }
            setStatus(granted ? "Геоданные доступны" : "Геоданные: разрешение не выдано");
        }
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
        content.addView(muted("OpenCode Go — подписка; её точная стоимость не передаётся API. Здесь показано фактическое использование токенов и запросов."));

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
        content.addView(sectionTitle("MCP-серверы"));
        content.addView(muted("Встроенные инструменты работают сразу: погода, поиск в интернете, курсы валют и геоданные. Можно добавить свой MCP-сервер по HTTP (JSON-RPC)."));
        locationStatusText = muted("");
        content.addView(locationStatusText);
        locationPermissionButton = secondaryButton("Разрешить геоданные");
        locationPermissionButton.setOnClickListener(v -> requestPermissions(new String[]{
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION
        }, REQ_LOCATION_PERMISSION));
        content.addView(locationPermissionButton);
        updateLocationPermissionUi();
        mcpContainer = new LinearLayout(this);
        mcpContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(mcpContainer);
        MaterialButton add = primaryButton("Добавить MCP-сервер");
        add.setIconResource(R.drawable.ic_add);
        add.setOnClickListener(v -> showAddMcpDialog());
        content.addView(add);
        content.addView(muted("Быстрый тумблер включает или отключает сервер для следующих запросов. Удаление убирает сервер из списка."));
        refreshMcpList();
    }

    private void refreshMcpList() {
        if (mcpContainer == null) return;
        mcpContainer.removeAllViews();
        for (final McpManager.Server server : mcpManager.list()) {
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
            String kind = server.isBuiltin() ? "встроенный" : "HTTP MCP";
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

            card.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            mcpContainer.addView(card);
        }
        updateSelectionButtons();
    }

    private void showAddMcpDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(4), dp(20), dp(16));

        TextInputLayout nameLayout = field("Название");
        TextInputEditText nameInput = input(nameLayout, null);
        nameInput.setSingleLine(true);
        nameInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        form.addView(nameLayout);

        TextInputLayout urlLayout = field("URL MCP-сервера");
        TextInputEditText urlInput = input(urlLayout, null);
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        form.addView(urlLayout);

        TextInputLayout tokenLayout = field("Токен (необязательно)");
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

            statsContainer.removeAllViews();
            statsContainer.addView(metricRow(
                    metricCard("Запросы", number(requests), "голосовых: " + number(voice), ThemeManager.color(this, R.color.primary)),
                    metricCard("Ошибки", number(failed), "из " + number(requests), ThemeManager.color(this, R.color.error))
            ));
            statsContainer.addView(metricRow(
                    metricCard("Токены", compactNumber(total),
                            "prompt " + compactNumber(prompt) + " · completion " + compactNumber(completion),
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
                    modelsContent.addView(statBar(
                            item.optInt("requests", 0) + " запросов · " + compactNumber(item.optLong("totalTokens", 0)) + " токенов",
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
        providerButton.setText("Провайдер: OpenCode Go");
        modelButton.setText("Модель: " + OpenCodeClient.displayModel(selectedModel));
        if (mcpManager != null) {
            mcpButton.setText("MCP: " + mcpManager.enabledCount() + " включено");
        }
    }

    private void updateTtsButtons() {
        if (ttsEngineButton == null || ttsVoiceButton == null) return;
        if (tts == null) {
            ttsEngineButton.setText("Android-движок: системный");
            ttsVoiceButton.setText("Android-голос: системный");
        } else {
            ttsEngineButton.setText("Android-движок: " + tts.getEngineLabel());
            ttsVoiceButton.setText("Android-голос: " + tts.getVoiceLabel());
        }
        updateInputButtons();
    }

    private void testVoice() {
        String phrase = "Проверка голоса. Это тестовая фраза.";
        if (tts != null) tts.speak(phrase);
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

    private void saveConnection() {
        if (urlInput == null || tokenInput == null) return;
        prefs.edit()
                .putString("apiBaseUrl", urlInput.getText() == null ? "" : urlInput.getText().toString().trim())
                .putString("apiKey", tokenInput.getText() == null ? "" : tokenInput.getText().toString().trim())
                .apply();
    }

    private String normalizeBaseUrl() {
        if (urlInput == null) return OpenCodeClient.DEFAULT_BASE_URL;
        return OpenCodeClient.normalizeBaseUrl(
                urlInput.getText() == null ? "" : urlInput.getText().toString());
    }

    private String apiKey() {
        return tokenInput == null || tokenInput.getText() == null
                ? prefs.getString("apiKey", "").trim()
                : tokenInput.getText().toString().trim();
    }

    private void checkConnection() {
        saveConnection();
        String key = apiKey();
        if (key.isEmpty()) {
            setStatus("Укажите ключ OpenCode");
            if (connectionText != null) connectionText.setText("Ключ не указан");
            return;
        }
        checkingConnection = true;
        setStatus("Проверяю ключ...");
        if (connectionText != null) connectionText.setText("Проверяю...");
        final String base = normalizeBaseUrl();
        executor.execute(() -> {
            try {
                List<String> models = OpenCodeClient.listModels(key, base);
                runOnUiThread(() -> {
                    checkingConnection = false;
                    if (connectionText != null) {
                        connectionText.setText("OpenCode доступен\n"
                                + "Моделей: " + models.size() + "\n"
                                + "Текущая: " + OpenCodeClient.displayModel(selectedModel));
                    }
                    setStatus("Онлайн · OpenCode");
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    checkingConnection = false;
                    if (connectionText != null) {
                        connectionText.setText("Не удалось проверить ключ\n"
                                + OpenCodeClient.friendlyError(e));
                    }
                    setStatus("Ошибка: " + OpenCodeClient.friendlyError(e));
                });
            }
        });
    }

    private void fetchDirectModels() {
        saveConnection();
        final String key = apiKey();
        if (key.isEmpty()) {
            setStatus("Сначала укажите ключ OpenCode на вкладке «Связь»");
            return;
        }
        setStatus("Загружаю модели...");
        final String base = normalizeBaseUrl();
        executor.execute(() -> {
            try {
                final List<String> models = OpenCodeClient.listModels(key, base);
                runOnUiThread(() -> {
                    if (models.isEmpty()) {
                        setStatus("OpenCode не вернул модели");
                        return;
                    }
                    String[] labels = new String[models.size()];
                    int selected = 0;
                    String current = OpenCodeClient.displayModel(selectedModel);
                    for (int i = 0; i < models.size(); i++) {
                        labels[i] = models.get(i);
                        if (models.get(i).equals(current)) selected = i;
                    }
                    final int initial = selected;
                    new MaterialAlertDialogBuilder(this)
                            .setTitle("Модель OpenCode")
                            .setSingleChoiceItems(labels, initial, (dialog, which) -> {
                                selectedModel = models.get(which);
                                prefs.edit().putString("model", selectedModel).apply();
                                updateSelectionButtons();
                                setStatus("Модель: " + selectedModel);
                                dialog.dismiss();
                            })
                            .setNegativeButton("Отмена", null)
                            .show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> setStatus("Ошибка: " + OpenCodeClient.friendlyError(e)));
            }
        });
    }

    private void updateInputButtons() {
        if (offlineSpeechButton != null) {
            offlineSpeechButton.setText("Офлайн-распознавание: "
                    + (prefs.getBoolean("speechOffline", false) ? "включено" : "выключено"));
        }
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
        saveConnection();
        if (instructionInput != null && instructionInput.getText() != null) {
            prefs.edit()
                    .putString("customInstruction", instructionInput.getText().toString().trim())
                    .apply();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        if (tts != null) {
            tts.shutdown();
            tts = null;
        }
        super.onDestroy();
    }

}
