package com.voxareader.app.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

sealed class ModelDownloadState {
    data object NotInstalled : ModelDownloadState()
    data class Downloading(
        val percent: Int,
        val bytesDownloaded: Long,
        val totalBytes: Long,
    ) : ModelDownloadState()
    data class Extracting(val filesDone: Int) : ModelDownloadState()
    data class Ready(val sizeBytes: Long) : ModelDownloadState()
    data class Error(val message: String) : ModelDownloadState()
}

class SupertonicModelManager(
    val modelDir: File,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
) {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        if (throwable !is CancellationException) {
            _state.value = ModelDownloadState.Error(throwable.message ?: "Ошибка загрузки модели")
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private var downloadJob: Job? = null
    @Volatile
    private var activeCall: okhttp3.Call? = null

    private val _state = MutableStateFlow<ModelDownloadState>(initialState())
    val state: StateFlow<ModelDownloadState> = _state.asStateFlow()

    private fun initialState(): ModelDownloadState {
        return if (isModelReady()) {
            ModelDownloadState.Ready(dirSizeBytes(modelDir))
        } else {
            ModelDownloadState.NotInstalled
        }
    }

    fun isModelReady(): Boolean = REQUIRED_FILES.all { name ->
        val f = File(modelDir, name)
        f.exists() && f.isFile && f.length() > 0L
    }

    fun refreshState() {
        if (downloadJob?.isActive == true) return
        _state.value = initialState()
    }

    fun startDownload() {
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            val parent = modelDir.parentFile ?: modelDir
            parent.mkdirs()
            val minRequiredBytes = 300L * 1024L * 1024L
            if (parent.usableSpace in 1 until minRequiredBytes) {
                _state.value = ModelDownloadState.Error(
                    "Недостаточно свободного места (нужно минимум ~300 МБ для загрузки и распаковки модели)",
                )
                return@launch
            }
            val archiveFile = File(parent, "supertonic-3.tar.bz2.tmp")
            val stagingDir = File(parent, "supertonic-3-staging")
            try {
                _state.value = ModelDownloadState.Downloading(0, 0L, EXPECTED_ARCHIVE_BYTES)
                val actualSha256 = downloadArchive(MODEL_URL, archiveFile) { downloaded, total ->
                    val effectiveTotal = if (total > 0L) total else EXPECTED_ARCHIVE_BYTES
                    val pct = ((downloaded * 100L) / effectiveTotal).toInt().coerceIn(0, 100)
                    _state.value = ModelDownloadState.Downloading(pct, downloaded, effectiveTotal)
                }
                if (!actualSha256.equals(EXPECTED_ARCHIVE_SHA256, ignoreCase = true)) {
                    throw IOException("Контрольная сумма архива модели не совпала — повторите загрузку")
                }

                if (stagingDir.exists()) stagingDir.deleteRecursively()
                stagingDir.mkdirs()

                _state.value = ModelDownloadState.Extracting(0)
                FileInputStream(archiveFile).use { fis ->
                    extractTarBz2(fis, stagingDir) { filesDone ->
                        _state.value = ModelDownloadState.Extracting(filesDone)
                    }
                }

                // Verify all 7 required files exist in stagingDir
                val missing = REQUIRED_FILES.filter { !File(stagingDir, it).let { f -> f.exists() && f.length() > 0L } }
                if (missing.isNotEmpty()) {
                    throw IOException("Архив модели неполный, отсутствуют: ${missing.joinToString()}")
                }

                // Swap stagingDir -> modelDir
                if (modelDir.exists()) modelDir.deleteRecursively()
                if (!stagingDir.renameTo(modelDir)) {
                    stagingDir.copyRecursively(modelDir, overwrite = true)
                    stagingDir.deleteRecursively()
                }
                archiveFile.delete()
                _state.value = ModelDownloadState.Ready(dirSizeBytes(modelDir))
            } catch (e: CancellationException) {
                archiveFile.delete()
                stagingDir.deleteRecursively()
                _state.value = initialState()
                throw e
            } catch (e: Throwable) {
                archiveFile.delete()
                stagingDir.deleteRecursively()
                _state.value = ModelDownloadState.Error(e.message ?: "Ошибка загрузки модели")
            }
        }
    }

    fun cancelDownload() {
        activeCall?.cancel()
        activeCall = null
        downloadJob?.cancel()
        downloadJob = null
    }

    fun deleteModel(onBeforeDelete: () -> Unit = {}) {
        cancelDownload()
        onBeforeDelete()
        if (modelDir.exists()) {
            modelDir.deleteRecursively()
        }
        _state.value = ModelDownloadState.NotInstalled
    }

    private suspend fun downloadArchive(
        url: String,
        target: File,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).build()
        val call = httpClient.newCall(request)
        activeCall = call
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Ошибка скачивания: HTTP ${response.code}")
                }
                val body = response.body ?: throw IOException("Пустой ответ при загрузке модели")
                val total = body.contentLength()
                var downloaded = 0L
                var lastReport = 0L
                val buf = ByteArray(64 * 1024)
                body.byteStream().use { input ->
                    FileOutputStream(target).use { output ->
                        while (isActive) {
                            val read = input.read(buf)
                            if (read == -1) break
                            digest.update(buf, 0, read)
                            output.write(buf, 0, read)
                            downloaded += read
                            if (downloaded - lastReport >= 256 * 1024 || downloaded == total) {
                                lastReport = downloaded
                                onProgress(downloaded, total)
                            }
                        }
                        if (!isActive) throw CancellationException("Загрузка отменена")
                        output.flush()
                    }
                }
                onProgress(downloaded, total)
                digest.digest().joinToString("") { "%02x".format(it) }
            }
        } catch (e: IOException) {
            if (!isActive || call.isCanceled()) {
                throw CancellationException("Загрузка отменена", e)
            }
            throw e
        } finally {
            activeCall = null
        }
    }

    companion object {
        const val MODEL_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2"
        const val EXPECTED_ARCHIVE_BYTES = 128_774_318L
        const val EXPECTED_ARCHIVE_SHA256 = "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427"

        val REQUIRED_FILES = listOf(
            "duration_predictor.int8.onnx",
            "text_encoder.int8.onnx",
            "vector_estimator.int8.onnx",
            "vocoder.int8.onnx",
            "tts.json",
            "unicode_indexer.bin",
            "voice.bin",
        )

        fun sha256Hex(inputStream: InputStream): String {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = inputStream.read(buf)
                if (read == -1) break
                digest.update(buf, 0, read)
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun verifySha256(file: File, expectedHex: String): Boolean {
            if (!file.exists() || !file.isFile) return false
            val actual = FileInputStream(file).use { sha256Hex(it) }
            return actual.equals(expectedHex.trim(), ignoreCase = true)
        }

        /**
         * Safely extracts a .tar.bz2 stream into targetDir, stripping a single top-level directory
         * and rejecting any path traversal entries (ZipSlip protection).
         */
        fun extractTarBz2(
            inputStream: InputStream,
            targetDir: File,
            onFileExtracted: (Int) -> Unit = {},
        ): Int {
            targetDir.mkdirs()
            val canonicalTarget = targetDir.canonicalFile
            var filesDone = 0
            BZip2CompressorInputStream(BufferedInputStream(inputStream)).use { bzIn ->
                TarArchiveInputStream(bzIn).use { tarIn ->
                    var entry = tarIn.nextEntry
                    while (entry != null) {
                        val rawName = entry.name.replace('\\', '/').trimStart('/')
                        if (rawName.isNotEmpty() && !entry.isDirectory) {
                            // Check path traversal on raw entry name first
                            val segments = rawName.split('/')
                            if (segments.any { it == ".." }) {
                                throw SecurityException("Небезопасный путь в архиве: ${entry.name}")
                            }
                            // Strip top-level archive folder if present
                            val relativePath = if (segments.size > 1) {
                                segments.drop(1).joinToString("/")
                            } else {
                                rawName
                            }
                            val outFile = File(canonicalTarget, relativePath).canonicalFile
                            if (!outFile.path.startsWith(canonicalTarget.path + File.separator)) {
                                throw SecurityException("ZipSlip заблокирован: ${entry.name}")
                            }
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                tarIn.copyTo(fos)
                            }
                            filesDone++
                            onFileExtracted(filesDone)
                        }
                        entry = tarIn.nextEntry
                    }
                }
            }
            return filesDone
        }

        private fun dirSizeBytes(dir: File): Long {
            if (!dir.exists()) return 0L
            return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
    }
}
