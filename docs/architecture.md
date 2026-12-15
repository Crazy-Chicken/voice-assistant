# Архитектура

## Главный принцип

Всё, кроме inference модели и опциональных STT/TTS провайдера, работает на
телефоне. Нет runtime на ПК, Whisper, Piper, Cloudflare-туннеля и PC-скриптов.

## Поток данных

1. Триггер: long-press сенсора наушников (`VOICE_COMMAND`), кнопка/жест
   ассистента, плитка быстрых настроек или media-button.
2. `VoiceLauncher` выбирает:
   - экран включён и телефон разблокирован → `MainActivity`;
   - экран выключен/заблокирован → `VoiceSessionService` (foreground, микрофон).
3. `SpeechInput.create` выбирает:
   - `CloudSpeechInput`, если у активного провайдера включено STT;
   - `AndroidSpeechInput` (системный `SpeechRecognizer`) во всех остальных
     случаях.
4. Распознанный текст сохраняется в локальную сессию.
5. `AgentEngine` отправляет историю и включённые MCP-инструменты через
   `ProviderClient` в `/chat/completions` активного провайдера.
6. В режиме «Агент» модель может составить план (для простых задач он не
   обязателен), затем вызывает инструменты; `ToolGateway` выполняет их через
   `McpManager` (встроенный HTTP API или пользовательский MCP по HTTP JSON-RPC),
   результат возвращается модели. Цикл продолжается до финального ответа,
   `LoopGuard` или исчерпания бюджета.
7. Опасные и неизвестные инструменты проходят через `PermissionManager`:
   `safe` выполняется сразу, `confirm` и `destructive` требуют подтверждения.
   Правила `(action, resource, effect)` проверяются раньше общих политик,
   «Всегда для ресурса» сохраняет точный action/resource.
8. Ответ сохраняется в `ChatStore`, статистика — в `LocalStats`, состояние
   запуска — в `AgentRunStore`.
9. В голосовом режиме `TtsManager` озвучивает ответ через provider TTS или
   Android TTS; в текстовом — только показывает в чате.

## Провайдеры

- `ProviderPresets` — пресеты OpenAI-совместимых серверов: OpenCode Go,
  OpenAI, OpenRouter, Groq, Mistral, DeepSeek, Together AI, Custom.
- `ProviderStore` — список провайдеров, активный провайдер, миграция старых
  настроек `apiKey`/`apiBaseUrl`/`model`.
- `SecureKeyStore` — AES-GCM ключ в Android Keystore. В `SharedPreferences`
  попадает только `v1:<base64(iv+ciphertext)>`. Открытый legacy-ключ удаляется
  после успешного шифрования.
- `ProviderClient` — chat/completions (включая SSE streaming), models,
  опциональные `/audio/transcriptions` и `/audio/speech`, повторы, разбор
  ошибок, конфиг модели и цены из каталога models.dev.
- `ChatContextBuilder` — системный промпт, бюджет контекста из конфига модели,
  последние сообщения, сжатый контекст старых реплик и обрезка слишком длинных
  сообщений.
- `SessionSummaryManager` — фоновое резюме старой части диалога моделью по
  токен-бюджету, сохраняется в `ChatStore` и используется вместо длинной
  истории; ручной `/compact` вызывает то же сжатие.
- `TokenEstimator` — консервативная оценка токенов: слова, пунктуация,
  JSON/URL, base64, кириллица и CJK.
- `ArtifactStore` — полный текст переполненных tool-результатов; модель читает
  его через `artifact_read`.
- `PromptCommandStore` — пользовательские команды `/имя` с описанием и текстом
  запроса.
- Конфиг модели приходит из `/models` (`capabilities.reasoning.effort`,
  `temperature`, `top_p`, `top_k`). Для пресетов без возможностей в `/models`
  используется публичный каталог models.dev. UI показывает только
  поддерживаемые параметры и точные названия уровней reasoning.
- `x-opencode-session` отправляется только если у провайдера задан
  `sessionHeader` (сейчас только OpenCode).

## Компоненты Android

- `MainActivity` — голосовой экран, чат, сессии, вложения, настройки темы.
- `MarkdownRenderer` — Markwon для ответов ассистента: заголовки, списки,
  таблицы, ссылки, зачёркивание и code blocks; пользовательские сообщения
  остаются plain text.
- `SettingsActivity` — провайдеры и параметры модели, чаты, голос (STT/TTS),
  система, статистика, темы. MCP остаётся отдельной вкладкой. Если Samsung
  отклоняет автоматический запрос роли ассистента, показывается объяснение и
  кнопка перехода в системный выбор помощника. Диалог правила использует
  helper-text и готовые шаблоны (файлы, веб, устройство, MCP), которые
  заполняют action/resource и остаются редактируемыми.
- `AndroidSpeechInput` — обёртка `SpeechRecognizer`, отмена, уровни RMS и
  настраиваемая пауза перед отправкой (`voicePauseMs`).
- `CloudSpeechInput` — запись WAV через `AudioRecord`, настраиваемая тишина и
  загрузка в `/audio/transcriptions`.
