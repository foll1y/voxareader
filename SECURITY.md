# Security Policy

## Сообщить об уязвимости

Если вы обнаружили проблему безопасности в VoxaReader, пожалуйста, **не создавайте публичный issue**. Используйте приватную отправку через GitHub Security Advisories:

- https://github.com/foll1y/voxareader/security/advisories/new

По возможности укажите версию приложения (`versionName` / тег), версию Android, шаги воспроизведения и влияние проблемы.

## Поддерживаемые версии

| Версия | Поддержка обновлений безопасности |
|---|---|
| Последний релиз (`v*`) / `main` | Поддерживается |
| Более старые версии (включая `v0.4.0` и ниже с debug-подписью) | Не поддерживаются (обновитесь до актуального релиза) |

## Ключевые меры безопасности

- **Хранение API-ключа Google Cloud:**
  - Передаётся исключительно в HTTP-заголовке `X-Goog-Api-Key` (не в query-параметре URL).
  - Хранится в `noBackupFilesDir`, шифруется через `AndroidKeyStore` (`AES/GCM/NoPadding`, 256 бит).
  - Автоматический тихий fallback на открытый текст отсутствует: при недоступности Keystore требуется явное согласие пользователя.
  - Исключён из Android Auto Backup, device-to-device transfer и ручного JSON-экспорта.
- **Сетевая безопасность:**
  - `android:usesCleartextTraffic="false"` в `AndroidManifest.xml` (принудительный HTTPS для сети приложения).
  - В `EdgeTtsEngine` ограничены размер аудиочанка (10 МБ) и общий таймаут WebSocket-соединения.
  - В `GoogleCloudTtsEngine` и `WebArticleImporter` действует потоковое ограничение размера HTTP-ответа (10 МБ) независимо от заголовка `Content-Length`.
- **WebView-экстрактор:**
  - Разрешены только схемы `http://` и `https://` (`WebViewSecurityPolicy`); учётные данные из URL удаляются при отображении.
  - Сторонние cookies отключены по умолчанию (включаются только явным переключателем в меню).
  - Отключены `allowFileAccess`, `allowContentAccess`, `javaScriptCanOpenWindowsAutomatically`, `setSupportMultipleWindows`, геолокация и mixed content (`MIXED_CONTENT_NEVER_ALLOW`); включён `safeBrowsingEnabled`.
  - Доступна очистка cookies, `WebStorage`, кэша и истории; ресурсы освобождаются в `onDispose`.
- **Защита парсеров и словаря произношения:**
  - Централизованные лимиты входных данных (`InputSizeLimits`) и потоковое чтение (`BoundedInputStream` / `BoundedInputReader`) для EPUB, FB2, TXT, HTML и JSON-бэкапов.
  - В `TextPreprocessor` действует статическая проверка шаблонов, бюджет шагов (100 000), лимиты длины входа/выхода и выполнение вне `Main` dispatcher для защиты от ReDoS.
- **Целостность бинарных зависимостей и релизов:**
  - Загрузка `sherpa-onnx-2.0.4.aar` при сборке проверяется по закреплённому SHA-256.
  - Загрузка офлайн-модели Supertonic 3 int8 (~129 МБ) проверяется по SHA-256 и защищена от ZipSlip при распаковке.
  - Релизные APK подписываются постоянным сертификатом из GitHub Secrets; CI проверяет подпись и SHA-256 fingerprint через `apksigner` и публикует файл `.sha256`.
- **Логи сбоев:**
  - `CrashLogManager` редактирует возможные секреты (`AIza...`, `X-Goog-Api-Key`, `key=`, `Authorization`, `Cookie`) перед записью отчёта на диск.

## Приватность `mapping.txt` (R8)

Файл `app/build/outputs/mapping/release/mapping.txt` **никогда не прикрепляется** к публичному GitHub Release — он загружается только как отдельный CI-артефакт (`voxareader-r8-mapping-<tag>`, срок хранения 90 дней) для деобфускации стек-трейсов через `retrace`.

> **Важно для публичных репозиториев:** в GitHub Actions для **публичных** репозиториев артефакты доступны для скачивания авторизованным пользователям GitHub (даже если они не прикреплены к релизу). Если требуется строго приватное хранение `mapping.txt`, переносите его во внешнее закрытое хранилище с ограниченным доступом.

## Известные нюансы

- `PlaybackService` имеет `android:exported="true"`, так как этого требует `MediaSessionService`. Дополнительная фильтрация вызывающих пакетов для пользовательских `Intent`-экшенов находится в плане дальнейшего укрепления (см. `ENGINEERING_REVIEW.md`).
