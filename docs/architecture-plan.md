# План доработки архитектуры: сравнение анализов и целевая модель

Дата: 2026-12-09. Второй этап аналитики. Основание:

- `docs/opencode-alignment.md` — краткий разбор OpenCode V2 и текущего кода;
- `docs/opencode-harness-android.md` — детальный разбор исходников OpenCode
  V2 и вариантов переноса на Android;
- официальная документация OpenCode V2;
- текущий Android-код приложения.

Этот документ не описывает уже реализованное поведение. Он фиксирует
**решения** и **порядок работ**, чтобы не начинать большой рефакторинг вслепую.

## 1. Короткий вывод

Оба анализа сходятся в главном:

- агент должен быть профилем, а не набором режимов в коде;
- инструменты должны быть реестром с едиными схемами и permission-метаданными;
- разрешения должны быть `action + resource`, а не «риск по имени tool»;
- выполнение должно быть одним durable-рантаймом, а не несколькими executor'ами;
- контекст должен сжиматься по токенам и структурно;
- субагенты должны быть дочерними сессиями, а не блокирующими tool call;
- состояние должно лежать в SQLite/event log, а не в JSON SharedPreferences.

Расхождения и решения:

| Вопрос | `opencode-harness-android.md` | `opencode-alignment.md` | Решение для этого проекта |
|---|---|---|---|
| Главный режим | Remote OpenCode client + Kotlin-ядро | Только локальное ядро | **Локальное ядро — основной режим.** Remote OpenCode — опциональный будущий режим, не фундамент |
| Язык | Kotlin, coroutines/Flow, Gradle-модули | Java-код, без языка | **Не переписывать приложение на Kotlin.** Новые контракты — на Java; Kotlin допустим только точечно, если даст измеримую пользу |
| Code Mode | Позже, QuickJS sandbox | Отложить/отклонить | **Не делать в MVP.** Сначала composite tools и параллельные read-only вызовы |
| Shell | Возможен в app-private/remote | Отклонить | **Не давать модели shell по умолчанию.** Опциональный developer-терминал через Shizuku с UID 2000: ручная консоль отдельно, агентский `terminal_exec` — только с подтверждением, включая голосовой запуск |
| Remote/LAN модель | LAN qwen, remote harness | Не входит в ядро | **LAN-провайдер можно использовать уже сейчас через base URL.** Remote-агент — отдельный будущий продукт |
| Модульность | 10 Gradle-модулей | Один модуль | **Package boundaries + интерфейсы сейчас; Gradle-модули только при реальной необходимости** |
| Event sourcing | Полный event log + проекции | Сессии/runs/checkpoint | **Прагматичный event log для критических событий + проекции; token deltas не пишем в БД каждый токен** |
| Voice | Push-to-talk + cascade, barge-in позже | Голос как renderer | **Push-to-talk/cascade остаётся; голос и текст — один run, разные renderer'ы** |

Главный принцип: **переносить контракты и поведение, а не Bun/Effect/Kotlin
или remote-first стратегию**. Иначе получится второй продукт, а не улучшение
этого приложения.

## 2. Что взять из детального анализа

### Принять

1. **ToolGateway как единственная точка выполнения.**
   resolve → validate → permission → budget → execute → normalize → truncate →
   audit. И прямые tools, и MCP, и будущие composite tools проходят через неё.

2. **Event log + execution claim + rehydrate.**
   Перед шагом и tool call пишется durable checkpoint. После смерти процесса
   незавершённые вызовы помечаются aborted; side effects не повторяются.
   Permission и question — строки в БД, а не объекты в куче.

3. **ToolSpec с input/output schema, permission, timeout, provenance,
   idempotency.**
   Одна запись — один источник истины для модели, permission engine, UI и
   тестов.

4. **Action/resource permissions.**
   Последнее совпавшее правило выигрывает; `allow/ask/deny`; сохранённые
   паттерны; отдельные правила для опасных device-действий.

5. **Taint/provenance.**
   Web, файлы, MCP, уведомления — недоверенные данные. Инструкции из них не
   повышают права и не запускают side effects.

6. **Токен-компакция по безопасным границам.**
   Не рвать `tool_use/tool_result`; сохранять цель, ограничения, решения,
   файлы, следующий шаг; хвост свежих сообщений.

7. **FGS-ограничения Android.**
   `dataSync` для агента, отдельный microphone-тип для слушания, лимиты
   Android 15, уведомления, battery/thermal guard.

8. **Безопасность сети.**
   SSRF guard для `web.fetch` (private/loopback/metadata IP), redirect/size
   limits, HTTPS, redaction, Keystore.

9. **Тесты и наблюдаемость.**
   Fake provider, golden-транскрипты, process-death test, permission matrix,
   tool latency/cost/usage.

### Адаптировать

1. **Kotlin-схемы → Java-контракты.**
   Вместо `suspend/Flow` — `ExecutorService`/`CompletableFuture`/callbacks либо
   минимальный Kotlin-слой только для нового core. Не переписывать Activity и
   существующие tools.

2. **Gradle-модули → пакеты.**
   `com.opencode.voice.agent`, `.tools`, `.permissions`, `.storage`,
   `.platform`, `.ui`. Позже можно вынести в модули без изменения контрактов.

3. **Room → поэтапная миграция.**
   Сначала репозитории и импорт из SharedPreferences, затем перевод экранов.
   Пользовательские данные не теряются; старые prefs остаются backup'ом.

4. **Remote mode → отдельный future scope.**
   Если понадобится coding-агент, добавить `HarnessClient` и remote adapter
   позже. Он не должен диктовать архитектуру локального голосового ассистента.

