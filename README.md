# VoxaReader

Личная Android-читалка и фоновый аудиоплеер для книг (`EPUB`, `FB2`, `.fb2.zip`, `TXT`) и веб-статей с русской и английской озвучкой — онлайн, через локальный аудиокэш и полностью офлайн на базе **Supertonic 3 int8 (`sherpa-onnx` 2.0.4)**.

## Возможности

- **Интерфейс Obsidian Glass:** тёмная OLED- и светлая темы, фокус-подсветка текущего абзаца, плавающая панель управления, быстрый выбор TTS-движка, голоса, шагов качества, паузы между абзацами и глубины буфера прямо из экрана чтения.
- **Импорт веб-статей:**
  - Приём через системное меню «Поделиться» (`ACTION_SEND`) и выделение текста (`ACTION_PROCESS_TEXT`).
  - Быстрая загрузка и очистка текста статьи по HTTP/HTTPS.
  - Встроенный **WebView-экстрактор** для страниц с JavaScript или авторизацией (кнопки «Извлечь статью» и «Выделенное», allowlist `http://`/`https://`, сторонние cookies выключены по умолчанию с переключателем в меню и кнопкой очистки cookies/`WebStorage`/кэша/истории).
- **Читалка и закладки:** автоскролл, переход по главам, закладки с цитатой и заметкой, автосохранение позиции.
- **Фоновый аудиоплеер (Media3 / ExoPlayer):** работа с выключенным экраном, управление из уведомления и с гарнитуры, единая очередь воспроизведения, обрезка тишины, скорость `0.6×–2.5×` без повторного синтеза, таймер сна (по минутам или «До конца главы») с плавным затуханием.
- **Живой индикатор кэширования:** статус и прогресс-бар фонового буфера под полосой прогресса чтения, ручное скачивание аудио с отменой и счётчик кэша в библиотеке. Кэш ограничен мягким лимитом **512 МБ** (LRU с защитой активного документа) и автоматически инвалидируется при изменении правил произношения.
- **Словарь произношения и диагностика:** замены слов/аббревиатур и regex-правила с защитой от ReDoS (проверка шаблонов + бюджет шагов 100 000 + выполнение вне `Main` dispatcher), предпросмотр «До → После», массовый импорт списком (в том числе из вывода нейросети) и локальный журнал сбоев с редактированием возможных секретов в разделе «Настройки → Диагностика».
- **Резервное копирование:**
  - **Android Auto Backup** / перенос устройства (БД и несекретные настройки DataStore; аудиокэш, ONNX-модель и API-ключ исключены).
  - Ручной потоковый экспорт/импорт всей библиотеки, позиций, закладок и правил произношения в JSON (схема `v2` с обратной совместимостью для `v1`, транзакционный импорт, дедупликация по SHA-256 `contentFingerprint`).

## Скриншоты

> Скриншоты пока не добавлены в репозиторий. Рекомендуется разместить актуальные снимки экрана в `docs/screenshots/` и подключить их ниже:

| Экран | Рекомендуемый файл |
|---|---|
| Библиотека и счётчик кэша | `docs/screenshots/library.png` |
| Экран чтения с подсветкой абзаца | `docs/screenshots/reader.png` |
| Шторка выбора TTS и буфера | `docs/screenshots/tts-sheet.png` |
| Встроенный WebView-экстрактор | `docs/screenshots/webview.png` |
| Настройки и офлайн-модель | `docs/screenshots/settings.png` |

## Поддерживаемые форматы и лимиты

Формат **PDF не поддерживается**. Для защиты от OOM все входные данные читаются потоково с централизованными ограничениями (`InputSizeLimits`):

