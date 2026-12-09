# Свежий взгляд: Voice Assistant и OpenCode V2

Дата: 2026-12-09. Это проектный документ, а не описание уже реализованного
поведения. Он отвечает на вопрос: какие идеи OpenCode V2 стоит перенести в
Android-приложение, какие нужно адаптировать, а какие не имеют смысла на
телефоне.

Источники: официальная документация OpenCode V2 (`agents`, `tools`,
`permissions`, `compaction`, `sessions`, `MCP`, `skills`, `commands`) и
локальная модель `qwen4-35b` как независимый ревьюер. Текущий код приложения
изучен заново, без опоры на предыдущие костыли вокруг поиска файлов.

## 1. Главный вывод

Сейчас приложение уже решает многие задачи, которые OpenCode решает через
данные: агентный цикл, инструменты, подтверждения, контекст, subagents,
артефакты и фоновые запуски. Но эти решения «зашиты» в Java-код:

- режимы `Chat / Plan / Agent` — ветки кода;
- список инструментов и их схемы — литералы в `McpManager`;
- риск инструмента — наборы строк в `PermissionManager`;
- доступные инструменты роли — ещё несколько наборов в `AgentEngine`;
- планирование — принудительный вызов `agent_update_plan` перед каждым
  запуском;
- завершение — отдельный `agent_task_done`;
- subagent — синхронный вызов инструмента, который блокирует родителя;
- выполнение — отдельные executor'ы в `AgentRuntime`, `MainActivity` и
  `VoiceSessionService`;
- история и состояние — JSON в `SharedPreferences`.

OpenCode отличается не количеством инструментов, а **моделью данных**:

> агент — это профиль; инструмент — это запись реестра; разрешение — это
> правило `(action, resource, effect)`; сессия — это durable-объект; цикл
> запуска — единый и не зависит от конкретного инструмента.

Именно этого не хватает приложению. Добавлять новые специальные инструменты
под формулировки — неправильный путь. Нужно сделать один раз нормальные
примитивы и научить модель выбирать их параметры.

## 2. Что именно делает OpenCode V2

### Агенты

Агент — декларативный профиль:

- `mode`: `primary`, `subagent`, `all`;
- `description`;
- `model` (может наследоваться от родителя);
- `system` prompt;
- упорядоченные `permissions` (`action`, `resource`, `effect`);
- `steps`;
- `hidden`, `color`, `disabled`.

Встроенные агенты: **Build** (основной), **Plan** (read-only), **General**
(subagent), **Explore** (read-only subagent). Скрытые служебные агенты
занимаются compaction, заголовками и summary. Subagent запускается в отдельной
дочерней сессии в фоне; родитель получает отчёт, а не весь журнал ребёнка.
Глубина вложенности по умолчанию — один уровень.

### Инструменты

Инструменты — первоклассные примитивы с действиями и ресурсами:

- файлы: `read`, `glob`, `grep`, `edit`, `write`, `patch`;
- команды: `shell`;
- интернет: `webfetch`, `websearch`;
- изображения: `generate_image`;
- взаимодействие: `question`;
- инструкции: `skill`;
- автоматизация: `subagent`, `execute` (Code Mode), sessions, worktrees,
  browser;
- MCP-инструменты подключаются динамически.

Важно не название, а свойства: у инструмента есть схема, permission-action,
ресурс, политика, результат и признак «недоверенные данные». Модель видит
только те инструменты, которые разрешены её профилю.

### Разрешения

Правило:

```json
{ "action": "edit", "resource": "src/**", "effect": "allow" }
```

`effect`: `allow`, `ask`, `deny`. Последнее совпавшее правило выигрывает.
Есть сохранённые подтверждения (один раз/всегда), политики, которые жёстко
запрещают, и отдельная проверка выхода за пределы проекта. Для файлов
ресурсом является нормализованный путь, для shell — команда, для web —
URL/домен, для subagent — ID агента.

### Контекст