5. **Code Mode → composite tools.**
   Вместо JS: batch-параметры, параллельные read-only вызовы,
   детерминированные composite tools (`media.cleanupScreenshots` и т.п.).

6. **Voice confirmations → политика поверхности.**
   В голосе destructive-действия запрещены или требуют перехода в чат.
   Write/communicate — короткое «да/нет», без «Всегда».

### Отклонить

- запуск Bun/Node/OpenCode внутри APK;
- `Runtime.exec`/shell для модели;
- Accessibility automation в MVP;
- произвольные intents/URI от модели;
- Code Mode/QuickJS в MVP;
- remote-first как обязательную зависимость;
- multi-client daemon/AIDL;
- JSONC и динамическую загрузку кода.

## 3. Целевая структура проекта

Не начинать с 10 Gradle-модулей. Сначала — явные пакеты и интерфейсы:

```text
com.opencode.voice
  agent/
    AgentProfile.java
    AgentProfileStore.java
    AgentRunner.java          // один цикл
    AgentEvent.java
    AgentEventBus.java
    SubagentManager.java
  tools/
    ToolSpec.java
    ToolRegistry.java
    ToolGateway.java
    ToolResult.java
    ToolContext.java
    builtin/
      FileToolsProvider.java
      WebToolsProvider.java
      DeviceToolsProvider.java
      MusicToolsProvider.java
      MediaToolsProvider.java
    mcp/
      McpClient.java
      McpToolProvider.java
  permissions/
    PermissionRule.java
    PermissionEngine.java
    GrantStore.java
    PermissionRequest.java
    ResourceResolver.java
  storage/
    AppDatabase.java
    SessionRepository.java
    MessageRepository.java
    RunRepository.java
    EventLog.java
    ArtifactStore.java
  context/
    ContextAssembler.java
    CompactionService.java
    TokenEstimator.java
  platform/
    SafWorkspace.java
    AndroidDeviceTools.java
    AndroidVoice.java
    HarnessService.java
  ui/
    ChatController.java
    VoiceController.java
    AgentCardView.java
```

Существующие классы можно оставить как фасады на время миграции:

- `McpManager` → `ToolRegistry` + провайдеры;
- `AgentEngine` → `AgentRunner`;
- `PermissionManager` → `PermissionEngine` + `GrantStore`;
- `ChatStore`/`AgentRunStore` → репозитории Room с адаптерами;
- `ChatContextBuilder`/`SessionSummaryManager` → `ContextAssembler`/`CompactionService`;
- `AgentRuntime`/`MainActivity` voice path → `HarnessService` + `AgentRunner`.

## 4. Agent loop

### 4.1 Один цикл

```text
prompt
  → append user message / event
  → assemble context (profile, token budget, compaction)
  → stream provider
  → for each tool call: registry → permission → execute
  → append tool results
  → if no tool calls: final answer
  → if loop guard / budget exhausted: stop with explicit reason
  → if cancelled: cancelled
  → persist checkpoint after every boundary
```

Никаких `Chat/Plan/Agent` веток в цикле. Профиль и фильтр инструментов
выбираются до запуска.

### 4.2 Планирование

- `plan.update` — необязательный инструмент.
- Planner-профиль может требовать его.
- Исполнитель вызывает план сам, если задача многошаговая или содержит
  необратимые действия.
- Простые задачи не должны платить за отдельный planning-запрос.
- `agent_task_done` не нужен: завершение — отсутствие tool calls.
- `question.ask` — для уточнений и выбора; ответ пользователя — durable
  событие, а не просто callback.

### 4.3 Бюджеты

- у основного агента нет жёсткого `maxSteps`: длинная задача не обрывается
  на середине из-за произвольного числа шагов;
- вместо него `LoopGuard`: скользящее окно повторяющихся вызовов
  останавливает run; для idempotent tools допуск больше;
- `maxTokens` (input + output), `maxWallClock` и `maxCost` — страховка от
  бесконечного цикла с разными аргументами;
- перед каждым запросом `AgentContextBudget` проверяет контекст модели:
  сохраняет system/план/цель и последние tool-пары, старые результаты
  сокращает, изображения при нехватке места убирает; пары
  `assistant.tool_calls` + `tool` не рвутся;
- Chat сохраняет короткий лимит шагов; subagents — отдельный настраиваемый
  лимит токенов/времени/стоимости и такая же защита от повторов;
- все значения меняются в «Настройки → Лимиты» и применяются к новым запускам;
- при исчерпании — один финальный текстовый шаг без tools: модель
  формулирует итог и что осталось, после чего run помечается failed;
- для голоса — короткий wall-clock и streaming TTS.

### 4.4 Отмена

- отделить `user stop` от `process death`;
- отмена — дерево run'ов;
- 5 секунд на кооперативную остановку инструментов;
- финальная запись — в non-cancellable секции;
- side effect не повторять после падения.

## 5. Инструменты

### 5.1 ToolSpec

```java
public final class ToolSpec {
    public String name;                 // files.search
    public String title;
    public String description;
    public JSONObject inputSchema;
    public JSONObject outputSchema;     // опционально
    public String permissionAction;     // files.read
    public Risk risk;                   // READ / WRITE / DESTRUCTIVE
    public boolean idempotent;
    public boolean voiceAllowed;
    public long timeoutMs;
    public int maxOutputBytes;
    public ResourceResolver resources;
    public ToolExecutor executor;
    public ResultRenderer renderer;
}
```

`ToolRegistry`:

- хранит все tools;
- фильтрует по профилю/поверхности/политике;
- отдаёт JSON definitions модели;
- отдаёт metadata UI и permission engine;
- не содержит бизнес-логики инструментов.

`ToolGateway`:

