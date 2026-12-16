# Voice Assistant — Android

Android-приложение `com.opencode.voice` с отображаемым именем **Voice Assistant**.
Пакет оставлен прежним, чтобы сохранить роль ассистента и обработчик
`android.intent.action.VOICE_COMMAND`.

## Возможности

- голосовой и текстовый режим с общей историей;
- непрерывный диалог: прослушивание сразу и после ответа, таймаут по тишине;
- провайдеры моделей: OpenCode Go (по умолчанию), OpenAI, OpenRouter, Groq,
  Mistral, DeepSeek, Together AI и свои OpenAI-совместимые серверы;
- несколько провайдеров, выбор активного и модели из `/models`;
- параметры модели из конфига: `reasoning_effort` (уровни как есть),
  `temperature`, `top_p`, `top_k`; неподдерживаемые скрываются;
- ключи API шифруются Android Keystore (AES-GCM) и не лежат в открытом виде;
- системное распознавание Android `SpeechRecognizer` и Android TTS;
- локальное распознавание речи: Vosk (partial/endpointing) + GigaAM v3 CTC
  int8 (MIT, пунктуация, финальная расшифровка, файлы/видео) с выбором
  декодера в настройках («GigaAM v3 + Vosk» или лёгкий режим «только Vosk»
  для слабых телефонов) и офлайн-озвучка:
  Silero TTS v5.6 на ONNX Runtime (5 голосов 48 кГц: «Ксения», «Ксения-2»,
  «Бая», «Айдар», «Евгений», умная нормализация текста и ударения) + старые
  голоса Piper 1.5 FP32 («Ирина», «Денис», «Дмитрий», «Руслан»); Android TTS
  и провайдерский TTS остаются выбираемыми источниками;
- умное завершение речи (Vosk endpoint + адаптивный RMS-детектор + эвристика
  незаконченной фразы; ~1 с для законченной реплики, до ~2.5 с для
  незаконченной; можно вернуть фиксированную паузу тумблером);
- голосовые сообщения в чате: кнопка отправки с микрофоном при пустом поле,
  запись по удержанию (красная точка вместо скрепки, таймер, подсказка и
  отмена смахиванием влево), увеличенная кнопка с круговой волной вокруг неё;
  декодирование тем же путём, что и голосовой чат, с отправкой текстом;
- 10 выбираемых стилей анимации (вкладка «Вид», по умолчанию «Плазма», второй
  «Эквалайзер», без деления на группы) вокруг сферы и кнопки записи с живым
  предпросмотром; в покое
  анимация едва заметна, при активации/голосе интенсивность сильно растёт;
  в чате волна появляется только при удержании кнопки записи, кнопка
  увеличивается почти вдвое (выше блока ввода), а волна выходит за рамки
  блока ввода;
- экран не отключается в голосовом режиме во время активных процессов
  (прослушивание, распознавание, агент, озвучивание);
- вибрация при старте микрофона и отмене (включена по умолчанию, отключается в
  настройках) и отключаемый звук микрофона (по умолчанию выключен; восходящий
  сигнал при старте, нисходящий при отмене) — в конце вкладки «Голос» перед
  голосовыми подтверждениями;
- опциональные STT/TTS провайдера через OpenAI-совместимые
  `/audio/transcriptions` и `/audio/speech`; модели фильтруются по
  `/models` (`transcription`/`speech`), голоса берутся из конфига или
  встроенного списка провайдера, с ручным вводом как fallback; источник
  выбирается в одном месте на вкладке «Голос»;
- голосовые субтитры ответа синхронизированы с речью; два стиля — «Блок
  текста» (окно до 5 строк, старые строки уходят по мере озвучки) и «Бегущая
  строка» (подсветка слова, плавная прокрутка, затухание у краёв);
- сессии: создание, открытие, переименование, удаление, автозаголовок;
- настройки по темам: «Модель», «Чаты», «Голос», «Система», «Статистика»,
  «Инструменты», «Вид»;
- инструменты телефона: геолокация, файлы (универсальный поиск с фильтрами,
  чтение/вложения, создание/перезапись/удаление/копирование/перемещение в SAF с
  backup, restore, diff, артефактами и редактором), анализ видео (кадры и речь;
  STT по настройкам «Голос»), управление музыкой и действия
  (ссылки, приложения, будильник, таймер, «Поделиться», уведомления, батарея,
  сеть, текущее время, календарь, напоминания);
- режим агента: план, карточка шагов, динамический цикл, streaming, остановка,
  подтверждения опасных/неизвестных инструментов, режимы Чат/План/Агент,
  артефакты, команды `/имя`, помощники explore (read-only, включая
  параллельные) и writer (запись файлов с подтверждением), отдельные модели
  ролей и оценка стоимости, а также фоновое выполнение (`docs/agent.md`);
- статистика запросов, токенов, голоса и MCP-инструментов;
- вложения: изображения, текст, JSON, CSV, PDF; большие файлы — как вложение
  до 200 МБ;