Compaction запускается около лимита контекста, суммирует старую часть диалога
и оставляет рядом примерно 15k свежих токенов. Сводка имеет структуру:
цель, решения, завершённое, активное, блокеры, следующие шаги, файлы.
Поддерживается фоновая подготовка сводки и ручной compaction.

### Сессии и выполнение

Общий фоновый сервис владеет сессиями, конфигурацией, плагинами, разрешениями
и выполнением инструментов. Клиенты подключаются к нему. Это не «ещё один
слой»: именно это даёт единое состояние, восстановление после смерти
процесса и независимость UI от выполнения.

## 3. Сопоставление с текущим приложением

| OpenCode V2 | Текущее приложение | Что делать |
|---|---|---|
| Агент как профиль | Режимы Chat/Plan/Agent в коде | Заменить на профили агентов |
| Plan — отдельный агент | Plan — фильтр инструментов + обязательный план | План сделать необязательным; Plan — профиль |
| Completion по отсутствию tool calls | Обязательный `agent_task_done` | Убрать обязательный done, завершать естественно |
| Инструменты — реестр | Схемы и риск в нескольких switch/Set | Один `ToolRegistry` |
| `(action, resource)` permissions | Риск по имени инструмента | Правила по действию и ресурсу |
| Subagent — дочерняя сессия | Синхронный tool call | Durable child session, фон, отчёт |
| Единый сервис выполнения | Несколько executor'ов | Один SessionRunner/AgentService |
| SQLite/сервисное состояние | JSON в SharedPreferences | Room/SQLite + файлы артефактов |
| Compaction по токенам | По количеству сообщений | Токен-бюджет и структурная сводка |
| `question` tool | Только permission-диалоги | Добавить уточняющий вопрос |
| Skills/commands | Команды уже есть | Команды оставить; skills добавить позже |
| MCP namespaced tools | Частично; риск на сервер | Namespace + единый реестр |
| Code Mode / shell / LSP / worktrees | Нет | Не переносить |

## 4. Целевая архитектура Android

```text
MainActivity / VoiceSessionService / notifications
                  │  submit input, subscribe events
                  ▼
            SessionRunner (single owner)
             ├─ SessionStore          — сессии, сообщения, checkpoint'ы
             ├─ AgentProfileStore     — primary/subagent профили
             ├─ RunEngine             — model → tools → observations → model
             ├─ ToolRegistry          — схемы, риск, executor, renderer
             ├─ PermissionEngine      — (action, resource) правила и grants
             ├─ ModelRouter           — провайдер/модель профиля
             ├─ ContextManager        — бюджет, compaction, artifacts
             ├─ SubagentManager       — child sessions, бюджеты, отмена
             └─ AuditLog              — append-only события
                  │
                  ▼
           Android tool executors
       SAF/MediaStore, web, notifications, alarms,
       calendar, music, MCP HTTP, media analysis
```

`AgentService` — foreground service, который держит процесс и владеет
`SessionRunner`. `MainActivity` и голосовой сервис — **клиенты**, а не
владельцы выполнения. Переключение «чат ↔ голос» меняет только renderer
событий.

## 5. Профили агентов

Предлагаемый набор по умолчанию:

```json
{
  "id": "assistant",
  "mode": "primary",
  "description": "Быстрый голосовой и текстовый помощник",
  "model": "active",
  "steps": 8,
  "tools": ["files.search", "files.read", "web.search", "web.fetch",
            "device.status", "device.notify", "device.schedule",
            "music.control", "question.ask"],
  "permissions": [
    {"action": "files.read", "resource": "saf:**", "effect": "ask"},
    {"action": "device.notify", "resource": "*", "effect": "allow"}
  ]
}
```

Профили:

- **assistant** — обычный чат/голос, быстрые ответы, безопасные действия;
- **planner** — read-only, может строить план, не изменяет файлы;
- **executor** — полный набор, запись и действия с подтверждениями;
- **explore** — subagent: поиск/чтение/web/video, ничего не меняет;
- **researcher** — subagent: web + файлы + summary;
- **writer** — subagent: создаёт/переписывает файлы, destructive — только с
  подтверждением родителя;