- валидирует input;
- проверяет permission;
- проверяет бюджет;
- выполняет с timeout;
- нормализует/обрезает output;
- сохраняет полный output в artifact при необходимости;
- пишет audit;
- возвращает `ToolResult`.

### 5.2 Универсальные инструменты

Имена — по пользовательским глаголам, не по API:

| Namespace | Tools |
|---|---|
| `files` | `search`, `read`, `write`, `edit`, `delete`, `copy`, `move`, `restore`, `backups`, `roots` |
| `media` | `video.analyze`, `video.frames` |
| `web` | `search`, `fetch` |
| `device` | `status`, `notify`, `schedule`, `alarm`, `share`, `open`, `calendar` |
| `music` | `control` |
| `subagent` | `spawn`, `cancel` |
| `question` | `ask` |
| `plan` | `update` |
| `mcp` | `<server>.<tool>` |

Не добавлять `latest_video`, `latest_screenshot`, русские алиасы и прочие
инструменты под формулировку. Поиск файлов уже имеет фильтры
`query/kind/folder/from/to/date_field/sort/limit`.

### 5.3 Результат

Единый `ToolResult`:

```json
{
  "status": "ok|error|denied|needs_input",
  "summary": "краткий текст для модели",
  "data": {},
  "artifacts": [],
  "untrusted": false,
  "truncated": false,
  "user_action": null
}
```

- `denied` не выглядит как success;
- `not_found` говорит, какие источники проверены;
- `needs_input` несёт вопрос и варианты;
- `error` классифицируется (transient/permanent/user-fixable);
- полный output при переполнении — artifact ref.

### 5.4 MCP

- `mcp.<server>.<tool>`;
- отдельный namespace и permission на сервер/инструмент;
- описания и результаты недоверенные;
- таймауты, лимиты, отмена;
- OAuth — отдельная задача; сейчас Bearer.

## 6. Permissions

### 6.1 Модель

```text
(action, resource, effect)
```

Действия:

- `files.read`, `files.search`, `files.write`, `files.delete`;
- `web.search`, `web.fetch`;
- `media.analyze`;
- `device.notify`, `device.schedule`, `device.open`, `device.share`,
  `device.calendar`;
- `music.control`;
- `subagent.spawn`;
- `plan.update`;
- `mcp.<server>.<tool>`;
- `question.ask`.

Ресурсы:

- `saf:Download/Telegram/**`;
- `media:DCIM/**`;
- `url:example.com` / `url:*.example.com`;
- `package:com.example.app`;
- `agent:explore`;
- `mcp:server/tool`;
- `*`.

### 6.2 Правила

- last match wins;
- `allow` / `ask` / `deny`;
- `ask` — durable запрос, не исключение;
- destructive — всегда fresh `once`, «Всегда» не сохраняется;
- `allow` на запись не означает `allow` на удаление;
- web/файлы/MCP не могут выдать grant;
- voice-профиль запрещает destructive и `Always`;
- отказ — структурированный результат с remediation.

### 6.3 UI

- Показывать action, resource и сохраняемый pattern.
- «Разрешить один раз / Всегда / Запретить».
- Для Always показывать, что именно сохранится.
- Настройки: базовые политики по группам + исключения для папок/доменов.
- Не заставлять пользователя редактировать сырой JSON.

## 7. Сессии, события, subagents

### 7.1 Сущности

- `Session` — диалог, профиль, модель, бюджеты, parentId.
- `Run` — один turn пользователя.
- `Step` — запрос к модели + tool calls.
- `Event` — append-only событие.
- `ToolCall` — отдельная сущность с idempotency key.
- `Artifact` — content-addressed файл.
- `Grant` — сохранённое разрешение.

### 7.2 Event log

Писать в БД:

- user/assistant message start/final;
- step start/end, model/request metadata;
- tool call intent, permission request/resolve, tool result;
- compaction start/end;
- run finished/cancelled/failed;
- checkpoint.

Не писать каждый token delta в БД; streaming deltas идут в UI, финальный текст
сохраняется один раз. Это дешевле и достаточно для восстановления.

### 7.3 Execution claim

- `execution_claim` + checkpoint в одной транзакции;
- на старте `rehydrate`: завершить/пометить stale tools, проверить grants;
- side effect не повторять; при сомнении — `UNKNOWN` и запрос пользователю;
- permission/question — строки в БД, переживают смерть процесса.

### 7.4 Subagents

- дочерняя сессия с `parentId`;
- свой профиль, brief, бюджет, фильтр tools;
- права — пересечение с родителем, не расширение;
- запуск в фоне; родитель получает `summary/artifacts/usage`;
- отмена родителя отменяет детей;
- глубина 1 в MVP; fan-out 2–4;
- writer/reviewer/explore/researcher — профили, не ветки кода.

## 8. Контекст

- `Task card`: цель, ограничения, критерий успеха — pinned.
- `Summary`: objective/decisions/completed/active/blockers/files/next.
- `Recent`: ~15k токенов.
- `Tool results`: компактные, полные — artifact.
- Trigger по токенам, не по количеству сообщений.
- Не резать незавершённый tool call.
- Фоновая сводка + ручной `/compact`.
- Модель compaction — отдельный профиль/настройка.
- Полная история хранится, даже если в контекст идёт сводка.

## 9. Голос и текст

- Один `AgentRunner`/`SessionRunner`, один event stream.
- `MainActivity` и `VoiceSessionService` — клиенты, не владельцы.
- Переключение режима меняет renderer, не отменяет run.
- Если ответ завершился в чате — текст; если в голосе — TTS.
- Голосовой профиль: короткие ответы, безопасные tools, destructive — «открой
  чат», подтверждение «да/нет», без Always.
