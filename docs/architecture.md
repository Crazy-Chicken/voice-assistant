# Архитектура

## Главный принцип

Всё, кроме inference модели, работает на телефоне. Нет runtime на ПК, Whisper,
Piper, Cloudflare-туннеля и PC-скриптов.

## Поток данных

1. Триггер: long-press сенсора наушников (`VOICE_COMMAND`), кнопка/жест
   ассистента, плитка быстрых настроек или media-button.
2. `VoiceLauncher` выбирает:
   - экран включён и телефон разблокирован → `MainActivity`;
   - экран выключен/заблокирован → `VoiceSessionService` (foreground, микрофон).
3. `SpeechInput` запускает системный `SpeechRecognizer` с языком `ru-RU`.
   При наличии Bluetooth-гарнитуры приложение пытается включить SCO/HFP.
4. Распознанный текст сохраняется в локальную сессию.
5. `AgentEngine` отправляет историю и включённые MCP-инструменты напрямую в
   `https://opencode.ai/inference/go/openai/v1/chat/completions`.
6. Если модель вызывает инструмент, `McpManager` выполняет его на телефоне
   (встроенный HTTP API или пользовательский MCP по HTTP JSON-RPC), результат
   возвращается модели; цикл до 6 шагов.
7. Ответ сохраняется в `ChatStore`, статистика — в `LocalStats`.
8. В голосовом режиме `TtsManager` озвучивает ответ через Android TTS;
   в текстовом — только показывает в чате.

## Компоненты Android

- `MainActivity` — голосовой экран, чат, сессии, вложения, настройки темы.
- `SettingsActivity` — модель, MCP, чаты, голос, ключ OpenCode, статистика, темы.
- `SpeechInput` — обёртка `SpeechRecognizer`, отмена и уровни RMS.
- `OpenCodeClient` — прямой OpenAI-совместимый клиент, повторы, tools.
- `AgentEngine` — цикл model → tool calls → MCP → model.
- `McpManager` — встроенные погода/поиск/курсы/геоданные и пользовательские HTTP MCP.
  Windows-сервер для ПК/ТВ/Station — отдельный проект, не входящий в этот
  репозиторий.
- `LocationProvider` — одноразовое определение координат и обратное геокодирование.
- `ChatStore` — локальные сессии в `SharedPreferences`.
- `LocalStats` — локальные счётчики запросов/токенов/голоса/инструментов.
- `TtsManager` — Android TTS.
- `VoiceSessionService` — headless-сценарий для заблокированного экрана.
- `VoiceOrbView` — анимация записи и озвучивания.
- `OpenCodeVoiceInteractionService` + `OpenCodeVoiceSessionService` — роль
  ассистента Android.
- `OpenCodeTileService`, `MediaButtonReceiver`, `VoiceCommandActivity` —
  дополнительные триггеры.

## Управление

- Клик по сфере: старт записи.
- Повторный клик при записи/распознавании: отмена.
- Клик при озвучивании: остановить TTS (в непрерывном режиме — сразу начать новый ввод).
- Переключатель «Непрерывный диалог»: одна длинная сессия, повтор после
  каждого ответа; по системному таймауту тишины прослушивание и переключатель
  выключаются (без бесконечных перезапусков).

## Ограничения

- `SpeechRecognizer` зависит от системного сервиса; офлайн-режим требует
 языковой пакет.
- Пользовательские MCP — только HTTP (streamable HTTP JSON-RPC); stdio-серверы
  на телефоне не запускаются.
- Для production нужен release-ключ и защита API-ключа через Keystore.
- Wake word недоступен обычному APK без системных привилегий.
