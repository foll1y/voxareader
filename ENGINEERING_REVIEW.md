# VoxaReader — Engineering Review & Remediation Report

- **Репозиторий:** `https://github.com/foll1y/voxareader`
- **Базовая ветка / коммит:** `main` @ `4b41991` (предшествующий аудит: [AUDIT_REPORT.md](file:///home/antigravity/voxareader/AUDIT_REPORT.md))
- **Инструкция по подписи релизов:** [docs/RELEASE_SIGNING.md](file:///home/antigravity/voxareader/docs/RELEASE_SIGNING.md)
- **Ограничения соблюдены:** APK не публиковался, GitHub Release не создавался, push в удалённый репозиторий не выполнялся, существующие тесты не удалялись, lint не отключался, новые runtime-зависимости не добавлялись (только `androidTestImplementation`), вся существующая функциональность (Supertonic, Edge TTS, Google Cloud TTS, Android System TTS, EPUB/FB2/TXT, WebView, Media3, офлайн-режим, совместимость с бэкапом v1) сохранена.

---

## Сводная таблица исправлений

| Проблема | Файл | Причина | Исправление | Тест | Результат |
|---|---|---|---|---|---|
| Неатомарная запись файлов и потеря предыдущего файла при ошибке | `util/AtomicFileWriter.kt`, `tts/WavWriter.kt` | `targetFile.delete()` до `renameTo()`, общий `.tmp`, отсутствие `fd.sync()` и резервного отката | Уникальный UUID `.tmp`, валидация размера, `fd.sync()`, 64-полосный `ReentrantLock` только вокруг синхронного коммита, `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)` с безопасным `.bak.tmp` откатом; `WavWriter` переведён на `AtomicFileWriter` | `AtomicFileWriterTest` (7 тестов), `WavWriterTest` (7 тестов) | PASS |
| Нет повышения приоритета `LOW → HIGH` при дедупликации и ранний `startedFlag` | `tts/TtsOrchestrator.kt`, `tts/PriorityGate.kt`, `tts/TtsEngine.kt`, `tts/SupertonicOfflineTtsEngine.kt` | Дедупликация присоединяла `HIGH` к `LOW` без промоушена; `startedFlag` выставлялся до получения пермита; не было явного жизненного цикла и защиты от голодания | Состояния `Created`/`WaitingForPermit`/`Running`/`Completed`/`Cancelled`/`Failed`, промоушен `LOW → HIGH` в очереди, anti-starvation (`maxConsecutiveHigh = 8`), `PriorityAwareTtsEngine`, очистка waiter в `finally`, `cancelForDocument` и защита по поколению документа от устаревших результатов | `PriorityGateTest` (5 тестов), `TtsOrchestratorTest` (18 тестов) | PASS |
| Подавление `CancellationException` через `runCatching` во всех 4 TTS-движках | `util/CoroutinesExt.kt`, `tts/SupertonicOfflineTtsEngine.kt`, `tts/EdgeTtsEngine.kt`, `tts/GoogleCloudTtsEngine.kt`, `tts/AndroidSystemTtsEngine.kt` | Стандартный `runCatching` превращал отмену корутины в `Result.failure`, провоцируя fallback на следующий движок | Введён `runSuspendCatching`, повторно пробрасывающий `CancellationException`, и добавлен `ensureActive()` между чанками Supertonic | `TtsOrchestratorTest` (сценарии отмены и повторного запроса), `EdgeTtsEngineTest` | PASS |
| Неограниченное чтение TXT, HTTP HTML, Google TTS, JSON-бэкапа и WebView | `util/InputSizeLimits.kt`, `parser/TxtParser.kt`, `parser/EpubParser.kt`, `parser/Fb2Parser.kt`, `parser/WebArticleImporter.kt`, `tts/GoogleCloudTtsEngine.kt`, `data/backup/BackupManager.kt`, `ui/settings/SettingsViewModel.kt`, `ui/webview/WebViewPageExtractor.kt` | `readBytes()`, `response.body?.string()`, полная копия JSON в RAM, отсутствие потоковых лимитов | Централизованы `InputSizeLimits`, `BoundedInputStream`, `BoundedInputReader`; TXT читается потоково за один проход (25 МБ); HTTP и Google TTS ограничены 10 МБ независимо от `Content-Length`; бэкап переведён на потоковый экспорт/импорт (50 МБ); WebView ограничен 5 МБ HTML / 2 МБ текста | `BoundedInputReaderTest` (5 тестов), `WebArticleImporterTest` (4 теста), `BookParsersTest` (8 тестов), `WebViewPageExtractorTest` (4 теста) | PASS |
| Релизный APK собирался через `assembleDebug` | `app/build.gradle.kts`, `.github/workflows/release.yml`, `.github/workflows/android-build.yml`, `docs/RELEASE_SIGNING.md` | Отсутствовала `signingConfigs.release` и проверка подписи в CI | Добавлена условная `signingConfigs.release` через `VOXA_*` / `voxa.*` (без секретов собирается неподписанный release APK); `release.yml` проверяет 5 секретов без вывода значений, запускает `testDebugUnitTest lintDebug assembleRelease`, проверяет подпись и SHA-256 через `apksigner`, удаляет временный keystore в `if: always()`; добавлен `lint` в `android-build.yml` | Локально `assembleRelease` (unsigned) — PASS; подпись постоянным ключом и `apksigner` в CI ожидают настройки GitHub Secrets | NOT VERIFIED (CI signing) / PASS (unsigned build) |
| Коллизии сопоставления и нетранзакционный импорт в `BackupManager` | `data/backup/DocumentFingerprint.kt`, `data/backup/BackupManager.kt`, `data/db/Entities.kt`, `data/db/Daos.kt`, `data/db/VoxaDatabase.kt`, `VoxaReaderApp.kt` | Сопоставление по `sourceUrl` или `(title, sourceType, totalParagraphs)` сливало разные книги; импорт не был атомарным | Введён SHA-256 `contentFingerprint` (Room `v1 → v2`, `MIGRATION_1_2` + индекс), нормализация URL, обёртка импорта в `database.withTransaction`, схема бэкапа `v2` с поддержкой `v1`, валидация импортируемых правил произношения | `BackupManagerTest` (9 тестов) — PASS; `VoxaDatabaseMigrationTest` (2 теста) скомпилирован | PASS (unit) / NOT VERIFIED (device migration) |
| Незаметный plaintext-fallback в `SecureApiKeyStore` и отсутствие редактирования секретов в краш-логах | `data/prefs/SecureApiKeyStore.kt`, `data/prefs/SettingsRepository.kt`, `ui/settings/SettingsViewModel.kt`, `ui/settings/SettingsScreen.kt`, `util/CrashLogManager.kt` | При сбое Android Keystore ключ молча сохранялся открытым текстом; `read()` скрывал ошибки расшифровки | Убран тихий fallback: добавлены `ApiKeyReadResult`, `KeystoreUnavailableException`, однократное восстановление невалидного ключа, безопасная миграция (не перезаписывает зашифрованный ключ и не удаляет legacy-ключ при сбое), диалог явного согласия пользователя в `SettingsScreen`; `CrashLogManager` редактирует `AIza...`, `X-Goog-Api-Key`, `key=`, `Authorization`, `Cookie` | `SecureApiKeyStoreTest` (3 теста), `SettingsViewModelTest` (4 теста), `CrashLogManagerTest` (1 тест) — PASS; `SecureApiKeyStoreAndroidTest` скомпилирован | PASS (unit) / NOT VERIFIED (device Keystore) |
| Риск ReDoS и выполнение regex на `Main` dispatcher | `parser/TextPreprocessor.kt`, `ui/pronunciation/PronunciationViewModel.kt`, `ui/pronunciation/PronunciationDialogs.kt` | Неограниченные шаблоны/тексты на `java.util.regex` и вычисление в `viewModelScope` на `Main` | `validateRule` (длина, вложенные квантификаторы, backreference), `BoundedCharSequence` с бюджетом 100k шагов, лимиты 50k входа / 100k выхода, линейный $O(n)$ заменщик для обычных слов, LRU-кэш на 128 паттернов, `.flowOn(computeDispatcher)` вне `Main` | `TextPreprocessorTest` (5 тестов, включая step-budget на `.*a.*a.*a.*a.*a.*b`), `PronunciationViewModelTest` (4 теста) | PASS |
| Риск зависания WebSocket в `EdgeTtsEngine` | `tts/EdgeTtsEngine.kt` | Нет общего таймаута ожидания `Path:turn.end`, игнорировался возврат `webSocket.send()`, не обрабатывался `onClosing`, не ограничивался буфер чанка | `withTimeout(chunkTimeoutMs)` с преобразованием локального таймаута в `IOException` для сохранения fallback, проверка `send()`, `onClosing`, `cancel()` в `onFailure`, лимит чанка 10 МБ, защита от двойного возобновления continuation | `EdgeTtsEngineTest` (8 тестов с `MockWebServer`: норма, таймаут, close без аудио, HTTP 500, отмена, дублирующиеся коллбэки, fallback) | PASS |
| Слабые настройки безопасности WebView | `ui/webview/WebViewSecurityPolicy.kt`, `ui/webview/WebViewExtractorScreen.kt` | Сторонние cookies включены по умолчанию, `shouldOverrideUrlLoading` пропускал любые схемы, не были отключены `file://`/popup/mixed content, не было очистки данных | Allowlist `http`/`https`, снятие credentials из отображаемого URL, сторонние cookies выключены по умолчанию (+переключатель в меню), очистка cookies/`WebStorage`/кэша/истории, отключение `allowFileAccess`, `allowContentAccess`, popup, mixed content, геолокации, `safeBrowsingEnabled = true`, полная очистка в `onDispose`, вынесена `applyHardenedWebViewSettings` | `WebViewSecurityPolicyTest` (3 теста) — PASS; `WebViewSecurityAndroidTest` скомпилирован | PASS (unit) / NOT VERIFIED (device WebView) |
| Загрузка `sherpa-onnx-2.0.4.aar` без SHA-256 | `app/build.gradle.kts` | Проверялся только размер файла (`< 10 MB`) и файл удалялся до переименования | Закреплён SHA-256 `1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc`, `upToDateWhen`, `GradleException` при несовпадении, атомарный `Files.move` | `./gradlew :app:downloadSherpaOnnxAar --rerun-tasks` и `compileDebugAndroidTestKotlin` (`Verified sherpa-onnx-2.0.4.aar SHA-256`) | PASS |
| Коллизии 32-битного хеша, гонки очистки и битый кэш в `AudioCacheManager` | `tts/AudioCacheManager.kt` | 8-символьный (32-бит) `shortHash`, отсутствие синхронизации при очистке, недокументированный мягкий лимит 512 МБ | 16-символьный (64-бит) `shortHash` + очистка legacy 8-символьных вариантов, синхронизация `cacheLock`, очистка осиротевших `.tmp` (> 5 мин), документированный мягкий лимит 512 МБ (`protectedFiles`), `isValidAudioFile` и `invalidateFile` | `AudioCacheManagerTest` (6 тестов), `TtsOrchestratorTest` | PASS |
| Монолит `PlaybackService` (1028 строк) и нетестируемость сценариев воспроизведения | `playback/PlaybackService.kt`, `PlaybackStateStore.kt`, `PlaybackQueueManager.kt`, `PlaybackCacheCoordinator.kt`, `PlaybackPrefetchCoordinator.kt`, `PlaybackSessionController.kt` | Вся логика очереди, кэша, префетча, состояния и Media3 была смешана в одном сервисе | Выделены 5 независимых pure-Kotlin компонентов (абстракция `PlaybackMediaPlayer` и `QueuedAudioItem`), `PlaybackService.kt` сокращён до 436 строк тонкой оболочки Media3/MediaSession/FGS. При тестировании выявлены и исправлены 3 бага: самоотмена `startJob` при переключении книги, коллизия retry-гардов `headerRetriedIndex`/`playerErrorRetriedIndex`, и переход `seekIfQueued` на удалённый после `clearAll()` файл | `PlaybackSessionControllerTest` (14 регрессионных сценариев из раздела 6), `PlaybackMediaIdTest` (4 теста) | PASS |

---

## 1. Подтверждённые проблемы

Подтверждены все 12 позиций исходного технического задания (подробности в [AUDIT_REPORT.md](file:///home/antigravity/voxareader/AUDIT_REPORT.md)):

1. Неатомарность `AtomicFileWriter` и прямая запись в `WavWriter`.
2. Отсутствие промоушена `LOW → HIGH` и ранний `startedFlag` в `TtsOrchestrator` / `PriorityGate` (plus отсутствовал anti-starvation).
3. **Дополнительно обнаруженный критический дефект:** все 4 TTS-движка использовали `kotlin.runCatching`, который перехватывал `CancellationException` и превращал отмену задачи в ошибку движка с последующим fallback.
4. Неограниченное чтение в RAM в `TxtParser`, `WebArticleImporter`, `GoogleCloudTtsEngine`, `SettingsViewModel`/`BackupManager`, `WebViewPageExtractor`/`WebViewExtractorScreen`.
5. Подмена release-артефакта через `assembleDebug` и отсутствие `apksigner`-проверки.
6. Коллизии дедупликации и нетранзакционный импорт в `BackupManager`.
7. Тихий plaintext-fallback и сокрытие ошибок расшифровки в `SecureApiKeyStore` / `SettingsRepository`, а также отсутствие маскировки секретов в `CrashLogManager`.
8. Потенциальный ReDoS и выполнение пользовательских regex на `Main` dispatcher в `TextPreprocessor` / `PronunciationViewModel`.
9. Отсутствие общего таймаута WebSocket, проверки `send()`, `onClosing()` и лимита буфера в `EdgeTtsEngine`.
10. Недостаточно жёсткие настройки безопасности `WebView` (сторонние cookies, отсутствие allowlist схем и кнопки очистки данных).
11. Проверка `sherpa-onnx-2.0.4.aar` только по размеру файла.
12. 32-битный хеш и отсутствие синхронизации/очистки `.tmp` в `AudioCacheManager`.
13. Монолитный `PlaybackService.kt` (1028 строк) без pure-JVM тестов жизненного цикла.

---

## 2. Неподтверждённые / уже исправленные проблемы

- **`EpubParser.kt` и `Fb2Parser.kt`:** ограниченное чтение и безопасный парсинг были реализованы ранее (в `v0.3.2`); в ходе remediation они переведены на общие `InputSizeLimits` и `BoundedInputReader`.
- **`GoogleCloudTtsEngine.kt`:** API-ключ уже передавался в заголовке `X-Goog-Api-Key`, а не в query-параметре URL.
- **`WebViewPageExtractor.kt`:** фолбэк с передачей сырого `outerHTML` в `extractFromPlainText` уже отсутствовал; добавлены явные лимиты размера HTML/текста/выделения.
- **Утечка содержимого страниц или ключей в логи:** в `app/src/main/` не обнаружено вызовов `android.util.Log` или `println` с содержимым страниц или учётными данными; дополнительно добавлена санитизация в `CrashLogManager`.
- **Android Auto Backup:** API-ключ уже был вынесен из DataStore в `noBackupFilesDir` (в `v0.3.2`).

---

## 3. Внесённые исправления (по приоритетам)

### P0 — Критические
- `app/src/main/java/com/voxareader/app/util/AtomicFileWriter.kt` — безопасная атомарная замена с UUID `.tmp`, `fd.sync()`, полосовой блокировкой только вокруг коммита и откатом `.bak.tmp`.
- `app/src/main/java/com/voxareader/app/tts/WavWriter.kt` — запись через `AtomicFileWriter`.
- `app/src/main/java/com/voxareader/app/util/CoroutinesExt.kt` — `runSuspendCatching`, сохраняющий `CancellationException`.
- `app/src/main/java/com/voxareader/app/tts/PriorityGate.kt`, `TtsEngine.kt`, `TtsOrchestrator.kt`, `SupertonicOfflineTtsEngine.kt`, `EdgeTtsEngine.kt`, `GoogleCloudTtsEngine.kt`, `AndroidSystemTtsEngine.kt` — явные состояния задач, промоушен `LOW → HIGH`, anti-starvation, защита от устаревших результатов и отмена при отсутствии потребителей.
- `app/src/main/java/com/voxareader/app/util/InputSizeLimits.kt`, `parser/TxtParser.kt`, `parser/EpubParser.kt`, `parser/Fb2Parser.kt`, `parser/WebArticleImporter.kt`, `tts/GoogleCloudTtsEngine.kt`, `data/backup/BackupManager.kt`, `ui/settings/SettingsViewModel.kt`, `ui/webview/WebViewPageExtractor.kt` — централизованные лимиты и потоковое чтение/запись.
- `app/build.gradle.kts`, `.github/workflows/release.yml`, `.github/workflows/android-build.yml`, `README.md`, `docs/RELEASE_SIGNING.md` — release signing через секреты, `lint` в CI, проверка подписи и SHA-256 через `apksigner`.

### P1 — Высокий приоритет
- `app/src/main/java/com/voxareader/app/data/backup/DocumentFingerprint.kt`, `BackupManager.kt`, `data/db/Entities.kt`, `Daos.kt`, `VoxaDatabase.kt`, `VoxaReaderApp.kt`, `app/schemas/.../2.json` — SHA-256 fingerprint, миграция Room `v1 → v2`, транзакционный импорт и валидация импортируемых правил.
- `app/src/main/java/com/voxareader/app/data/prefs/SecureApiKeyStore.kt`, `SettingsRepository.kt`, `ui/settings/SettingsViewModel.kt`, `SettingsScreen.kt`, `util/CrashLogManager.kt` — отказ от тихого plaintext-fallback, явный диалог согласия, безопасная миграция, редактирование секретов в краш-логах.
- `app/src/main/java/com/voxareader/app/parser/TextPreprocessor.kt`, `ui/pronunciation/PronunciationViewModel.kt`, `PronunciationDialogs.kt` — защита от ReDoS (статическая + step-budget), лимиты входа/выхода, LRU-кэш, вычисление вне `Main`.
- `app/src/main/java/com/voxareader/app/tts/EdgeTtsEngine.kt` — таймаут WebSocket, контроль `send()`, `onClosing`, `cancel()` в `onFailure`, лимит чанка, однократный resume.
- `app/src/main/java/com/voxareader/app/ui/webview/WebViewSecurityPolicy.kt`, `WebViewExtractorScreen.kt` — allowlist URL, сторонние cookies OFF по умолчанию, меню переключения и очистки данных, `applyHardenedWebViewSettings`, полная очистка при `onDispose`.

### P2 — Дополнительные улучшения
- `app/build.gradle.kts` — SHA-256 проверка `sherpa-onnx-2.0.4.aar` и атомарное перемещение.
- `app/src/main/java/com/voxareader/app/tts/AudioCacheManager.kt` — 64-битный хеш, синхронизация `cacheLock`, очистка `.tmp`, валидация аудиофайла и документация мягкого лимита 512 МБ.
- `app/src/main/java/com/voxareader/app/playback/PlaybackStateStore.kt`, `PlaybackQueueManager.kt`, `PlaybackCacheCoordinator.kt`, `PlaybackPrefetchCoordinator.kt`, `PlaybackSessionController.kt`, `PlaybackService.kt` — декомпозиция на тестируемые компоненты (1028 → 436 строк в `PlaybackService.kt`) и исправление 3 дефектов, выявленных новыми тестами.

---

## 4. Добавленные и обновлённые тесты

### Unit-тесты (JVM): 145/145 (базовый уровень был 70, добавлено **+75** тестов)
- Новые наборы:
  - `AtomicFileWriterTest` (7)
  - `BoundedInputReaderTest` (5)
  - `WebArticleImporterTest` (4)
  - `CrashLogManagerTest` (1)
  - `WebViewSecurityPolicyTest` (3)
  - `AudioCacheManagerTest` (6)
  - `PlaybackSessionControllerTest` (14 — все сценарии раздела 6)
- Расширенные наборы:
  - `TtsOrchestratorTest` (18), `PriorityGateTest` (5), `EdgeTtsEngineTest` (8), `BackupManagerTest` (9), `SecureApiKeyStoreTest` (3), `TextPreprocessorTest` (5), `PronunciationViewModelTest` (4), `SettingsViewModelTest` (4), `BookParsersTest` (8), `WebViewPageExtractorTest` (4).
- Прочие существующие тесты без изменений продолжают проходить (всего 28 тестовых классов).

### Инструментальные тесты (`app/src/androidTest/`): 3 файла (4 теста), скомпилированы
- `VoxaDatabaseMigrationTest.kt` (2 теста: миграция `1 → 2` и транзакционный `BackupManager.importJson` на реальной Room SQLite)
- `SecureApiKeyStoreAndroidTest.kt` (1 тест: реальный `AndroidKeyStore` AES-256-GCM и отсутствие plaintext на диске)
- `WebViewSecurityAndroidTest.kt` (1 тест: реальные `WebView` + `CookieManager` через `applyHardenedWebViewSettings`)

*(Выполнение `connectedDebugAndroidTest` на устройстве/эмуляторе в данной песочнице невозможно — статус `NOT VERIFIED`.)*

---

## 5. Результаты прогона проверок

Выполнена команда:
```bash
./gradlew testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin assembleRelease --no-daemon
```
- **Общий статус:** `BUILD SUCCESSFUL in 6m 53s` (exit code `0`)
- **`testDebugUnitTest`:** **145 passed, 0 failed, 0 errors, 0 skipped** (28 классов)
- **`lint`:** **0 errors, 65 warnings** (`GradleDependency`: 54, `AndroidGradlePluginVersion`: 3, `MonochromeLauncherIcon`: 2, `ObsoleteSdkInt`: 2, `ChromeOsAbiSupport`: 1, `ExportedService`: 1, `OldTargetApi`: 1, `UsableSpace`: 1)
- **`compileDebugAndroidTestKotlin`:** **PASS** (0 ошибок)
- **`downloadSherpaOnnxAar`:** **PASS** (`Verified sherpa-onnx-2.0.4.aar SHA-256: 1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc`)
- **`assembleDebug`:** **PASS** — `app/build/outputs/apk/debug/app-debug.apk` (83 МБ)
- **`assembleRelease`:** **PASS** — `app/build/outputs/apk/release/app-release-unsigned.apk` (76 МБ; `lintVitalAnalyzeRelease` выполнен, `lintVitalReportRelease` / `lintVitalRelease` — `SKIPPED` в данном неподписанном запуске без release secrets)
- **Подписанный release APK и `apksigner` в CI:** **NOT VERIFIED** (GitHub Secrets пока не заданы: `[]`)

---

## 6. Оставшиеся проблемы и техдолг

1. **Постраничная загрузка `observeParagraphs`:** для романов на 5–15 тыс. абзацев `ReaderScreen` по-прежнему загружает список абзацев целиком (осознанно не менялось без отдельного прогона на устройстве, чтобы не сломать мгновенный `scrollToItem` по главам/закладкам).
2. **`isMinifyEnabled = false` для release:** R8/shrinking оставлен выключенным до проверки keep-правил JNI для `sherpa-onnx` и `onnxruntime` на физическом устройстве.
3. **`WebViewExtractorScreen` без `ViewModel`:** экран по-прежнему использует `rememberCoroutineScope()` для сохранения извлечённой статьи (при пересоздании Activity во время сохранения есть риск отмены).
4. **Не выполнен runtime-прогон `androidTest`:** тесты скомпилированы, но требуют эмулятора или реального Android-устройства.
5. **Не настроены GitHub Secrets для релизной подписи:** CI-пайплайн готов, но первый подписанный релиз потребует создания keystore и настройки секретов.
6. **Lint-предупреждение `ExportedService`:** относится к `PlaybackService` (`android:exported="true"`, необходимому для `MediaSessionService`), целесообразно проверить защиту кастомных экшенов от внешних приложений.

---

## 7. Что требует ручной проверки на устройстве

Рекомендуемый чек-лист (Pixel / Android 14–15):

1. Фоновое воспроизведение Media3: уведомление, пауза/перемотка с экрана блокировки и Bluetooth-гарнитуры, остановка через swipe.
2. Длительное воспроизведение с переключением книг, абзацев и TTS-движков (Supertonic ↔ Edge ↔ System ↔ Google Cloud) без зависаний и утечек.
3. Работа Supertonic под нагрузкой памяти (`onTrimMemory`, корректная остановка дискового префетча без обрыва текущего абзаца).
4. `SecureApiKeyStore`: ввод и чтение Google Cloud API-ключа, проверка диалога согласия при недоступности Keystore, отсутствие ключа в облачном бэкапе и краш-логах.
5. `WebViewExtractorScreen`: сайты с JS и авторизацией, переключение сторонних cookies, блокировка нестандартных схем (`intent://`, `file://`), кнопка очистки cookies/`WebStorage`/истории.
6. Миграция Room `v1 → v2` поверх реальной библиотеки `v0.4.0` и повторный импорт экспортированного JSON-бэкапа.
7. Прогон `./gradlew connectedDebugAndroidTest` на устройстве/эмуляторе.
8. После настройки GitHub Secrets: проверка подписанного `VoxaReader-v*.apk`, одноразовый переезд с debug-подписи через экспорт/импорт JSON, затем обновление следующей версии поверх без потери данных.

---

## 8. Требуемые GitHub Secrets

В `Settings → Secrets and variables → Actions` необходимо добавить (подробнее — [docs/RELEASE_SIGNING.md](file:///home/antigravity/voxareader/docs/RELEASE_SIGNING.md)):

- `RELEASE_KEYSTORE_BASE64`
- `RELEASE_KEYSTORE_PASSWORD`
- `RELEASE_KEY_ALIAS`
- `RELEASE_KEY_PASSWORD`
- `RELEASE_CERT_SHA256`

*(Ни сам keystore, ни пароли в репозиторий не добавляются.)*

---

## 9. Изменения форматов данных и резервных копий

- **Room Database (`v1 → v2`):**
  - В таблицу `documents` добавлено поле `contentFingerprint TEXT NOT NULL DEFAULT ''` и индекс `index_documents_contentFingerprint`.
  - Миграция реализована через `VoxaDatabase.MIGRATION_1_2` с экспортированной схемой `app/schemas/com.voxareader.app.data.db.VoxaDatabase/2.json`.
- **JSON-бэкап (`schemaVersion: 1 → 2`):**
  - В `BackupDocument` добавлено необязательное поле `contentFingerprint: String? = null`.
  - Обратная совместимость сохранена полностью: `BackupManager` принимает `schemaVersion in 1..2`, автоматически вычисляет `contentFingerprint` для старых документов и бэкапов v1.

---

## 10. Честная повторная оценка проекта: **8.3 / 10**

| Область | Оценка | Обоснование |
|---|---|---|
| Надёжность и многопоточность | **8.5 / 10** | Атомарная запись, явная state machine и промоушен в оркестраторе, отказ от подавления `CancellationException`, потоковые лимиты и защита Edge WebSocket. Снижено из-за отсутствия пагинации для очень больших книг и отсутствия длительного soak-теста на устройстве. |
| Безопасность | **8.5 / 10** | Нет тихого plaintext-fallback, санитизация краш-логов, ReDoS-защита, hardened WebView, SHA-256 проверка нативного AAR. Снижено из-за невыполненного ревью внешних `Intent`-экшенов `PlaybackService` и непроверенного на железе `AndroidKeyStore`. |
| Архитектура | **8.0 / 10** | `PlaybackService` разбит на 5 понятных тестируемых компонентов, Room-миграция и транзакции аккуратные. Снижено из-за `WebViewExtractorScreen` без `ViewModel` и отсутствия пагинации `observeParagraphs`. |
| Тестирование | **8.5 / 10** | 145/145 unit-тестов (+75 новых), включая `MockWebServer`, конкурентную запись, приоритеты и 14 сценариев playback; добавлены 3 файла instrumentation-тестов. Снижено, так как `connectedDebugAndroidTest` не запускался на физическом устройстве/эмуляторе. |
| Release Engineering | **7.8 / 10** | Готовый pipeline с `assembleRelease`, `apksigner`, `lint` и документацией переезда. Снижено, пока не настроены GitHub Secrets, не проверена реальная подпись в CI и отключён R8 (`isMinifyEnabled = false`). |

Проект больше не выглядит как хрупкий пет-проект: критические пути потери данных, OOM, зависания TTS и тихой утечки ключа закрыты и покрыты регрессионными тестами. До оценки 9+ не хватает запуска `androidTest` на железе, настройки постоянной подписи в GitHub Secrets, включения R8 с проверенными JNI keep-правилами и пагинации чтения очень длинных книг.