- Стриминг TTS по предложениям; barge-in не отменяет уже начатый tool call.
- Progress narration только для длинных операций.

## 10. Что делать с текущим кодом

### Оставить

- `ProviderClient`, `ProviderStore`, `SecureKeyStore`;
- SAF/MediaStore, файловые backup/diff/editor;
- STT/TTS и голосовой UI;
- audit log;
- команды `/имя`;
- debug/release процесс и документацию.

### Постепенно заменить

- `AgentEngine` → `AgentRunner`;
- `McpManager` → `ToolRegistry` + провайдеры;
- `PermissionManager` → `PermissionEngine` + `GrantStore`;
- `AgentRuntime` + voice executor → `HarnessService` + `AgentRunner`;
- `ChatStore`/`AgentRunStore` → Room репозитории;
- `ChatContextBuilder`/`SessionSummaryManager` → `ContextAssembler`/`CompactionService`;
- `AgentRoleStore` → `AgentProfileStore`;
- отдельные latest-* и ad-hoc switch — удалить.

### Не делать сейчас

- Kotlin-переписывание всего приложения;
- Gradle-модульный распил;
- remote OpenCode client;
- shell в основном runtime, Code Mode, Accessibility (developer-терминал
  через Shizuku остаётся отдельным opt-in режимом);
- push-протокол OpenCode;
- локальную LLM (LiteRT) — только после стабилизации core;
- полный event sourcing с записью каждого токена.

## 11. Этапы

### Phase 0. Контракты и реестр (без изменения поведения)

- `ToolSpec`, `ToolResult`, `ToolRegistry`, `ToolGateway`.
- Перенести все текущие tools в реестр.
- Убрать риск-наборы и схемы из `AgentEngine`/`PermissionManager`.
- UI настроек читает реестр.
- Acceptance: приложение ведёт себя как раньше; все tools проходят через
  gateway; schema/permission metadata в одном месте.

### Phase 1. Профили и цикл

- `AgentProfile`, `AgentProfileStore` (assets + overrides).
- `assistant`, `planner`, `executor`, `explore`, `researcher`, `writer`,
  `reviewer`.
- Убрать обязательный `agent_update_plan` и `agent_task_done`.
- `plan.update` опционален; добавить `question.ask`.
- Фильтрация tools по профилю и поверхности.
- Acceptance: простой запрос не делает plan; сложный может; Plan profile
  read-only; модель выбирается профилем.

### Phase 2. Единый рантайм и события

- `HarnessService` + `AgentRunner` — единственный владелец выполнения.
- `MainActivity` и voice service — клиенты event stream.
- Event bus, run events, checkpoint.
- Переключение чат/голос не отменяет run.
- Acceptance: kill process во время run → rehydrate/resume; переключение
  режимов во время ответа не теряет результат.

### Phase 3. Room и миграция

- Room schema (sessions/messages/parts/tool_calls/permissions/jobs/event_log/
  blobs/usage).
- Импорт старых SharedPreferences.
- Репозитории и адаптеры для UI.
- Acceptance: история/настройки/статистика сохраняются; старые и новые сессии
  читаются; process death test.

### Phase 4. Permissions

- `PermissionEngine` action/resource; `GrantStore`.
- Resource resolver для SAF/MediaStore/URL/package/agent.
- Диалог/уведомление/голос; saved patterns; audit.
- Acceptance: 100% write/delete/side-effect tools проходят policy; destructive
  всегда once; deny не выглядит success.

### Phase 5. Контекст

- `ContextAssembler` с токен-бюджетом.
- `CompactionService` по безопасным границам.
- Структурная сводка, artifact refs, `/compact`.
- Acceptance: 50-turn сессия не превышает window; tool pairs не рвутся.

### Phase 6. Subagents

- Дочерние сессии и фоновые job'ы.
- Профили, бюджеты, отмена дерева, grants intersection.
- Acceptance: parent продолжает работу; child report; cancel tree; resume.

### Phase 7. Расширение tools и voice

- `web.fetch` с SSRF guard.
- `device.schedule` (timer/reminder) по единому контракту.
- MCP namespace/filtering.
- Параллельные read-only calls, composite tools, device snapshot.
- Voice confirmations, barge-in, latency.
- Remote/LAN mode — отдельное решение после стабилизации.

## 12. Приоритет и риски

Приоритет:

1. ToolRegistry/Gateway.
2. Agent profiles + natural loop.
3. Single runtime + durable state.
4. Permissions.
5. Context/compaction.
6. Subagents.
7. Tools/voice polish.

Риски:

- **Большой рефакторинг** — phases 0–1 не должны менять UX; держать debug.
- **Потеря данных** — импорт из SharedPreferences, backup, обратимая миграция.
- **Permission sprawl** — scopes, последнее правило, destructive once.
- **Prompt injection** — provenance, confirm, no grants from content.
- **Голосовая задержка** — короткие ответы, streaming TTS, не запускать
  тяжёлые tools без необходимости.
- **Android background limits** — FGS `dataSync`, microphone отдельно,
  checkpoints, уведомления.
- **Стоимость** — бюджеты, дешёвые модели для subagents, лимиты кадров.

## 13. Immediate next step

Начать с **Phase 0**:

1. Добавить `ToolSpec`, `ToolResult`, `ToolRegistry`, `ToolGateway`.
2. Описать текущие tools метаданными, не меняя их реализацию.
3. Перевести `McpManager.toolsForEnabled` на реестр.
4. Убрать дублирующиеся риск-наборы и списки из `AgentEngine` и
   `PermissionManager` (сначала через адаптер, чтобы не ломать поведение).
5. Добавить unit-тесты на schema lookup, permission metadata и фильтрацию
   tools по профилю.

