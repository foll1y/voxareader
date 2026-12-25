# VoxaReader — Baseline Audit Report

- **Repository:** `https://github.com/foll1y/voxareader`
- **Audited branch / commit:** `main` @ `4b41991`
- **Baseline verification:**
  - `./gradlew testDebugUnitTest --no-daemon`: **PASS** (70/70 tests, UP-TO-DATE)
  - `./gradlew lint --no-daemon`: **PASS** (0 errors)
  - `app/libs/sherpa-onnx-2.0.4.aar`: intact (`58117176` bytes, SHA-256 `1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc`)
  - GitHub Actions Secrets (`gh secret list -R foll1y/voxareader`): `[]` (none configured)
  - Local toolchain: `keytool` available, `apksigner` at `/opt/android-sdk/build-tools/35.0.0/apksigner`
  - Existing `app/src/androidTest/`: none

---

## Summary of Findings

### P0 — Critical

1. **`AtomicFileWriter` — Confirmed**
   - **Location:** `app/src/main/java/com/voxareader/app/util/AtomicFileWriter.kt:18-38`
   - **Findings:**
     - Deletes `targetFile` (`targetFile.delete()`) before `tempFile.renameTo(targetFile)`, violating atomicity and risking data loss on failure/crash.
     - Uses a fixed sibling temp filename (`${targetFile.name}.tmp`), so concurrent writers collide and corrupt each other's temp files.
     - Does not call `fd.sync()` before replacing the target file.
     - `copyTo` fallback overwrites without backup/restore.
     - `WavWriter.writePcm16MonoWav` writes directly with `FileOutputStream` instead of using `AtomicFileWriter`.
   - **Evaluation of `androidx.core.util.AtomicFile`:** Not directly compatible with `File`-based APIs required by `TextToSpeech.synthesizeToFile(..., File)` and `WavWriter.StreamingWavFileWriter` (`RandomAccessFile`). Remediation will use a `File`-based atomic writer with unique UUID temp files, `fd.sync()`, striped per-target `ReentrantLock`, `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`, and safe backup-and-restore fallback.

2. **`TtsOrchestrator` & `PriorityGate` (+ Cancellation Swallowing) — Confirmed**
   - **Locations:**
     - `app/src/main/java/com/voxareader/app/tts/TtsOrchestrator.kt:96-140, 210`
     - `app/src/main/java/com/voxareader/app/tts/PriorityGate.kt:66-70`
     - `app/src/main/java/com/voxareader/app/tts/SupertonicOfflineTtsEngine.kt:76`
     - `app/src/main/java/com/voxareader/app/tts/EdgeTtsEngine.kt:40`
     - `app/src/main/java/com/voxareader/app/tts/GoogleCloudTtsEngine.kt:48`
     - `app/src/main/java/com/voxareader/app/tts/AndroidSystemTtsEngine.kt:52`
   - **Findings:**
     - Deduplicating a `HIGH` request onto an existing `LOW` in-flight task does not promote the existing task's priority in `PriorityGate`.
     - `startedFlag.set(true)` is set before `SupertonicOfflineTtsEngine` acquires the `PriorityGate` permit, preventing cancellation of queued tasks.
     - `entry.task.start()` runs outside `try/finally`, risking waiter-count leaks; no explicit lifecycle state machine (`Created`, `WaitingForPermit`, `Running`, `Completed`, `Cancelled`, `Failed`); no per-document generation guard against stale results on book switch.
     - `PriorityGate` has no anti-starvation bound when `HIGH` requests arrive continuously while `LOW` waiters are queued.
     - **Additional critical defect discovered:** All 4 TTS engines wrap suspending work in Kotlin `runCatching`, which catches `CancellationException` into `Result.failure`. When a coroutine is cancelled during synthesis, `TtsOrchestrator` treats cancellation as an engine failure and falls back to the next TTS engine.

3. **Input Size Limits & Bounded Streaming — Confirmed**
   - **Locations:**
     - `app/src/main/java/com/voxareader/app/parser/TxtParser.kt:19` (`inputStream.readBytes()`)
     - `app/src/main/java/com/voxareader/app/parser/WebArticleImporter.kt:51` (`response.body?.string()`)
     - `app/src/main/java/com/voxareader/app/tts/GoogleCloudTtsEngine.kt:73` (`response.body?.string()`)
     - `app/src/main/java/com/voxareader/app/ui/settings/SettingsViewModel.kt:252, 271` (full JSON `String`/`ByteArray` backup export and `input.readBytes()`)
     - `app/src/main/java/com/voxareader/app/ui/webview/WebViewPageExtractor.kt:18-22` (unbounded `outerHTML` and `innerText`)
     - `app/src/main/java/com/voxareader/app/ui/webview/WebViewExtractorScreen.kt:129` (unbounded `window.getSelection()`)
     - `app/src/main/java/com/voxareader/app/parser/EpubParser.kt` & `Fb2Parser.kt` (already have bounded readers, but duplicated locally instead of centralized)
   - **Note:** `TxtParser.kt:21-24` also creates multiple full-text copies via `.replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n+"))`.

4. **Release Signing — Confirmed**
   - **Locations:**
     - `.github/workflows/release.yml:37-42`
     - `app/build.gradle.kts:26-34`
   - **Findings:**
     - `release.yml` runs `testDebugUnitTest assembleDebug` and copies `app-debug.apk` to `VoxaReader-${TAG}.apk`.
     - No `release` `signingConfig` exists in `app/build.gradle.kts`.
     - No `apksigner` verification or certificate SHA-256 fingerprint validation exists in CI.
     - Required GitHub Secrets are not yet configured in the repository (`[]`).

### P1 — High Priority