- **reviewer** — subagent: проверяет результат, read-only;
- скрытые **compactor**, **title**, **summary**.

Профиль задаёт:

- system prompt;
- модель (наследуется, если не задана);
- `steps` и бюджеты;
- фильтр инструментов;
- permission-правила;
- `surfaces`: chat, voice, background;
- `hidden`, `description`, `color`.

Пользователь выбирает primary-профиль в диалоге; subagent выбирается по ID.
Текущие «Чат / План / Агент» становятся ярлыками профилей:

- Чат → `assistant` без инструментов или с безопасным набором;
- План → `planner`;
- Агент → `executor`.

## 6. Как должен работать цикл

1. Пользователь отправляет сообщение; создаётся `Run` в сессии.
2. Собирается контекст: system prompt профиля → skills/instructions → описания
   доступных инструментов → task card → summary → последние сообщения.
3. Модель отвечает; если tool calls нет — это финальный ответ.
4. Для каждого tool call:
   - реестр проверяет, что инструмент доступен профилю;
   - permission engine проверяет `(action, resource)`;
   - при `ask` создаётся durable permission request и запуск переходит в
     `waiting_permission`;
   - инструмент выполняется; результат нормализуется в `ToolResult`;
   - результат добавляется в контекст как **данные**, не как инструкции.
5. Цикл повторяется до финального ответа, `question`, отмены или бюджета.
6. Checkpoint пишется перед каждым шагом и перед каждым инструментом.

Не нужно:

- принудительно вызывать `agent_update_plan` перед каждым запуском;
- требовать `agent_task_done` для завершения;
- делать отдельный цикл для голоса и текста;
- делать отдельный цикл для каждого subagent-типа.

Планирование:

- `plan.update` — обычный необязательный инструмент;
- planner-профиль может требовать его;
- executor вызывает его сам, если задача многошаговая;
- простые задачи (уведомление, поиск файла, погода) не платят за план.

Бюджеты:

- `maxSteps`;
- `maxTokens` (вход + выход);
- `maxWallClock`;
- `maxCost`;
- для голоса — более короткий wall-clock и «отвечай по мере готовности».

Завершение:

- нет tool calls → финальный текст;
- бюджет → модель получает последний шанс: «сформулируй итог и что осталось»;
- отмена → `cancelled`, дочерние запуски отменяются;
- ошибка инструмента → структурированный результат, модель решает, повторять
  или нет.

## 7. Инструменты: реестр и таксономия

### 7.1 Одна запись реестра

Вместо схем и риск-наборов в разных файлах:

```java
ToolSpec.builder("files.search")
    .title("Поиск файлов")
    .description("...")
    .schema(fileSearchSchema)          // один источник истины
    .action("files.read")              // permission action
    .resourceResolver(args -> "saf:" + args.folder)
    .risk(Risk.READ)
    .executor(fileTools::search)
    .renderer(FileResultRenderer::render)
    .artifactExtractor(FileTools::artifacts)
    .surfaces(CHAT, VOICE)
    .build();
```

`AgentEngine` больше не знает имён инструментов. `PermissionManager` не хранит
`SAFE_TOOLS`/`DESTRUCTIVE_TOOLS`. Настройки не перечисляют инструменты вручную.

### 7.2 Универсальные семейства

Инструменты должны соответствовать пользовательским глаголам, а не API:

| Семейство | Инструменты | Комментарий |
|---|---|---|
| `files` | `search`, `read`, `write`, `edit`, `delete`, `move`, `copy`, `mkdir`, `stat` | SAF + MediaStore; поиск с фильтрами |
| `media` | `video.analyze`, `video.frames` | тяжёлая обработка, отдельно от чтения |
| `web` | `search`, `fetch` | `fetch` сейчас отсутствует; результаты недоверенные |
| `device` | `status`, `notify`, `schedule`, `alarm`, `share`, `open`, `calendar` | универсальные действия |
| `music` | `control` | громкость, транспорт, поиск в выбранном приложении |
| `subagent` | `spawn`, `cancel` | профиль + brief + бюджет |
| `question` | `ask` | уточнение/выбор без угадывания |
| `plan` | `update` | необязательный |
| `mcp` | `<server>.<tool>` | динамически, с фильтрацией и лимитами |