| Источник / формат | Особенности | Лимит размера |
|---|---|---|
| `EPUB` | Оглавление NCX/nav, потоковое чтение нужных записей | Архив 150 МБ / запись 10 МБ / текст 50 МБ |
| `FB2` / `.fb2.zip` | Автодетект кодировки (включая `windows-1251`) | Вход 80 МБ / распакованный XML 60 МБ |
| `TXT` | Автодетект UTF-8 / UTF-16 / CP1251, однопроходный скан | 25 МБ |
| Веб-статья (HTTP/HTTPS) | Загрузка через OkHttp с проверкой реального потока | 10 МБ |
| WebView-экстрактор | HTML / `innerText` / выделение | HTML 5 МБ символов / текст 2 МБ символов |
| JSON-бэкап | Экспорт/импорт схемы `v2` (совместим с `v1`) | 50 МБ |

## TTS-движки и требования

Поддерживается автоматическое переключение на резервный движок при ошибке сети или сбое синтеза (если включено в настройках).

| Движок | Режим | API-ключ | Особенности и требования |
|---|---|---|---|
| **Supertonic 3 int8** (`sherpa-onnx` 2.0.4) | Офлайн (локально) | Не нужен | Модель ~129 МБ (`128 774 318` байт), проверка SHA-256 при скачивании, защита от ZipSlip, 10 голосов (`0–9`), `ru`/`en`, шаги качества `4–10`, WAV 22.05 кГц, буфер очереди `3–50` абзацев, CPU (`numThreads = 2`), ABI `arm64-v8a` / `armeabi-v7a` |
| **Microsoft Edge Neural** | Онлайн | Не нужен | Голоса `DmitryNeural`, `SvetlanaNeural` и мультиязычные; WebSocket с общим таймаутом и лимитом чанка 10 МБ |
| **Google Cloud TTS** | Онлайн | Свой ключ | Голоса `Chirp 3 HD` / `WaveNet`; ключ передаётся в заголовке `X-Goog-Api-Key`, лимит ответа 10 МБ |
| **Android System TTS** | Офлайн / зависит от системы | Не нужен | Использует системный движок устройства как резервный вариант |

## Установка APK