- 8 тем, включая OLED;
- роль ассистента Android: `VoiceInteractionService`,
  `VoiceInteractionSessionService`, `RecognitionService`, `RoleManager`;
- триггеры: `VOICE_COMMAND`, `ACTION_ASSIST`, `VOICE_ASSIST`, media-button,
  плитка быстрых настроек;
- headless-режим при заблокированном экране/выключенном дисплее;
- MCP-клиент: погода/поиск/курсы, готовый Exa Web Search и внешние HTTP MCP;
- доступ к геоданным для погоды и запросов «где я»;
- инструменты файлов и музыки с запросом разрешений при включении.

## Сборка

Требования: JDK 17+, Android SDK 35.

```bash
cd android
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

В `app/libs` лежат `sherpa-onnx-2.0.4.aar` (без встроенной `libonnxruntime.so`),
`onnxruntime-android-1.28.2.aar` (общая ORT 1.28.2 для sherpa-onnx и Silero) и
`piper-phonemize-1.6.1.aar`. Русские Piper-модели — в
`app/src/main/assets/piper`, Silero v5.6 ONNX-модели и словари — в
`app/src/main/assets/silero`, GigaAM v3 CTC int8 — в
`app/src/main/assets/asr/gigaam` (модель разбита на три части <100 МБ для
GitHub; в лёгком режиме «только Vosk» не извлекается). Сборка ограничена
`arm64-v8a`; модели Vosk, GigaAM, Piper, Silero и espeak-ng извлекаются в
приватную папку приложения при первом использовании. Debug-APK ~612 МБ.

## Release-подпись

1. Создать keystore:
   ```bash
   keytool -genkeypair -v \
     -keystore release/voice-assistant.jks \
     -alias voice-assistant \
     -keyalg RSA -keysize 4096 -validity 10000
   ```
2. Скопировать `keystore.properties.example` в `keystore.properties` и заполнить.
3. Собрать:
   ```bash
   ./gradlew assembleRelease
   ```
4. APK: `app/build/outputs/apk/release/app-release.apk`.

`keystore.properties`, `*.jks` и `release/` не попадают в git.

Правила релиза и публикации зафиксированы в
`.agents/skills/voice-assistant-release/SKILL.md`: по умолчанию собирается и
устанавливается только debug-APK; release публикуется в GitHub только по явному
запросу и никогда не устанавливается на телефон поверх debug.

## Установка

```bash
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant com.opencode.voice android.permission.RECORD_AUDIO
adb shell pm grant com.opencode.voice android.permission.BLUETOOTH_CONNECT
adb shell pm grant com.opencode.voice android.permission.POST_NOTIFICATIONS
adb shell pm grant com.opencode.voice android.permission.ACCESS_COARSE_LOCATION
adb shell pm grant com.opencode.voice android.permission.ACCESS_FINE_LOCATION
```

После установки: «Настройки → Модель» → выбрать провайдера. Для OpenCode он уже
создан из старых настроек; для нового провайдера нажать «Провайдер → Добавить».
Затем указать base URL и ключ в блоке «Подключение» → «Проверить ключ и параметры
модели». Источники STT/TTS выбираются на вкладке «Голос».

## Архитектура

```text
MainActivity / SettingsActivity / VoiceSessionService
  ├─ SpeechInput.create → VoskSpeechInput (Vosk + GigaAsr) или CloudSpeechInput
  ├─ SpeechInput.startVoiceNote → голосовые сообщения в чате тем же декодером
  ├─ VoiceWaveRenderer / VoiceWaveRingView → волны сферы и кнопки записи
  ├─ GigaAsr → GigaAM v3 (sherpa-onnx) для финальной речи/файлов/видео
  ├─ AgentEngine → ProviderClient → OpenAI-совместимый API
  ├─ ProviderStore + SecureKeyStore → провайдеры и зашифрованные ключи
  ├─ McpManager → встроенные инструменты / внешний HTTP MCP
  ├─ ChatStore / LocalStats
  ├─ LocalTts → SileroTts (ONNX 48 кГц) / Piper (sherpa-onnx 22 кГц)
  ├─ TtsManager (Silero / Piper / Android / provider)
  └─ SyncedTickerView / BlockSubtitleView → субтитры по прогрессу речи
```

Провайдерские заголовки добавляются только по настройке провайдера: сейчас это
`x-opencode-session` для OpenCode. Остальные запросы используют стандартный
`Authorization: Bearer …`.

Внешний MCP-сервер для Windows 11 — отдельный проект, не входит в этот
репозиторий. Приложение подключает его через настройки MCP по URL и токену.

## Ограничения

- Android-распознавание зависит от системного сервиса Android/Google; офлайн-режим
  требует установленного офлайн-пакета.
- OpenCode Go не предоставляет STT/TTS-модели; для него используются Android
  `SpeechRecognizer` и Android TTS.
- Провайдерские STT/TTS требуют поддержки `/audio/transcriptions` и
  `/audio/speech`; иначе приложение использует Android.
- Локальные stdio-MCP на телефоне не запускаются; только HTTP MCP.
- Wake word не реализован: обычному APK недоступен системный hotword.