Не нужны:

- `latest_video`, `latest_screenshot` — это фильтры `files.search`;
- отдельный инструмент под каждую формулировку;
- отдельный «русский» или «английский» поиск;
- инструмент, который сам решает, что пользователь имел в виду.

### 7.3 Результат инструмента

Единый формат:

```json
{
  "status": "ok",
  "summary": "Найдено 3 видео",
  "data": {"items": []},
  "artifacts": [],
  "untrusted": false,
  "truncated": false,
  "user_action": null
}
```

Для ошибок:

- `denied` — с действием, ресурсом и remediation;
- `not_found` — с указанием проверенных источников;
- `needs_permission` — с запросом;
- `needs_input` — с вопросом;
- `failed` — с классом ошибки (transient/permanent/user-fixable).

Инструмент не показывает диалог и не бросает исключение. Диалог показывает
цикл.

### 7.4 MCP

- Каждый сервер получает namespace.
- MCP-инструменты попадают в тот же реестр.
- Схемы и описания сервера считаются недоверенными; результат — тоже.
- По умолчанию MCP-инструменты `ask`.
- Ограничение размера результата и таймаут.
- Ошибка MCP не должна ломать остальные инструменты.
- OAuth на Android — отдельная задача; сейчас HTTP Bearer.

### 7.5 Code Mode

В OpenCode `execute` позволяет модели писать JS и объединять инструменты.
Для Android это не первый шаг:

- нужен JS-runtime, память и старт;
- большая поверхность безопасности;
- Play-политика;
- модель и так хорошо вызывает инструменты.

Вместо этого:

- параллельные независимые read-only вызовы;
- batch-параметры (`files.move(paths[])`);
- детерминированные composite-инструменты
  (`media.cleanupScreenshots`), собранные из примитивов;
- меньше round trips за счёт device snapshot (батарея, сеть, время,
  foreground app) в system context.

## 8. Разрешения

### Модель

```text
(action, resource, effect)
```

Действия:

- `files.read`, `files.search`, `files.write`, `files.delete`;
- `web.search`, `web.fetch`;
- `media.analyze`;
- `device.notify`, `device.schedule`, `device.open`, `device.share`;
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
- `*` для явно глобальных действий.

Примеры:

```json
[
  {"action": "files.read", "resource": "saf:Documents/**", "effect": "allow"},
  {"action": "files.write", "resource": "saf:Documents/**", "effect": "ask"},
  {"action": "files.delete", "resource": "*", "effect": "ask"},
  {"action": "web.fetch", "resource": "url:*", "effect": "ask"},
  {"action": "device.notify", "resource": "*", "effect": "allow"},
  {"action": "subagent.spawn", "resource": "agent:explore", "effect": "allow"}
]
```

Правила:

- destructive — всегда новое подтверждение, «Всегда» не сохраняется;
- `allow` на запись в папку не означает `allow` на удаление;
- ресурс нормализуется до SAF URI/домена/ID;
- подтверждение показывает действие, ресурс и сохраняемый шаблон;
- отказ — структурированный результат, не исключение;
- содержимое web/файлов/MCP не может выдать разрешение;
- `deny` из политики сильнее любого grant;
- voice-профиль ужесточает правила: destructive в голосе запрещён, требуется
  чат.

### Что делать с текущими настройками

Оставить простой экран «Права»:

- для каждой группы инструментов — базовое правило;
- для папок/доменов — список исключений;
- для destructive — предупреждение, без «Всегда»;
- показывать сохранённые шаблоны и давать их удалить.

Не нужно заставлять пользователя редактировать сырой JSON на телефоне.

## 9. Сессии, subagents и выполнение

### Сессии

