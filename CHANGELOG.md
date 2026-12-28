# Changelog

Формат основан на [Keep a Changelog](https://keepachangelog.com/ru/1.1.0/). Версионирование соответствует тегам `v*`.

## [Unreleased]

## [0.6.0] - 2026-12-28

### Added
- Прозрачный статус реального источника TTS (`activeEngine`, `activeVoiceLabel`, `isFallbackEngine`) в мини-плеере, доке читалки, шторке озвучки и настройках; предупреждающая подсветка при срабатывании fallback.
- Мгновенный сброс и пересинтез TTS: реактивный `resetTtsSession` при смене `TtsConfigSignature` через `settingsFlow` (отменяет in-flight синтез и очищает очередь `player`, без автостарта на паузе), `ACTION_RESET_TTS`, кнопки «Сбросить TTS-сессию» и «Пересинтезировать документ» (с подтверждением).
- Подсказки тембра для всех **10** голосов Supertonic 3 (`0..9`) и `VoiceCatalog.shortVoiceLabel`.
- Настройка поведения одиночного тапа по абзацу (`ReaderTapMode`: `IMMERSIVE`, `NONE`, `PLAY`) с сохранением в DataStore и иммерсивным скрытием панелей читалки.
- `ParagraphActionSheet` по долгому нажатию (без кнопок `•••` на абзацах), `QuickAddPronunciationDialog` (12 чипов слов из абзаца), отдельные шторки скорости `ReaderSpeedSheet` (`0.6–2.5×`) и таймера сна `ReaderSleepSheet`, подсветка текущей главы в `ReaderTocSheet`.
- Единая двувкладочная шторка `ReaderTtsSheet` («Озвучка» / «Вид текста») с баннером активного/fallback-источника, сворачиваемыми параметрами Supertonic (`5/8` шагов и буфер `3–50`), локальным состоянием слайдеров и всеми 3 темами (`SYSTEM`, `DARK`, `LIGHT`).
- Поиск с очисткой, сворачиваемый предпросмотр «Проверка (До → После)» (кнопка «Тест» в TopAppBar) и Undo-снэкбар при удалении правил в словаре произношения.
- Реактивная история навигации (`canGoBack` + `BackHandler`) и блокировка/спиннер `isExtracting` в `WebViewExtractorScreen`.
- 3 новых регрессионных теста в `PlaybackSessionControllerTest` (`15`–`17`): всего **149/149** JVM unit-тестов.

### Changed
- Полноширинный `MiniPlayerBar` с прогресс-линией, FAB `+` над мини-плеером, дедупликация hero-карточки при пустом поиске, автофокус поиска, плюрализация `materials_count` (`values` + `values-ru`).
- Единый `EngineAccordionSection` в настройках (автораскрытие сохранённого движка, все 10 чипов Supertonic, глаз/очистка для Google-ключа, подтверждения удаления модели и очистки кэша, пауза плеера перед проверкой голоса, локальные слайдеры).
- Минимальный размер интерактивных кнопок в обновлённых экранах приведён к `48dp`.
- `EqualizerBars` запускает бесконечную анимацию только во время активного воспроизведения.

### Fixed
- Убраны дублирующиеся ручные `refreshQueueAction(true)` в `SettingsViewModel` и `ReaderTtsSheet`, чтобы исключить двойной сброс очереди при смене настроек TTS.
- Адаптивный верхний отступ `LazyColumn` в `ReaderScreen` при показе полоски кэша (`108dp`), чтобы первый абзац не перекрывался.
- Устранены 5 ошибок lint `MissingTranslation` за счёт синхронизации строк в `values-ru/strings.xml`.

## [0.5.1] - 2026-12-25

### Fixed
- В экране чтения убран случайный запуск озвучивания при обычном нажатии на абзац. Явный запуск чтения с выбранного абзаца перенесён в меню действий по долгому нажатию (кнопка «Озвучить с этого абзаца»).

## [0.5.0] - 2026-12-25

### Added
- Полноценная R8-минификация (`isMinifyEnabled = true`), сжатие ресурсов (`isShrinkResources = true`) и точечные ProGuard-правила только для JNI-классов `OfflineTts` (`sherpa-onnx` 2.0.4) и `SourceFile`/`LineNumberTable` (с сохранением `mapping.txt` как отдельного CI-артефакта).
- Валидация неполной конфигурации release-подписи в `app/build.gradle.kts` (fail-fast с `GradleException`).
- Декомпозиция `PlaybackService` (1028 → 436 строк) на тестируемые pure-Kotlin компоненты: `PlaybackStateStore`, `PlaybackQueueManager`, `PlaybackCacheCoordinator`, `PlaybackPrefetchCoordinator`, `PlaybackSessionController`.
- Миграция Room `v1 → v2` (`documents.contentFingerprint` + индекс `index_documents_contentFingerprint`) и схема JSON-бэкапа `v2` (с полной обратной совместимостью для `v1`).
- Централизованные потоковые лимиты входных данных (`InputSizeLimits`, `BoundedInputStream`, `BoundedInputReader`).
- `WebViewSecurityPolicy`, отключение сторонних cookies по умолчанию, переключатель в меню и действие очистки cookies/`WebStorage`/кэша/истории.
- 75 новых JVM unit-тестов (всего **145/145** в 28 классах), включая 14 сценариев `PlaybackSessionControllerTest`, `MockWebServer`-тесты `EdgeTtsEngineTest`, `AtomicFileWriterTest`, `AudioCacheManagerTest`, `BoundedInputReaderTest`, `WebArticleImporterTest`, `WebViewSecurityPolicyTest`, `CrashLogManagerTest`.
- 3 скомпилированных набора инструментальных тестов (`app/src/androidTest/`): `VoxaDatabaseMigrationTest`, `SecureApiKeyStoreAndroidTest`, `WebViewSecurityAndroidTest`.
- Документация для публикации: `SECURITY.md`, `docs/RELEASING.md`, `docs/RELEASE_SIGNING.md`, `AUDIT_REPORT.md`, `ENGINEERING_REVIEW.md`, `CHANGELOG.md` и обновлённый `README.md`.

### Changed
- `AtomicFileWriter`: уникальные UUID `.tmp`, проверка размера, `fd.sync()`, полосовая блокировка только на синхронном коммите и безопасный откат `.bak.tmp`; `WavWriter.writePcm16MonoWav` переведён на `AtomicFileWriter`.
- `TtsOrchestrator` и `PriorityGate`: явные состояния задач, повышение приоритета `LOW → HIGH` при дедупликации, anti-starvation (`maxConsecutiveHigh = 8`), защита от устаревших результатов по поколению документа, `runSuspendCatching` без подавления `CancellationException`.
- `BackupManager`: дедупликация по SHA-256 `contentFingerprint` вместо `sourceUrl`/`title`, транзакционный импорт (`withTransaction`), потоковый экспорт/импорт, валидация правил произношения.
- `SecureApiKeyStore` и `SettingsRepository`: убран незаметный plaintext-fallback (добавлено явное согласие пользователя через диалог при сбое Keystore), безопасная миграция, редактирование секретов в `CrashLogManager`.
- `TextPreprocessor` и `PronunciationViewModel`: защита от ReDoS (статическая проверка + step budget 100 000), лимиты входа/выхода, линейная замена слов, LRU-кэш шаблонов, выполнение вне `Main` dispatcher.
- `EdgeTtsEngine`: таймаут ожидания WebSocket, проверка возврата `send()`, обработка `onClosing`, `cancel()` в `onFailure`, лимит аудиочанка 10 МБ, однократный resume continuation.
- `AudioCacheManager`: 64-битный `shortHash` (16 hex), синхронизация `cacheLock`, очистка осиротевших `.tmp`, валидация аудиофайлов и документированный мягкий лимит 512 МБ.
- `downloadSherpaOnnxAar` в `app/build.gradle.kts`: проверка SHA-256 (`1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc`) и атомарное перемещение.
- `.github/workflows/release.yml`: сборка через `assembleRelease` с постоянной подписью из GitHub Secrets, `lint`, `compileDebugAndroidTestKotlin`, проверка подписи и SHA-256 через `apksigner`, проверка `sha256sum -c`, загрузка `mapping.txt` как CI-артефакта (не в Release) и удаление временного keystore в `if: always()`.
- `.github/workflows/android-build.yml`: добавлены `lint` и `compileDebugAndroidTestKotlin`.

### Fixed
- Исправлены 3 дефекта, выявленные при тестировании нового playback-слоя: самоотмена `startJob` при переключении книги, коллизия retry-гардов `headerRetriedIndex`/`playerErrorRetriedIndex`, и попытка `seekIfQueued` перейти на удалённый после `clearAll()` файл кэша.

## [0.4.0]
- Выделены `ViewModel` для экранов и разбиты крупные UI-файлы.
- Исправлена выгрузка памяти в `onTrimMemory`.

## [0.3.2]
- Инвалидация кэша с учётом правил произношения и LRU-очистка.
- Вынос хранения API-ключа Google Cloud в `noBackupFilesDir` / `AndroidKeyStore`.
- Укрепление парсеров книг (`EPUB`, `FB2`) и сервиса воспроизведения.

## [0.3.1]
- Массовый импорт правил произношения из обычного текста и вывода нейросетей.

## [0.3.0]
- Индикатор кэширования буфера и прогресс-бар в реальном времени.
- Детерминированный `PriorityGateTest`.
- Подготовка к публичному релизу и workflow выпуска APK по тегам `v*`.

## [0.2.1]
- Исправлен нативный сбой при остановке/удалении документа.
- Потоковая запись WAV 22.05 кГц, приоритетная очередь и глубокий локальный буфер.

## [0.2.0]
- Интерфейс Obsidian Glass, бесшовный плейлист ExoPlayer и выбор TTS-движка из экрана чтения.