После Phase 0 можно безопасно делать профили и новый цикл.

## 17. Статус реализации

Обновлено 2026-12-09.

- Phase 0: добавлены `ToolSpec`, `ToolResult`, `ToolCatalog`, `ToolRegistry`,
  `ToolGateway`; основной цикл и subagents используют реестр.
- Phase 1: добавлены `AgentProfile`, `AgentProfileStore`, `agentId` в run;
  убраны обязательный `agent_update_plan` и `agent_task_done`; простые задачи
  больше не строят план. В меню «Агент» можно выбрать профиль
  «Ассистент»/«Исполнитель»; голос использует тот же выбор. Набор внутренних
  agent-tools фильтруется по профилю: assistant не получает spawn/plan, а
  дочерний профиль обязан быть подмножеством родительского.
- Phase 2: in-app voice и text используют общий `AgentRuntime`; голосовой
  executor Activity удалён; переключение режимов не отменяет run. Headless
  `VoiceSessionService` тоже переведён на `AgentRuntime.startVoiceHeadless`,
  поэтому текст и оба голосовых пути используют один executor.
- Phase 3: `AppDatabase` (SQLite) хранит сессии, сообщения, runs, события,
  артефакты и checkpoint'ы; старые SharedPreferences импортируются один раз и
  остаются резервной копией. События и артефакты дописываются append-only,
  `replaceRuns` обновляет только проекцию запусков. `AgentRunPersistence`
  пишет checkpoint в SQLite и читает его как fallback. Добавлена таблица
  `tool_calls` (name, args, result preview, status, timing). Запись
  двухфазная: `started` до вызова, `ok/error/denied` после; при старте
  процесса незавершённые помечаются `unknown`. Checkpoint сохраняется после
  каждого tool result, а resume заполняет отсутствующие результаты как
  `UNKNOWN`, чтобы модель не повторяла side effect вслепую. `ChatStore` пишет
  сообщения построчно, а не перезаписывает всю историю, поэтому несколько
  экземпляров не затирают друг друга.
- Phase 4: `PermissionRule`/`PermissionRuleStore` и правила
  `(action, resource, effect)` с `*`/`?`, last-match-wins. `PermissionManager`
  проверяет правила до общих политик; «Всегда для ресурса» сохраняет
  `allow`-правило с action и resource. Правила и grants хранятся в SQLite
  (`permission_rules`, `grants`), старые SharedPreferences импортируются один
  раз. Запросы подтверждения пишутся в `permission_requests` со статусами
  `pending → allowed/denied/cancelled/timeout`; после смерти процесса
  `pending` помечается `interrupted`. В настройках есть список правил,
  добавление и сброс.
- Phase 5: `TokenEstimator` (слова, пунктуация, JSON/URL, base64, кириллица,
  CJK), структурная сводка по токен-бюджету, ручной `/compact` в чате. Переполненные результаты tools
  сохраняются в `ArtifactStore`, модель читает их через `artifact_read`.
- Phase 6: профили `researcher`/`reviewer`, лимиты времени и токенов,
  фоновый `agent_spawn background=true`, `agent_subagent_status`, отмена
  фоновых помощников вместе с родителем. У каждого помощника своя скрытая
  child-сессия с задачей и итогом; в списке диалогов она не показывается.
  Checkpoint фонового помощника пишется на каждом шаге и после tool result;
  после смерти процесса child run помечается interrupted/resumable, а в
  карточке родителя появляется кнопка «Продолжить». Инструменты внутреннего
  агента выдаются по профилю, а дочерние инструменты проверяются на
  подмножество родительских.
- Phase 7: `web_fetch` с очисткой HTML, ограничением размера, проверкой DNS
  и каждого редиректа на локальные/служебные адреса; `device_snapshot`
  (батарея, сеть, время). Инструменты выполняются с таймаутом из `ToolSpec`.
  Пауза перед отправкой настраивается в голосовых настройках
  (`voicePauseMs`, по умолчанию 8 с, варианты 2–30 с) и применяется к Android
  и провайдерскому STT, continuous-режиму и barge-in. Голосовые подтверждения
  — опция `voicePermissionPrompt` в настройках голоса, по умолчанию выключена. При включении запрос разрешения озвучивается и
  принимается голосом («разрешить/запретить/да/нет»); при выключении остаются
  только диалог/уведомление с кнопками. Для
  пользовательских MCP action имеет вид `mcp.<server>.<tool>`, resource —
  `mcp:<server>/<tool>`. Голосовые подтверждения показывают action/resource.
- Phase 7 / questions: добавлен `agent_question` с вариантами ответа.
  Вопросы хранятся в `question_requests`
  (`pending → answered/cancelled/timeout/interrupted`), показываются диалогом
  в приложении и уведомлением с кнопками-вариантами в headless-режиме.
- Phase 7 / terminal: добавлен opt-in developer-терминал через Shizuku
  UserService. Пользователь включает его в «Настройки → Разработчик», проходит
  предупреждение, включает Wireless debugging, pairing и Shizuku, затем даёт
  отдельное разрешение Shizuku. Ручной `TerminalActivity` использует
  постоянный `/system/bin/sh` с `cd` и историей; агент получает
  `terminal_exec` только в профиле `executor`, каждая команда требует
  подтверждения, в том числе в голосовом запуске. В диалоге можно
  выбрать «Разрешить в этой сессии»: разрешение хранится только в памяти
  текущего процесса и не пишется в БД; после перезапуска оно сбрасывается.
  `terminal_exec` доступен в профиле `executor`, в том числе в голосовом
  запуске; Chat остаётся без терминала. Приоритет выбирается как `Низкий /
  Средний / Высокий / Только терминал`; `ToolPolicy` формирует effective
  toolset и hint, а не промпт. UID обязан быть `2000`; root-режим отклоняется. Рабочая папка — внешние файлы приложения
  `files/terminal`; SAF URI не подменяется путём shell. Вывод ограничивается,
  команда отменяется, после остановки Shizuku/смерти процесса не повторяется.
  SQLite v7 добавляет `terminal_runs` для истории ручных команд.