5. **`BackupManager` — Confirmed**
   - **Locations:** `app/src/main/java/com/voxareader/app/data/backup/BackupManager.kt:181-288`, `Entities.kt`, `VoxaDatabase.kt`
   - **Findings:**
     - Matching documents by `sourceUrl` alone merges distinct selections/versions sharing the same URL.
     - Matching by `(title, sourceType, totalParagraphs)` merges distinct documents with the same title and paragraph count.
     - Import is non-transactional; an error mid-import leaves partially inserted documents/bookmarks/rules.
     - No persistent `contentFingerprint` column exists in Room schema v1.
     - Imported pronunciation rules are not validated against regex safety rules.

6. **`SecureApiKeyStore` — Confirmed**
   - **Locations:** `app/src/main/java/com/voxareader/app/data/prefs/SecureApiKeyStore.kt:27-68`, `SettingsRepository.kt:136-152`
   - **Findings:**
     - `write()` silently falls back to `FORMAT_PLAIN` whenever Android Keystore encryption fails.
     - `read()` silently returns `""` on Keystore decryption errors, making it impossible to distinguish missing key from Keystore failure.
     - `ensureLegacyKeyMigrated()` can write legacy keys without encryption or remove legacy DataStore keys without confirming encrypted storage succeeded.
     - `CrashLogManager.kt` writes uncaught stack traces without secret redaction.

7. **`TextPreprocessor` & Regex Safety — Confirmed**
   - **Locations:** `app/src/main/java/com/voxareader/app/parser/TextPreprocessor.kt:7-22`, `PronunciationViewModel.kt:46-55`, `PronunciationDialogs.kt:49`
   - **Findings:**
     - Custom regex rules run on `java.util.regex` with no pattern length cap, replacement length cap, output length cap, or step limit (ReDoS risk).
     - `PronunciationViewModel` evaluates `TextPreprocessor.applyRules` on the default `Main` dispatcher via `viewModelScope`.
     - `PronunciationDialogs` only checks `Regex(pattern)` syntax without checking ReDoS hazards or length caps.

8. **`EdgeTtsEngine` WebSocket Reliability — Confirmed**
   - **Location:** `app/src/main/java/com/voxareader/app/tts/EdgeTtsEngine.kt:100-210`
   - **Findings:**
     - No total timeout waiting for `Path:turn.end` if the server stalls.
     - Return values of `webSocket.send()` are ignored.
     - `onClosing()` is not overridden.
     - `onFailure()` does not explicitly cancel the socket.
     - In-memory `ByteArrayOutputStream` is unbounded.
     - `runCatching` swallows `CancellationException`.

9. **WebView Security — Confirmed (Logging Audit Clean)**
   - **Location:** `app/src/main/java/com/voxareader/app/ui/webview/WebViewExtractorScreen.kt:75-83, 219-266`
   - **Findings:**
     - `CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)` enables third-party cookies by default.
     - `shouldOverrideUrlLoading` unconditionally returns `false`, permitting `file://`, `content://`, `javascript:`, `intent://`, etc.
     - `allowFileAccess`, `allowContentAccess`, `javaScriptCanOpenWindowsAutomatically`, `setSupportMultipleWindows`, `mixedContentMode`, `safeBrowsingEnabled`, and `setGeolocationEnabled` are not hardened.
     - No user action exists to clear cookies, `WebStorage`, cache, or history.
     - `onDispose` only calls `stopLoading()` and `destroy()` without clearing views/clients/history.
   - **Already safe / unconfirmed:**
     - No `android.util.Log` or `println` calls exist in `app/src/main/` that log page content or credentials.
     - `WebViewPageExtractor.kt` already avoids falling back to raw `outerHTML` in `extractFromPlainText`.

### P2 — Additional Improvements

10. **Native Dependency Verification (`sherpa-onnx-2.0.4.aar`) — Confirmed**
    - **Location:** `app/build.gradle.kts:65-81`
    - Checks only `length() < 10_000_000L`, deletes target before rename, no SHA-256 verification.

11. **`AudioCacheManager` — Confirmed**
    - **Location:** `app/src/main/java/com/voxareader/app/tts/AudioCacheManager.kt:123-181, 217-221`
    - Uses 32-bit `shortHash` (4 bytes / 8 hex chars).
    - `evictIfNeeded`, `deleteDocumentCache`, `clearAll`, and `removeStaleVariants` lack synchronization against concurrent operations.
    - Soft-cap behavior (when `protectedDocId` keeps up to 20 newest files) is undocumented.
    - No orphaned `.tmp` cleanup or audio header validation/invalidation helper.

12. **`PlaybackService` Monolith — Confirmed**
    - **Location:** `app/src/main/java/com/voxareader/app/playback/PlaybackService.kt` (1028 lines)
    - Mixes Media3/notification/FGS handling with state transitions, queue bookkeeping, prefetch coordination, and audio cache management.
    - Lacks a pure-JVM testable playback session controller and corrupt-audio recovery.

---

## Items Verified as Already Fixed / Not Present

- **`EpubParser.kt` & `Fb2Parser.kt` bounded reading:** Already implemented in `v0.3.2` (temp-file `ZipFile` for EPUB, bounded reads & Jsoup XML parser for FB2). Will consolidate to shared `InputSizeLimits` / `BoundedInputReader`.
- **`GoogleCloudTtsEngine.kt` API key header:** Already sends `X-Goog-Api-Key` header instead of URL query param.
- **`WebViewPageExtractor.kt` raw HTML fallback:** Already strips HTML / uses `innerText` and never passes raw HTML to `extractFromPlainText`.
- **Android Auto Backup exclusion for API key:** `backup_rules.xml` and `data_extraction_rules.xml` exclude `noBackupFilesDir`; API key moved out of DataStore in `v0.3.2` (though silent plaintext fallback and legacy migration race remain P1 issues above).