- **Требования:** Android 8.0+ (`minSdk = 26`), архитектура `arm64-v8a` или `armeabi-v7a`.
1. Перейдите в раздел **[Releases](https://github.com/foll1y/voxareader/releases)** и скачайте `VoxaReader-v*.apk` и `VoxaReader-v*.apk.sha256`.
2. При необходимости проверьте контрольную сумму:
   ```bash
   sha256sum -c VoxaReader-v*.apk.sha256
   ```
3. Установите APK на устройство, разрешив установку из выбранного источника.
4. Промежуточные debug-сборки из `main` доступны во вкладке **Actions** → **Android Build & Test** → артефакт `voxareader-debug-apk`.

> **Подпись и обновление поверх старой версии:** релизные сборки подписываются постоянным сертификатом из GitHub Secrets с проверкой `apksigner` и SHA-256 fingerprint (см. [`docs/RELEASE_SIGNING.md`](docs/RELEASE_SIGNING.md)). Релизы до `v0.4.0` включительно подписывались debug-ключом — при одноразовом переходе на релизную подпись предварительно выполните `Настройки → Экспорт в JSON`, удалите старую версию, установите подписанный APK и восстановите данные через `Настройки → Импорт JSON`. Все последующие релизы устанавливаются поверх без потери данных.

## Настройка API keys (Google Cloud TTS)

1. Создайте API-ключ с доступом к **Cloud Text-to-Speech API** в Google Cloud Console.
2. Откройте в приложении `Настройки → Google Cloud TTS`, вставьте ключ и выберите голос (например, `ru-RU-Chirp3-HD-*`).
3. Ключ хранится в `noBackupFilesDir` в зашифрованном виде через `AndroidKeyStore` (`AES/GCM/NoPadding`, 256 бит), **не** попадает в Android Auto Backup, device transfer и ручной JSON-экспорт, а также редактируется в локальных краш-логах. При недоступности Keystore приложение не сохраняет ключ открытым текстом без вашего явного согласия.

## Сборка из исходников

- **Инструменты:** JDK 17+ (в CI используется JDK 21), Android SDK 35 (`compileSdk = 35`, `targetSdk = 35`, `minSdk = 26`).
- При первой сборке Gradle автоматически скачает `app/libs/sherpa-onnx-2.0.4.aar` и проверит его SHA-256 (`1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc`). Файл включён в `.gitignore` и кэшируется в CI.
- В release-сборке включены **R8 (`isMinifyEnabled = true`)** и **сжатие ресурсов (`isShrinkResources = true`)**.

```bash
# Проверки, компиляция instrumentation-тестов и debug APK
./gradlew testDebugUnitTest lint compileDebugAndroidTestKotlin assembleDebug

# Неподписанный release APK (без секретов подписи)
./gradlew assembleRelease

# Подписанный release APK (локально, не коммитить keystore!)
VOXA_KEYSTORE_PATH=/path/to/voxareader-release.keystore \
VOXA_KEYSTORE_PASSWORD='***' \
VOXA_KEY_ALIAS='voxareader' \
VOXA_KEY_PASSWORD='***' \
./gradlew assembleRelease
```

Подробности по выпуску релизов: [`docs/RELEASING.md`](docs/RELEASING.md) и [`docs/RELEASE_SIGNING.md`](docs/RELEASE_SIGNING.md).

## Архитектура

```text
app/src/main/java/com/voxareader/app/
├── data/
│   ├── backup/     # BackupManager (JSON v1/v2, транзакции), DocumentFingerprint (SHA-256)
│   ├── db/         # Room v2 (VoxaDatabase, MIGRATION_1_2, Entities, Daos)
│   └── prefs/      # DataStore настроек, SecureApiKeyStore (AndroidKeyStore AES-GCM)
├── parser/         # EPUB, FB2, TXT, ArticleExtractor, WebArticleImporter, TextChunker, TextPreprocessor
├── playback/       # Media3 PlaybackService + pure-Kotlin SessionController / Queue / Cache / Prefetch / StateStore
├── tts/            # TtsOrchestrator, PriorityGate, Supertonic (sherpa-onnx), Edge, Google Cloud, System, AudioCacheManager, WavWriter
├── ui/             # Jetpack Compose + ViewModel: library, reader, pronunciation, settings, webview, components, theme
└── util/           # AtomicFileWriter, InputSizeLimits, CoroutinesExt, CrashLogManager
```

## Известные ограничения

- Формат `PDF` не поддерживается.
- `observeParagraphs` в экране чтения загружает список абзацев книги целиком (без постраничной пагинации), что может быть заметно на книгах объёмом 5–15 тыс. абзацев.
- Офлайн-модель Supertonic 3 работает на CPU (`provider = "cpu"`, `numThreads = 2`), без ускорения через NNAPI/TPU.
- `WebViewExtractorScreen` пока сохраняет извлечённую статью через `rememberCoroutineScope()` без отдельного `ViewModel`.
- При первом переходе со сборок с debug-подписью (до `v0.4.0` включительно) на подписанный release APK требуется однократная переустановка через JSON-бэкап.

## Roadmap

- Настройка постоянного release keystore и публикация первого подписанного R8-релиза.
- Проверка R8-сборки, всех TTS-движков и `connectedDebugAndroidTest` на физическом Android-устройстве.
- Постраничная загрузка абзацев для очень длинных книг.
- Вынесение логики сохранения из `WebViewExtractorScreen` в `ViewModel` и дополнительная фильтрация внешних `Intent`-экшенов `PlaybackService`.

## Contributing

1. Сделайте fork репозитория и создайте ветку от `main`.
2. Добавьте или обновите регрессионные тесты для изменений логики.
3. Перед отправкой PR убедитесь, что проходят проверки:
   ```bash
   ./gradlew testDebugUnitTest lint compileDebugAndroidTestKotlin assembleDebug
   ```
4. Не коммитьте keystore, API-ключи, `local.properties` и скачиваемые `.aar`/модели.

О найденных уязвимостях сообщайте приватно согласно [`SECURITY.md`](SECURITY.md).

## Лицензия

Файл `LICENSE` пока **не выбран** владельцем репозитория. До его добавления права на распространение и повторное использование кода не предоставляются явно — уточняйте условия у автора.