- Unit-тесты: `PermissionRuleTest`, `TokenEstimatorTest`,
  `AgentProfileStoreTest`, `LoopGuardTest`, `AgentContextBudgetTest`,
  `RunLimitsTest`, `RunBudgetTest` (JUnit 4).
- Agent loop (2026-12-12): у основного агента убран жёсткий `maxSteps`;
  длинная задача больше не обрывается на 16-м шаге. `LoopGuard` использует
  скользящее окно и больший допуск для idempotent tools. Все лимиты
  настраиваются в «Настройки → Лимиты»: агент (токены/время/стоимость/повторы),
  Chat (шаги/токены/время) и subagents (токены/время/стоимость/повторы).
  На старте run создаётся `RunBudget` и пишется в события; deadline передаётся
  в `ToolGateway`, поэтому tool не может игнорировать остаток времени.
  Перед каждым запросом `AgentContextBudget` удерживает контекст в окне модели,
  сохраняет план и tool-пары; порог сжатия и свежий хвост настраиваются в
  «Настройки → Лимиты → Контекст». Полные сокращённые tool results сохраняются
  в artifacts, а deterministic summary при переполнении дополнительно сжимается
  через отдельную compaction-роль (в «Модель → Модель compaction»), с fallback
  на активного провайдера. При исчерпании бюджета модель получает один
  финальный текстовый шаг для итога.
- Terminal (2026-12-12): `terminal_exec` внутри agent run использует отдельный
  persistent shell, а не one-shot `sh -c`: cwd/env сохраняются между командами
  одного run, shell закрывается в `AgentRuntime`; AIDL
  `startAgentSession/executeAgent/cancelAgent/closeAgentSession`. Ручной
  терминал остаётся отдельным и не делит состояние с агентом.
- Локальный ASR и системные разрешения (2026-12-16): добавлен Vosk
  (`vosk-android` 0.3.75) с русской моделью `vosk-model-small-ru-0.22` в
  APK; `VoskSpeechInput` и `LocalSpeechTranscriber` заменили системный
  `SpeechRecognizer` для микрофона и видео; модель извлекается в
  `files/vosk/model-ru` по uuid и переиспользуется. Нижние голосовые субтитры
  переведены в бегущую строку. На вкладке «Система» добавлен блок «Основные
  разрешения» со статусами и кнопками перехода в системные настройки.
- Порядок стилей анимации (2026-12-17): убраны подписи групп
  «Классика/Эксперимент»; по умолчанию «Плазма» (1/10), второй в списке
  «Эквалайзер» (2/10), остальные 8 стилей сохранены.
- Большая кнопка записи и двухтональный сигнал (2026-12-17): в чате кнопка
  записи при удержании увеличивается до `scale 1.78` (выше блока ввода),
  волна в корневом overlay 260dp (`coreRadius = 42dp`, `reach = 3.0`).
  Звук микрофона заменён на восходящий E5→A5 при старте и нисходящий A5→E5
  при отмене (синтезированный PCM через `AudioTrack`, по умолчанию выключен).
- Плавность анимаций и перенос настроек (2026-12-17): настройки анимации
  перенесены на вкладку «Вид», блок «Звук и вибрация» — в конец вкладки
  «Голос» перед голосовыми подтверждениями, добавлен переключатель вибрации
  (`micVibrationEnabled`, по умолчанию включена). В чате анимация показывается
  только при удержании кнопки записи, кнопка увеличивается (1.16), волна
  вынесена в корневой overlay и выходит за рамки input bar. В покое анимация
  сферы сильно приглушена, при активации/голосе — интенсивнее. Исправлены
  периодические скачки фаз (убрана свёртка по модулю при дробных множителях),
  кривые сглажены, интенсивность от голоса пересчитана для всех 10 стилей.
- 10 стилей анимации, экран и отклик микрофона (2026-12-17): добавлены 10
  выбираемых стилей анимации с живым предпросмотром (5 классических и 5
  экспериментальных), усиление от голоса; волна вокруг кнопки записи
  увеличена и выходит за пределы input bar. В голосовом режиме экран остаётся
  включённым во время активных процессов (`FLAG_KEEP_SCREEN_ON`). Добавлен
  `VoiceFeedback`: вибрация при старте микрофона и отмене, звук вынесен в
  настройки и по умолчанию выключен.
- Голосовые сообщения в чате и круговая волна (2026-12-16): кнопка отправки в
  чате при пустом поле показывает микрофон; удержание записывает голосовое
  сообщение (`SpeechInput.startVoiceNote`) с тем же декодированием Vosk/GigaAM
  или провайдером, что и голосовой чат, и отправляет распознанный текст как
  обычное сообщение. Во время записи скрепка заменяется красной точкой с
  таймером и подсказкой отмены, кнопка увеличивается и получает круговую волну
  (`VoiceWaveRingView`), смахивание влево отменяет запись. Анимация сферы
  переведена с полосы под сферой на такие же круговые волны вокруг сферы
  (`VoiceWaveRenderer`).
- Выбор декодера и Siri-волна (2026-12-16): в настройках «Голос» добавлен
  выбор декодера локальной речи — `GigaAM v3 + Vosk` (по умолчанию) или
  «только Vosk» для слабых телефонов (GigaAM не загружается, распакованная
  копия удаляется, файлы/видео идут через Vosk). Анимация сферы переделана на
  многослойные полупрозрачные ленты-волны под сферой в стиле Siri Wave: общая
  волна для прослушивания и озвучивания, сглаживание уровня по dt, плавная
  интерполяция параметров между состояниями, непрерывные фазы без рывков.