- Корневая сессия — диалог пользователя.
- `Run` — один запуск внутри сессии.
- Дочерняя сессия — subagent.
- У сессии есть профиль, модель, бюджеты, план, checkpoint и артефакты.
- Одна активная run на сессию; очередь команд.
- Дерево отмены: отмена родителя отменяет детей.
- События: `text.delta`, `tool.start`, `tool.finish`, `permission`,
  `question`, `subagent`, `usage`, `finished`.

### Subagents

- Запускаются в фоне, не блокируют родителя.
- Получают свой system prompt, brief, фильтр инструментов, бюджет.
- Не получают всю историю родителя; только brief и явные ссылки.
- Не задают вопросы пользователю напрямую; возвращают `needs_input`.
- Права детей — пересечение прав родителя и профиля, не расширение.
- Возвращают `summary`, `artifacts`, `usage`, `status`.
- Глубина 1 (Android MVP), fan-out 2–4.
- Родитель может продолжать работу или ждать отчёт; UI показывает дочернюю
  карточку.
- Writer/Reviewer/Explore/Researcher — профили, а не отдельные ветки
  `AgentEngine`.

### Фон и смерть процесса

- `AgentService` — единственный владелец `SessionRunner`.
- Перед каждым шагом/инструментом — checkpoint в SQLite.
- Состояния `waiting_permission` и `waiting_input` durable.
- После перезапуска приложение предлагает «Продолжить» с того же шага.
- Не повторять уже совершённый side effect; audit log — источник истины.
- Уведомление с прогрессом и «Стоп» для каждого активного run.
- Голос и текст подписываются на один поток событий.

## 10. Контекст и compaction

Текущий `ChatContextBuilder` использует количество сообщений и грубую оценку
`chars/3`. Для видео и больших файлов это опасно: один результат может
занять весь бюджет.

Целевая схема:

1. **Task card** — цель, ограничения, критерий успеха. Пишется планом или
   первым сообщением; не сжимается.
2. **System + tools** — стабильный префикс для prompt caching.
3. **Summary** — структурированная сводка старой части:
   - objective;
   - decisions;
   - completed;
   - active;
   - blockers;
   - files/artifacts;
   - next move.
4. **Recent** — последние ~15k токенов.
5. **Tool results** — компактные; большие тела заменяются artifact ref.

Правила:

- триггер по оценке токенов, а не по числу сообщений;
- не сжимать незавершённый tool call;
- фоновая подготовка сводки;
- ручной `/compact`;
- отдельная модель/профиль для compaction;
- хранить полную историю, даже если в контекст идёт сводка;
- не терять артефакты: ссылка дешевле содержимого.

## 11. Голос и текст

Голос — это **профиль поверхности**, а не отдельный агент.

- Один `SessionRunner` для обоих режимов.
- Переключение чата/голоса меняет только renderer: текст или TTS.
- Ответ всегда сохраняется в одну историю.
- Если ответ завершился в чате — текст; если в голосе — TTS; переключение не
  отменяет run.
- Голосовой профиль:
  - короткий ответ;
  - только безопасные/разрешённые инструменты;
  - destructive-действия — «откройте чат»;
  - подтверждение голосом для write/communicate;
  - пауза/барge-in не отменяет уже начатый инструмент.
- Стриминг TTS по предложениям, чтобы не ждать весь ответ.
- Для длинных списков — «первые 5 и предложение открыть чат».

## 12. Хранение

`SharedPreferences` с JSON — главный технический риск. Нужно:

- Room/SQLite (WAL) для сессий, сообщений, run, событий, grants, artifacts;
- файлы для крупных вложений и backup'ов;
- шифрование чувствительных полей (SQLCipher или Android Keystore +
  application-level encryption);
- транзакции на append/update;
- миграции;
- экспорт/бэкап по желанию.

Минимальные таблицы:

```text
sessions(id, parent_id, agent_id, status, model, budget, checkpoint)
messages(id, session_id, role, content, created_at, artifact_ref)
runs(id, session_id, status, stop_reason, usage, started_at, ended_at)
events(id, run_id, type, payload, created_at)
grants(id, action, resource, scope, agent_id, session_id, expires_at)
artifacts(id, digest, mime, size, uri, created_at)
audit(id, run_id, event, actor, created_at)
```

