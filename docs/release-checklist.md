# Release checklist

Обновлено: 2026-12-10.

## Перед сборкой

- [ ] Проверить `git status` и закоммитить изменения.
- [ ] Поднять `versionCode` и `versionName` в `android/app/build.gradle`.
- [ ] Обновить `CHANGELOG.md`.
- [ ] Убедиться, что release-подпись доступна (`keystore.properties`).
- [ ] Сделать резервную копию данных телефона (история, настройки, SAF-папки).

## Проверки

- [ ] `./gradlew :app:testDebugUnitTest`
- [ ] `./gradlew :app:assembleDebugAndroidTest`
- [ ] `adb shell am instrument -w com.opencode.voice.test/androidx.test.runner.AndroidJUnitRunner`
- [ ] `./gradlew :app:assembleDebug :app:lintDebug`
- [ ] Проверить миграцию БД на копии реальных данных.
- [ ] Проверить голос: STT, TTS, паузу, разрешения.
- [ ] Проверить subagent: обычный, фоновый, resume после смерти процесса.
- [ ] Проверить MCP: токен, таймаут, недоверенный результат.
- [ ] Если включён developer-терминал: `id`, `cd`, отмена, `terminal_exec`,
  остановка Shizuku, отзыв разрешения; release APK на телефон не ставить.

## Сборка

- [ ] `./gradlew :app:assembleRelease`
- [ ] Проверить APK: version, подпись, размер, имя
  `voice-assistant-X.Y.Z.apk`.
- [ ] Установить release только по отдельному указанию.

## Публикация

- [ ] Создать тег и GitHub release только по отдельному указанию.
- [ ] Приложить APK с именем `voice-assistant-X.Y.Z.apk` и SHA-256.
- [ ] Не публиковать, если есть незакрытые P0.

## Важно

`connectedDebugAndroidTest` удаляет app package после прогона. Для проверки
на личном телефоне использовать только ручной `adb shell am instrument` после
резервной копии.