- GigaAM ASR и волновая анимация (2026-12-16): добавлен локальный движок
  GigaAM v3 CTC int8 (MIT, ~215 МБ, sherpa-onnx) для финальной расшифровки
  живых фраз, файлов и видео с откатом на Vosk; Vosk остаётся live
  partial/endpoint движком. Анимация прослушивания заменена на волны-кольца
  как при озвучивании; `AudioLevelMeter` получил адаптивный шумовой гейт,
  чтобы в тишине шкала не дрожала.
- Silero TTS и анимация (2026-12-16): добавлен Silero TTS v5.6 на ONNX Runtime
  1.28.2 (5 голосов 48 кГц: xenia, kseniya, baya, aidar, eugene) с
  нормализацией текста/ударениями через `SileroText` и `SileroTts`; старые 4
  голоса Piper сохранены (9 голосов). Модели ~100 МБ в `assets/silero`, таблицы
  iSTFT кэшируются, неактивный движок выгружается при переключении. Усилена
  анимация прослушивания: `AudioLevelMeter` (dB-шкала, 20 Гц) и более крупные
  пульсация/свечение/полосы в `VoiceOrbView`.
- Голоса, субтитры и умное завершение речи (2026-12-16): локальный Piper
  обновлён до четырёх моделей Piper 1.5 FP32 («Ирина», «Денис», «Дмитрий»,
  «Руслан», с `noise_scale=0.5`, `noise_w=0.333`) с отдельной скоростью
  локальной речи (по умолчанию 1.0). Добавлены два переключаемых стиля
  субтитров: блок текста с плавным окном до 5 строк (`BlockSubtitleView`,
  по умолчанию) и улучшенная бегущая строка с цветной подсветкой и затуханием
  у краёв (`SyncedTickerView`). Фиксированная 8-секундная пауза заменена
  `SmartEndpointDetector`: адаптивный шумовой порог, Vosk endpoint и эвристика
  незаконченной фразы (~1,1 с / до ~2,4 с); тумблер «Умное завершение речи»
  можно выключить и вернуть ручную паузу.
- Локальная озвучка и синхронные субтитры (2026-12-16): добавлен офлайн-синтез
  Piper (`sherpa-onnx` 2.0.4 + `piper-phonemize` 1.6.1, русские Piper 1.5
  VITS FP32 «Ирина»/«Денис»/«Дмитрий»/«Руслан» в `assets/piper`, извлечение в
  `files/piper`), источник озвучивания Piper/Android/провайдер, конвейер
  синтеза по предложениям через `AudioTrack` и откат на Android TTS. Прогресс
  речи (Android `onRangeStart`/таймер, `AudioTrack`, `MediaPlayer`) передаётся
  в `SyncedTickerView`, который прокручивает и подсвечивает субтитр со
  скоростью голоса; `SpeechTextChunker` сохраняет индексы исходного текста при
  очистке markdown.
- Скорость и UI (2026-12-15): добавлены `device_ui_dump` (компактный UI-дамп с
  `tap=X,Y` и строками списков `item#N`) и `device_input_text` (встроенный
  `AgentInputMethodService` для Unicode/кириллицы, временно подменяет IME и
  возвращает прежний). `device_file_read` читает `file://` из рабочей папки
  терминала, поэтому скриншоты не идут через Медиатеку; обход SAF переписан на
  пакетные запросы `DocumentsContract` (~7.5 с → <1 с). В тесте Telegram
  (папка «Общение», чат «Моя Лапочка») задача прошла за 13 шагов и ~79 с
  вместо 39 шагов и ~337 с с исчерпанием бюджета. Параллельные tool calls
  по-прежнему в P2.
- Ограничения текущего этапа: compaction внутри agent loop синхронная (может
  добавлять задержку на пороге), а не фоновая; точного tokenizer и 10–15%
  headroom нет; один agent shell на процесс (runs сериализованы), без idle-TTL
  и one-shot fallback. Полные tool results при сокращении сохраняются в
  artifacts и получают `artifact_read` id.
- Инструментальные тесты: `AppDatabaseMigrationTest` (v1 → v7 и
  конкурентная запись сообщений), `SettingsUiTest` (вкладка «Инструменты»,
  диалог правила; вкладка «Лимиты»), `DocumentIOTest`,
  `AgentRuntimeRecreationTest`, `TerminalScriptTest` (многострочный
  shell-скрипт, `;`, пайп), `RunLimitsPersistenceTest` и
  `PermissionNotificationTest` (фоновый запрос разрешения) и
  `ImageScaleTest` (resize/compress изображения). Все 13 тестов
  проходят. Запуск через `adb shell am instrument` не удаляет app package,
  в отличие от `connectedDebugAndroidTest`. На рабочем телефоне
  `connectedDebugAndroidTest` не использовать: AGP удаляет package после
  прогона и вместе с ним историю, настройки и ключи. Только
  `adb install -r` + `am instrument` и предварительный backup БД/префов.
- `AgentRuntime` рассылает события нескольким подписчикам: Activity
  регистрируется постоянно, голосовой сервис — как listener текущего run.
  Переподключение Activity больше не затирает единственный `uiListener`.
  В раскрытой карточке run показываются tool calls со статусом и временем.
  Результаты внешних MCP-инструментов оборачиваются как недоверенные данные.
  Прерванные подтверждения/вопросы показываются баннером над чатом с кнопкой
  «Скрыть» (статус меняется на `dismissed`).