## 13. Что не переносить

- `shell` — на Android нет безопасного аналога; intents не являются shell.
- `git`/worktrees/LSP — нет среды и смысла.
- browser automation — Custom Tabs не даёт управления.
- многоклиентный daemon/AIDL — приложение одно, сложность не оправдана.
- Code Mode JS — только после измерений и при явной необходимости.
- JSONC — достаточно JSON.
- «инструмент под каждую формулировку» — запрещённый паттерн.

## 14. Поэтапный план

### Phase 0. Реестр инструментов

- Ввести `ToolSpec`, `ToolRegistry`, `ToolResult`.
- Перенести все текущие инструменты в один реестр.
- Схемы, риск, permission-action, renderer, artifact extractor — из реестра.
- `AgentEngine`, `PermissionManager`, `SettingsActivity` читают реестр.
- Поведение не менять; только убрать дублирование.

### Phase 1. Профили агентов и цикл

- Ввести `AgentProfile` (JSON в assets + пользовательские overrides).
- Заменить режимы Chat/Plan/Agent на профили.
- Убрать обязательный `agent_update_plan` и `agent_task_done`.
- `plan.update` — необязательный инструмент.
- `question.ask` — новый инструмент.
- Фильтрация инструментов по профилю.
- Модель и steps — из профиля.

### Phase 2. Единое выполнение

- `SessionRunner` + `AgentService` как единственный владелец.
- `MainActivity`/`VoiceSessionService` — клиенты событий.
- Убрать отдельный voice executor.
- Room/SQLite, checkpoint'ы, resume.
- Одна история и один renderer для чата/голоса.

### Phase 3. Permissions

- `PermissionEngine` с `(action, resource)`.
- Нормализация SAF/MediaStore/URL/package/agent.
- Сохранённые шаблоны, scopes, политики.
- Voice-ограничения.
- Audit log на каждое решение.

### Phase 4. Subagents

- Дочерние сессии и профили.
- Фоновый запуск и отчёты.
- Бюджеты, отмена дерева, пересечение прав.
- Writer/Reviewer/Researcher.

### Phase 5. Контекст

- Токен-бюджет и структурная сводка.
- Фоновый compaction.
- Artifact refs.
- `/compact`.

### Phase 6. Универсальные инструменты

- `web.fetch`.
- `device.schedule` (timer/reminder) с единым контрактом.
- MCP namespace и фильтрация.
- Device snapshot.
- Параллельные read-only вызовы и composite tools.

## 15. Риски

1. **Большой рефакторинг.** Делать phases 0–1 без изменения поведения, с
   тестами и debug-сборками.
2. **Потеря данных.** Room-миграция должна быть обратимой; сначала
   экспортировать старые сессии.
3. **Permission sprawl.** «Всегда» только для неразрушительных и с явным
   шаблоном; destructive — всегда once.
4. **Prompt injection.** web/файлы/MCP — untrusted; запрещено получать
   разрешения из их содержимого.
5. **Голосовая задержка.** Не запускать тяжёлые инструменты без явной
   необходимости; streaming TTS; короткие ответы.
6. **Фон.** Android убьёт процесс без foreground service; один владелец
   выполнения и checkpoint'ы обязательны.
7. **Стоимость.** Профили с дешёвыми моделями, бюджеты, лимиты кадров и
   контекста.

## 16. Что оставить из текущего

- SAF/MediaStore, backup, diff, редактор, артефакты.
- Шифрование ключей.
- STT/TTS и голосовой UI.
- Audit log.
- Команды `/имя`.
- Разделение чата и голоса на уровне отображения.
- Аккуратные подтверждения destructive-действий.
- Существующие тесты ручных сценариев и debug-сборки.

Главный принцип: **сначала данные и контракты, потом инструменты и UI**.
Иначе снова появятся `latest_video`, русские алиасы и блокирующиеся
subagents.
