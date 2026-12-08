# Voice Assistant — Android

Android-приложение `com.opencode.voice` с отображаемым именем **Voice Assistant**.
Пакет оставлен прежним, чтобы сохранить роль ассистента и обработчик
`android.intent.action.VOICE_COMMAND`.

## Возможности

- голосовой и текстовый режим с общей историей;
- непрерывный диалог: прослушивание сразу и после ответа, таймаут по тишине;
- системное распознавание Android `SpeechRecognizer`;
- прямой OpenCode Go API без промежуточного runtime;
- Android TTS с выбором движка/голоса;
- сессии: создание, открытие, переименование, удаление, автозаголовок;
- настройки модели, стиля, стартового экрана, инструкции, TTS, тем;
- статистика запросов, токенов, голоса и MCP-инструментов;
- вложения: изображения, текст, JSON, CSV, PDF до 5 МБ;
- 8 тем, включая OLED;
- роль ассистента Android: `VoiceInteractionService`,
  `VoiceInteractionSessionService`, `RecognitionService`, `RoleManager`;
- триггеры: `VOICE_COMMAND`, `ACTION_ASSIST`, `VOICE_ASSIST`, media-button,
  плитка быстрых настроек;
- headless-режим при заблокированном экране/выключенном дисплее;
- MCP-клиент: встроенные погода/поиск/курсы/геоданные и внешние HTTP MCP;
- доступ к геоданным для погоды и запросов «где я».

## Сборка

Требования: JDK 17+, Android SDK 35.

```bash
cd android
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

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

## Установка

```bash
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant com.opencode.voice android.permission.RECORD_AUDIO
adb shell pm grant com.opencode.voice android.permission.BLUETOOTH_CONNECT
adb shell pm grant com.opencode.voice android.permission.POST_NOTIFICATIONS
adb shell pm grant com.opencode.voice android.permission.ACCESS_COARSE_LOCATION
adb shell pm grant com.opencode.voice android.permission.ACCESS_FINE_LOCATION
```

После установки: «Настройки → Связь» → ключ OpenCode → «Проверить ключ».

## Архитектура

```text
MainActivity / SettingsActivity
  ├─ SpeechInput → системный SpeechRecognizer
  ├─ AgentEngine → OpenCodeClient → OpenCode API
  ├─ McpManager → встроенные инструменты / внешний HTTP MCP
  ├─ ChatStore / LocalStats
  └─ TtsManager → Android TTS
```

Внешний MCP-сервер для Windows 11 — отдельный проект, не входит в этот
репозиторий. Приложение подключает его через настройки MCP по URL и токену.

## Ограничения

- Распознавание зависит от системного сервиса Android/Google; офлайн-режим
  требует установленного офлайн-пакета.
- OpenCode Go не предоставляет TTS/STT-модели; TTS — системный Android.
- Локальные stdio-MCP на телефоне не запускаются; только HTTP MCP.
- Wake word не реализован: обычному APK недоступен системный hotword.
- Это debug/release-проект-приложение; для публикации нужен собственный
  release keystore и защита ключа OpenCode.