- `AgentEngine` — цикл model → tools → observations → model с планированием,
  завершением задачи и проверкой отмены. Поддерживает профили `explore`,
  `researcher`, `reviewer`, `writer`, фоновый запуск и проверку статуса
  помощников, лимиты времени/токенов и отмену дерева. Подробный план:
  `docs/agent.md`.
- `AgentProfile`/`AgentProfileStore` — декларативные профили агентов с
  системным промптом и набором инструментов; в режиме «Агент» профиль
  «Ассистент/Исполнитель» выбирается в меню и сохраняется. Внутренние
  agent-tools выдаются по профилю, а дочерние профили проверяются на
  подмножество родительских инструментов.
- `ToolSpec`/`ToolResult`/`ToolCatalog`/`ToolRegistry`/`ToolGateway` — единый
  контракт инструмента, метаданные, снимок доступных tools и граница
  permission → execute → timeout → normalize/artifact.
- `AgentRoleStore` — отдельные модели для ролей `explore`/`writer`, режим
  автоматического выбора самой дешёвой модели с поддержкой инструментов и
  применение конфига выбранной модели.
- `AgentRuntime` — общий executor текстовых и голосовых задач (включая
  headless voice); переживает Activity, пока жив процесс. События рассылаются
  нескольким listener'ам: постоянному UI и listener'у текущего run.
- `AgentService` — foreground service `dataSync` для фоновых запусков,
  уведомление, статус и «Стоп».
- `AgentRunStore` — сохранение цели, плана, событий, артефактов, дочерних
  subagent-запусков (`parentRunId`) и статистики; SQLite-проекция через
  `AppDatabase`, tool calls видны в раскрытой карточке run.
- `AgentRunPersistence` — сохранение сообщений и параметров запуска для
  продолжения после смерти процесса; checkpoint пишется после каждого tool
  result, а при resume отсутствующие результаты заменяются на `UNKNOWN`.
  Фоновые subagents используют тот же механизм; interrupted child run можно
  продолжить из карточки родителя.
- `AgentAuditLog` — локальный append-only журнал действий и разрешений.
- `AuditLogActivity` — просмотр, отправка и очистка журнала агента.
- `PermissionManager` — риски инструментов, подтверждения, постоянные grants и
  проверка action/resource-правил. Если запрос возникает, пока `MainActivity`
  не на экране, `PermissionNotifications` показывает high-priority уведомление
  поверх текущего приложения; кнопки разрешают запрос через
  `PermissionApprovalReceiver`, не переключая приложение, а нажатие на
  уведомление открывает полный диалог.
- `PermissionRule`/`PermissionRuleStore` — упорядоченные правила
  `(action, resource, effect)` с шаблонами `*`/`?`; SQLite-хранение и UI в
  настройках; старые правила и grants импортируются из `SharedPreferences`.
- `QuestionManager` — `agent_question`: варианты ответа, диалог в приложении,
  уведомление с кнопками в headless-режиме и durable-таблица
  `question_requests`.
- `DiffActivity` — полноценный построчный diff-просмотрщик для записи файлов.
- `FileEditorActivity` — встроенный редактор текстовых файлов с сохранением,
  backup, отменой и подсветкой синтаксиса.
- `McpManager` — встроенные инструменты (геолокация, файлы, музыка,
  `device_snapshot`), MCP-серверы погода/поиск/курсы и пользовательские HTTP
  MCP; для внешних tools action имеет вид `mcp.<server>.<tool>`. Токены MCP
  шифруются через `SecureKeyStore`, `web_fetch` проверяет DNS и редиректы,
  результаты внешних MCP помечаются как недоверенные данные. Базовые MCP
  выбираются из списка и не дублируются по URL; Google Drive использует
  Google Sign-In и автоматическое обновление access token.
  Windows-сервер для ПК/ТВ/Station — отдельный проект, не входящий в этот
  репозиторий.
- `TerminalManager`/`ShizukuTerminalBackend`/`TerminalUserService` — opt-in
  developer-терминал через Shizuku UserService с UID `2000` (не root).
  Ручной `TerminalActivity` держит постоянный `/system/bin/sh` с `cd` и
  историей; агентский `terminal_exec` доступен в профиле `executor`, в том
  числе в голосовом запуске. На время agent run `TerminalManager` открывает
  **отдельный persistent shell** (не общий с ручным терминалом), поэтому
  `cd`/env сохраняются между командами внутри одного run; в конце run shell
  закрывается. В `command` можно передавать несколько команд через
  `;`, `&&`, новые строки, пайпы и redirects, например:
  `am start -n pkg/.MainActivity; sleep 3; uiautomator dump /sdcard/ui.xml; grep ...`.
  Так доступны `am`, `pm`, `cmd`, `settings`, `dumpsys`, `input tap/swipe/text`,
  `uiautomator dump`, `screencap` и обычные shell-операции. Chat и Plan
  остаются без терминала, как раньше. Для `terminal_exec` можно один раз
  выбрать «Разрешить в этой сессии»: это
  разрешение живёт только в памяти текущего процесса для текущей сессии и не
  сохраняется в БД; после перезапуска приложения оно сбрасывается.
  Root-сервер отклоняется. Приоритет терминала выбирается как `Низкий /
  Средний / Высокий / Только терминал`; `ToolPolicy` формирует effective
  toolset и hint, а не промпт. Рабочая папка по
  умолчанию — внешние файлы приложения `files/terminal`; `content://` SAF URI
  не передаётся shell как путь. `Высокий` скрывает только известные
  strict-subset device-status tools, `Только терминал` оставляет
  `terminal_exec` и `artifact_read`. Вывод ограничивается, отмена убивает
  процесс, после остановки Shizuku сессия закрывается.
