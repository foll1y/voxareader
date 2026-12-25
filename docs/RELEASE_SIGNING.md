# Release Signing Setup (VoxaReader)

Релизные APK VoxaReader собираются через `assembleRelease` и подписываются постоянным релизным сертификатом, который хранится **только в GitHub Secrets** (файл keystore никогда не коммитится в репозиторий).

Если необходимые секреты не заданы, workflow `.github/workflows/release.yml` намеренно завершится с ошибкой, а локальный `./gradlew assembleRelease` соберёт неподписанный `app/build/outputs/apk/release/app-release-unsigned.apk`.

## 1. Генерация постоянного keystore (один раз)

```bash
keytool -genkeypair -v \
  -keystore voxareader-release.keystore \
  -alias voxareader \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000
```

Сохраните `voxareader-release.keystore` и пароли в надёжном менеджере паролей. Потеря ключа лишает возможности выпускать обновления поверх установленного приложения.

## 2. Получение Base64 и SHA-256 fingerprint сертификата

```bash
# Base64 для GitHub Secret RELEASE_KEYSTORE_BASE64 (без переносов строк)
base64 -w 0 voxareader-release.keystore > release.keystore.b64

# SHA-256 fingerprint для RELEASE_CERT_SHA256
keytool -list -v -keystore voxareader-release.keystore -alias voxareader | grep "SHA256:"
```

(Из вывода возьмите hex-строку SHA-256; в CI двоеточия, пробелы и регистр автоматически нормализуются.)

## 3. Необходимые GitHub Secrets

Добавьте в `Settings → Secrets and variables → Actions → New repository secret`:

| Secret | Описание |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | Содержимое keystore в формате Base64 |
| `RELEASE_KEYSTORE_PASSWORD` | Пароль keystore (`storePassword`) |
| `RELEASE_KEY_ALIAS` | Alias ключа (`keyAlias`) |
| `RELEASE_KEY_PASSWORD` | Пароль ключа (`keyPassword`) |
| `RELEASE_CERT_SHA256` | SHA-256 fingerprint релизного сертификата |

## 4. Локальная release-сборка (опционально)

Можно передать значения через переменные окружения или `~/.gradle/gradle.properties` (не в репозиторий):

```bash
VOXA_KEYSTORE_PATH=/path/to/voxareader-release.keystore \
VOXA_KEYSTORE_PASSWORD='***' \
VOXA_KEY_ALIAS='voxareader' \
VOXA_KEY_PASSWORD='***' \
./gradlew assembleRelease
```

## 5. Проверка в CI

Workflow `.github/workflows/release.yml`:

1. Проверяет наличие всех 5 секретов (не выводя их значения).
2. Декодирует keystore во временную директорию раннера (`${{ runner.temp }}/release.keystore`, `chmod 600`).
3. Запускает `./gradlew testDebugUnitTest lintDebug assembleRelease --stacktrace`.
4. Проверяет подпись `app/build/outputs/apk/release/app-release.apk` через `apksigner verify --verbose --print-certs` и сверяет SHA-256 fingerprint сертификата с `RELEASE_CERT_SHA256`.
5. Публикует `VoxaReader-${TAG}.apk` и контрольную сумму `VoxaReader-${TAG}.apk.sha256`.
6. Всегда (`if: always()`) удаляет временный keystore.

## 6. Одноразовый переход с debug-подписи (`v0.4.0`)

Предыдущие релизы до `v0.4.0` включительно подписывались стандартным Android debug-ключом. Android не позволяет обновить debug-подписанное приложение релизной подписью напрямую:

1. В старой версии откройте `Настройки → Экспорт JSON` и сохраните бэкап библиотеки, позиций, закладок и словаря произношения.
2. Удалите старую версию приложения.
3. Установите новый релизный `VoxaReader-v*.apk`.
4. Откройте `Настройки → Импорт JSON` и восстановите сохранённый бэкап.
5. Все последующие релизы, подписанные тем же постоянным сертификатом, будут устанавливаться поверх без потери данных.