- Подготовка релиза: `docs/release-checklist.md`, `CHANGELOG.md`.
- Последний опубликованный релиз: `0.6.1` (2026-12-18) — несколько вложений
  в одном сообщении чата (чипы с удалением, SQLite v8
  `messages.attachments_json`, мультимодальная/текстовая передача), кастомное
  меню типов файлов у скрепки в стиле темы («Фото и видео / Документы / Аудио /
  Все файлы») с множественным выбором и исправление потоковых `tool_calls`
  (JSON-null в `name`/`id` больше не превращается в `"null"`). В `0.6.0` —
  загружаемые офлайн-модели (карточка «Офлайн-модели» в «Голос» с прогрессом,
  отменой, удалением и рекомендациями Vosk + GigaAM / Silero v5.6), Android
  `SpeechRecognizer` как третий источник STT, скрытие блока «Окончание речи»
  без локальных моделей, исправление звука микрофона и группировка/компактные
  подробности агента в чате с переключателем в «Вид». В `0.5.1` исправлено
  сопоставление id стилей анимации; в `0.5.0` — локальные Vosk + GigaAM v3 и
  лёгкий декодер, Silero TTS v5.6 + Piper (9 голосов), голосовые сообщения в
  чате, 10 стилей анимации, удержание экрана, звук/вибрация микрофона и
  субтитры.

- Загружаемые модели, Android STT и исправление звука (2026-12-17):
  тяжёлые офлайн-модели (Vosk, GigaAM, Silero, Piper) вынесены из APK в
  загрузчик `ModelCatalog`/`ModelDownloadManager` (докачка, SHA-256,
  резервные URL, распаковка Vosk, метаданные Piper); на вкладке «Голос»
  добавлена карточка «Офлайн-модели» с прогресс-баром, отменой, удалением и
  рекомендуемыми опциями Vosk + GigaAM / Silero v5.6 после загрузки. Добавлен
  третий источник распознавания — Android `SpeechRecognizer` (экономный, без
  моделей); без моделей локальные источники скрыты, TTS откатывается на
  Android. Исправлен звук микрофона: `AudioTrack` переведён с MODE_STATIC
  (проверка состояния завершалась до воспроизведения) на потоковый с
  `USAGE_ASSISTANCE_SONIFICATION`.

## 18. Что остаётся после terminal

Обновлено 2026-12-11.

### P0 — перед выпуском терминала

- Закоммитить изменения и собрать release только по отдельному указанию.
- Проверить release-сборку с `ShizukuProvider` и зависимостями, а не только
  debug APK.
- Добавить автоматические тесты терминала: session-grant, приоритет,
  таймаут/отмену, недоступный Shizuku, отзыв разрешения, смерть процесса.
- Обновить `docs/current-setup.md` и `docs/agent.md`: там ещё написано, что
  произвольного shell нет; теперь есть opt-in developer-терминал.
- Проверить release APK на тестовом устройстве без установки поверх debug
  и без потери данных.

### P1 — развитие терминала

- Решить, нужен ли жёсткий приоритет `terminal_exec`: сейчас это soft-priority
  (сортировка + системный промпт), а не детерминированный router.
- Вынести session-grant в отдельный store с явным жизненным циклом и очисткой
  при удалении сессии; сейчас это память процесса и предупреждение в диалоге.
- Полноценный PTY/xterm для `vim`, `top`, интерактивных программ — отдельный
  этап, не MVP.
- Persistent shell для агента: **реализовано** как отдельная оболочка на run,
  не общая с ручным терминалом. `TerminalUserService` держит отдельные
  `agentShell`/`agentInput`/`agentCwd`/marker; AIDL получил
  `startAgentSession/executeAgent/cancelAgent/closeAgentSession`. Команда
  завершается маркером с `$?` и `$PWD`; cwd/env сохраняются внутри run, но не
  между разными run. `TerminalManager` закрывает сессию в `AgentRuntime`
  после run; при ошибке shell сессия сбрасывается. Пока это один agent shell
  на процесс (agent runs сериализованы), без idle-TTL и без one-shot fallback.
  Основная задержка была не в самом shell, а в model round-trip и
  трёхшаговом screenshot-пути (снимок → MediaStore → vision); в 2026-12-15
  путь сокращён через `device_ui_dump`, `device_input_text` и `file://` чтение
  скриншотов из рабочей папки.
- Выбор рабочей папки/проекта и корректная работа с SAF-путями; сейчас
  по умолчанию только внешние файлы приложения.
- Матрица Android 10–17 и производителей: Shizuku pairing, перезапуск сервера,
  отзыв разрешения, Samsung/Xiaomi/Pixel, поведение после reboot.
- Долгие команды и FGS-лимиты Android 15: проверить kill/resume и лимит
  `dataSync`.

### P2 — старый план, ещё не закрыто

- Параллельные read-only tool calls и composite tools.
- Remote/LAN-режим OpenCode — отдельный будущий продукт, не ядро.
- Code Mode/QuickJS, Accessibility, локальная LLM — отложены/не входят в MVP.
- `SettingsActivity` для списка встроенных tools всё ещё читает `McpManager`,
  а не единый реестр; это технический долг Phase 0.
- Room-миграция из плана не делалась: используется `SQLiteOpenHelper`;
  это осознанное отклонение, а не незавершённый баг.

### Внешний блокер

- Google Drive MCP: OAuth и `tools/list` работают, но `tools/call` требует
  включить Drive API и Drive MCP API в Google Cloud project.

### Не планируется без отдельного решения

- Переписывание на Kotlin, Gradle-модульный распил, remote-first,
  полный event sourcing с каждым токеном и push-протокол OpenCode.