- `DeviceUiTools` + `AgentInputMethodService` — терминальные инструменты
  `device_ui_dump` и `device_input_text` (только профиль Agent при включённом
  терминале). UI-дамп парсит `uiautomator dump` в компактный список
  интерактивных элементов, полей ввода и строк списков `item#N` с готовыми
  точками нажатия. Ввод текста использует встроенный минимальный IME: он
  временно включается через shell, коммитит Unicode в активное поле и
  возвращает прежнюю клавиатуру; внешние приложения не нужны. Оба инструмента
  разделяют permission-семейство `terminal`.
- `TerminalPreferences` — локальный флаг режима, принятие предупреждения и
  путь рабочей папки.
- `FileTools` — поиск по MediaStore и папкам SAF (пакетные запросы
  `DocumentsContract` на директорию вместо поштучных вызовов `DocumentFile`),
  чтение текста и `.docx`, вложения, создание/перезапись/удаление в SAF, diff,
  резервные копии и восстановление. `device_file_read` дополнительно принимает
  `file://` URI только внутри рабочей папки терминала — так скриншоты агента
  читаются без Медиатеки. Изображения для vision-модели по умолчанию
  передаются оригиналом; `resize=true` (только по прямой просьбе пользователя)
  уменьшает до 1568 px и JPEG ≤1,5 МБ. Если оригинал не помещается в контекст,
  возвращается явная ошибка, а не молчаливое вырезание.
- `DocumentIO` — чтение/запись DOCX, XLSX, PPTX, PDF, ODT/ODS/ODP, RTF,
  HTML и текста. Office/PDF перезапись идёт из текста, без сохранения сложной
  верстки.
- `DocxReader` — извлечение текста, абзацев и таблиц из `word/document.xml`.
- `PDFBox-Android` — извлечение текста из PDF.
- `VideoTools` — адаптивное извлечение ключевых кадров из видео (равномерное
  покрытие + смены сцен), кадры по запросу, аудиодорожка и расшифровка речи.
  Источник STT берётся из настроек «Голос»: провайдер или Android/local через
  `SpeechRecognizer.EXTRA_AUDIO_SOURCE`.
- `AudioPcmExtractor` — декодирование аудиодорожки видео в PCM 16 кГц моно.
- `LocalSpeechTranscriber` — подача PCM в системный/локальный
  `SpeechRecognizer` через paced-пайп и сегментированную сессию.
- `MusicController` — системные медиа-клавиши, громкость и поиск композиции
  через общий Android `MEDIA_PLAY_FROM_SEARCH`; выбор приложения оставляет
  пользователю.
- `DeviceTools` — ссылки, приложения, будильник, таймер, «Поделиться»,
  уведомления, батарея, сеть, текущее время, события календаря и напоминания
  для инструмента «Действия на телефоне».
- `ReminderReceiver` — приём отложенного напоминания и локальное уведомление.
- `LocationProvider` — одноразовое определение координат и обратное геокодирование.
- `AppDatabase` — SQLite v7: сессии, сообщения, runs, события, tool calls
  (`started → ok/error/denied/unknown`), артефакты, checkpoint'ы, grants,
  permission rules, `permission_requests`
  (`pending → allowed/denied/interrupted`) и `question_requests`
  (`pending → answered/interrupted`), `terminal_runs` для истории ручных
  команд. Старые `SharedPreferences` импортируются один раз.
- `ChatStore` — локальные сессии; после миграции читает/пишет `AppDatabase`
  построчно (сессия + сообщение), поэтому несколько экземпляров не
  перезаписывают историю целиком; JSON в `SharedPreferences` остаётся
  резервной копией. Скрытые child-сессии subagents не попадают в список.
- `LocalStats` — локальные счётчики запросов/токенов/голоса/инструментов.
- `TtsManager` — Android TTS и опциональный MediaPlayer для provider TTS.
- `VoiceSessionService` — headless-сценарий для заблокированного экрана;
  использует общий `AgentRuntime.startVoiceHeadless`. Голосовые подтверждения
  включаются тумблером «Озвучивать разрешения» (по умолчанию выключен):
  запрос озвучивается, ответ можно сказать «разрешить/запретить/да/нет».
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
- Провайдерские STT/TTS требуют OpenAI-совместимых endpoints; при ошибке
  приложение откатывается на Android.
- Пользовательские MCP — только HTTP (streamable HTTP JSON-RPC); stdio-серверы
  на телефоне не запускаются.
- Wake word недоступен обычному APK без системных привилегий.
