# Руководство по выпуску релизов (VoxaReader)

Релизы публикуются автоматически через GitHub Actions (`.github/workflows/release.yml`) при отправке Git-тега формата `v*` (например, `v0.5.0`).

## 1. Одноразовая подготовка подписи и GitHub Secrets

Перед первым подписанным релизом настройте постоянный keystore и все 5 секретов репозитория согласно [docs/RELEASE_SIGNING.md](RELEASE_SIGNING.md):

- `RELEASE_KEYSTORE_BASE64`
- `RELEASE_KEYSTORE_PASSWORD`
- `RELEASE_KEY_ALIAS`
- `RELEASE_KEY_PASSWORD`
- `RELEASE_CERT_SHA256`

Если хотя бы один секрет отсутствует, workflow завершится с ошибкой до сборки и **не опубликует** релиз.

## 2. Предрелизный чек-лист

1. Обновите `versionCode` (строго +1 или больше предыдущего!) и `versionName` в `app/build.gradle.kts`.
   - Текущее состояние в `main`: `versionCode = 8`, `versionName = "0.4.0"`. Для следующего релиза увеличьте, например, до `versionCode = 9`, `versionName = "0.5.0"`.
2. Перенесите изменения из секции `[Unreleased]` в новую версию с датой в `CHANGELOG.md`.
3. Выполните локальную проверку:
   ```bash
   ./gradlew testDebugUnitTest lint compileDebugAndroidTestKotlin assembleRelease
   ```
4. Проверьте на физическом Android-устройстве (Pixel / целевой Android):
   - запуск приложения после R8-обфускации;
   - работу всех 4 TTS-движков (Supertonic 3, Edge Neural, Google Cloud, Android System);
   - фоновое воспроизведение Media3, уведомление и кнопки гарнитуры;
   - экспорт и импорт JSON-бэкапа (включая старый бэкап v1);
   - обновление поверх предыдущей версии, подписанной тем же release keystore (данные Room, настройки и API-ключ должны сохраниться).
5. Убедитесь, что `git status` чист и в репозиторий не попали keystore, пароли или временные файлы.

## 3. Публикация тега

```bash
git tag -a v0.5.0 -m "Release v0.5.0"
git push origin main
git push origin v0.5.0
```

## 4. Что делает CI (`.github/workflows/release.yml`)

1. Проверяет наличие всех 5 секретов (без вывода значений в логи).
2. Декодирует keystore во временный файл раннера (`${{ runner.temp }}/release.keystore`, `chmod 600`).
3. Запускает `./gradlew testDebugUnitTest lint compileDebugAndroidTestKotlin assembleRelease --stacktrace` (с включёнными R8 и `isShrinkResources`).
4. Проверяет наличие `app/build/outputs/mapping/release/mapping.txt`.
5. Проверяет подпись `app-release.apk` через `apksigner verify --verbose --print-certs` и сверяет SHA-256 fingerprint сертификата с `RELEASE_CERT_SHA256`.
6. Формирует `VoxaReader-${TAG}.apk` и `VoxaReader-${TAG}.apk.sha256` и проверяет контрольную сумму (`sha256sum -c`).
7. Сохраняет `mapping.txt` как CI-артефакт `voxareader-r8-mapping-${TAG}` (90 дней, **не** прикрепляется к GitHub Release).
8. Публикует **только** `VoxaReader-${TAG}.apk` и `VoxaReader-${TAG}.apk.sha256` в GitHub Releases.
9. В любом исходе (`if: always()`) удаляет временный keystore.

## 5. Проверка опубликованного APK

```bash
sha256sum -c VoxaReader-v0.5.0.apk.sha256
apksigner verify --verbose --print-certs VoxaReader-v0.5.0.apk
```

Сравните `Signer #1 certificate SHA-256 digest` с сохранённым отпечатком вашего постоянного сертификата.

## 6. Деобфускация стек-трейсов через `mapping.txt`

Скачайте артефакт `voxareader-r8-mapping-<tag>` из запуска GitHub Actions и пропустите стек-трейс из `Настройки → Диагностика` через `retrace` (входит в Android SDK / R8):

```bash
retrace mapping.txt crash.txt
```

## 7. Гарантии обновления без удаления приложения

Для установки обновления поверх предыдущей версии должны совпадать:
- `applicationId`: `com.voxareader.app`;
- сертификат подписи: постоянный release keystore;
- `versionCode`: строго больше установленной версии;
- корректные Room-миграции (`VoxaDatabase.MIGRATION_*`) при каждом изменении схемы БД.

> **Одноразовый переход с `v0.4.0`:** релизы до `v0.4.0` включительно подписывались debug-ключом. Android не позволяет обновить debug-подпись на release-подпись напрямую — сделайте `Настройки → Экспорт в JSON`, удалите старую версию, установите подписанный релизный APK и выполните `Настройки → Импорт JSON`. Все последующие релизы будут обновляться поверх без потери данных.
