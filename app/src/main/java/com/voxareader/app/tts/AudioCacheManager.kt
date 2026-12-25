package com.voxareader.app.tts

import com.voxareader.app.data.prefs.TtsEngineChoice
import java.io.File
import java.security.MessageDigest

class AudioCacheManager(
    private val cacheRootDir: File,
    private val maxSizeBytes: Long = DEFAULT_MAX_CACHE_BYTES,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val cacheLock = Any()

    init {
        cacheRootDir.mkdirs()
    }

    fun docDir(docId: Long, create: Boolean = false): File =
        File(cacheRootDir, docId.toString()).apply {
            if (create) mkdirs()
        }

    fun targetFile(
        docId: Long,
        paragraphIndex: Int,
        engine: TtsEngineChoice,
        voiceKey: String,
        preparedText: String,
        extension: String,
    ): File {
        val voiceHash = shortHash(voiceKey)
        val textHash = shortHash(preparedText)
        return File(docDir(docId, create = false), "${paragraphIndex}_${engineTag(engine)}_${voiceHash}_${textHash}.$extension")
    }

    fun findExact(
        docId: Long,
        paragraphIndex: Int,
        engine: TtsEngineChoice,
        voiceKey: String,
        preparedText: String,
        extension: String,
    ): File? {
        val file = targetFile(docId, paragraphIndex, engine, voiceKey, preparedText, extension)
        if (file.exists() && file.length() > MIN_AUDIO_BYTES) {
            runCatching { file.setLastModified(clockMs()) }
            return file
        }
        return null
    }

    /**
     * Validates that a cached audio file exists, has non-trivial size, and (for `.wav`) has a valid
     * RIFF/WAVE header with a sane sample rate.
     */
    fun isValidAudioFile(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() <= MIN_AUDIO_BYTES) return false
        if (file.extension.equals("wav", ignoreCase = true)) {
            return WavWriter.readWavSampleRate(file) != null
        }
        return true
    }

    /**
     * Deletes a corrupted or unusable cached file safely under [cacheLock].
     */
    fun invalidateFile(file: File): Boolean = synchronized(cacheLock) {
        if (file.exists() && file.isFile) {
            val deleted = file.delete()
            val parent = file.parentFile
            if (parent != null && parent != cacheRootDir && parent.isDirectory && parent.listFiles().isNullOrEmpty()) {
                parent.delete()
            }
            deleted
        } else {
            false
        }
    }

    /**
     * Finds any cached audio for the paragraph (preferring higher-quality cloud voices).
     * Used when offline so already-downloaded articles play at best quality.
     * When [preparedText] is provided, only files matching its pronunciation-rule text hash are returned.
     */
    fun findAnyForParagraph(
        docId: Long,
        paragraphIndex: Int,
        preparedText: String? = null,
    ): Pair<File, TtsEngineChoice>? {
        val dir = docDir(docId, create = false)
        if (!dir.exists()) return null
        val prefix = "${paragraphIndex}_"
        val expectedTextHash = preparedText?.let { shortHash(it) }
        val candidates = dir.listFiles { f ->
            if (!f.isFile || !f.name.startsWith(prefix) || f.name.endsWith(".tmp") || f.length() <= MIN_AUDIO_BYTES) {
                return@listFiles false
            }
            if (expectedTextHash != null) {
                val parts = f.nameWithoutExtension.split('_')
                parts.size >= 4 && parts[3] == expectedTextHash
            } else {
                true
            }
        }.orEmpty()
        if (candidates.isEmpty()) return null

        val priority = listOf("google", "edge", "supertonic", "sys")
        val best = candidates.minByOrNull { file ->
            val tag = file.name.removePrefix(prefix).substringBefore('_')
            val idx = priority.indexOf(tag)
            if (idx == -1) priority.size else idx
        } ?: return null

        val engine = when (best.name.removePrefix(prefix).substringBefore('_')) {
            "google" -> TtsEngineChoice.GOOGLE_CLOUD
            "edge" -> TtsEngineChoice.EDGE
            "supertonic" -> TtsEngineChoice.SUPERTONIC_OFFLINE
            else -> TtsEngineChoice.SYSTEM_ANDROID
        }
        runCatching { best.setLastModified(clockMs()) }
        return best to engine
    }

    /**
     * Removes older cached files for the same `(paragraphIndex, engine, voiceKey)` whose
     * prepared-text hash differs (including legacy 8-char voice hashes and 3-part filenames).
     */
    fun removeStaleVariants(
        docId: Long,
        paragraphIndex: Int,
        engine: TtsEngineChoice,
        voiceKey: String,
        keepFile: File,
    ) = synchronized(cacheLock) {
        val dir = docDir(docId, create = false)
        if (!dir.exists()) return@synchronized
        val currentBase = "${paragraphIndex}_${engineTag(engine)}_${shortHash(voiceKey)}"
        val legacyBase = "${paragraphIndex}_${engineTag(engine)}_${legacyShortHash(voiceKey)}"
        val stale = dir.listFiles { f ->
            f.isFile &&
                f.name != keepFile.name &&
                !f.name.endsWith(".tmp") &&
                (
                    f.name.startsWith("${currentBase}_") ||
                        f.name.startsWith("$currentBase.") ||
                        f.name.startsWith("${legacyBase}_") ||
                        f.name.startsWith("$legacyBase.")
                    )
        }.orEmpty()
        for (file in stale) {
            file.delete()
        }
    }

    /**
     * Enforces an LRU **soft cap** ([maxSizeBytes], evicting down to 85% hysteresis target)
     * and removes orphaned `.tmp` files older than [ORPHAN_TEMP_MAX_AGE_MS].
     *
     * Soft-cap contract:
     * - Files in [protectedFiles] are never deleted.
     * - Non-protected documents are evicted oldest-first before touching [protectedDocId].
     * - If total size still exceeds [maxSizeBytes], oldest files of [protectedDocId] are evicted
     *   while preserving its newest [MIN_PROTECTED_FILES_TO_KEEP] files plus [protectedFiles].
     * - If the protected active window alone exceeds [maxSizeBytes], total cache size temporarily
     *   stays above [maxSizeBytes] rather than deleting audio needed for active playback.
     *
     * Returns the set of document IDs that lost at least one cached file.
     */
    fun evictIfNeeded(
        protectedDocId: Long? = null,
        protectedFiles: Set<File> = emptySet(),
    ): Set<Long> = synchronized(cacheLock) {
        if (!cacheRootDir.exists() || maxSizeBytes <= 0L) return@synchronized emptySet()

        val now = clockMs()
        val protectedPaths = protectedFiles.mapTo(mutableSetOf()) { canonicalOrAbsolutePath(it) }

        data class CachedEntry(val file: File, val docId: Long?, val size: Long, val lastModified: Long, val pathKey: String)

        val entries = mutableListOf<CachedEntry>()
        for (file in cacheRootDir.walkTopDown()) {
            if (!file.isFile) continue
            if (file.name.endsWith(".tmp")) {
                if (now - file.lastModified() > ORPHAN_TEMP_MAX_AGE_MS) {
                    file.delete()
                }
                continue
            }
            val parent = file.parentFile
            val docId = if (parent?.parentFile == cacheRootDir) parent.name.toLongOrNull() else null
            entries.add(CachedEntry(file, docId, file.length(), file.lastModified(), canonicalOrAbsolutePath(file)))
        }

        var totalBytes = entries.sumOf { it.size }
        if (totalBytes <= maxSizeBytes) {
            pruneEmptyDocDirs()
            return@synchronized emptySet()
        }

        val targetBytes = (maxSizeBytes * 85L) / 100L
        val evictedDocIds = mutableSetOf<Long>()

        val otherEntries = entries
            .filter { it.docId != protectedDocId && it.pathKey !in protectedPaths }
            .sortedBy { it.lastModified }

        for (entry in otherEntries) {
            if (totalBytes <= targetBytes) break
            if (entry.file.delete()) {
                totalBytes -= entry.size
                entry.docId?.let { evictedDocIds.add(it) }
            }
        }

        if (totalBytes > maxSizeBytes && protectedDocId != null) {
            val protectedSorted = entries
                .filter { it.docId == protectedDocId }
                .sortedBy { it.lastModified }
            val evictableProtected = if (protectedSorted.size > MIN_PROTECTED_FILES_TO_KEEP) {
                protectedSorted
                    .dropLast(MIN_PROTECTED_FILES_TO_KEEP)
                    .filter { it.pathKey !in protectedPaths }
            } else {
                emptyList()
            }
            for (entry in evictableProtected) {
                if (totalBytes <= targetBytes) break
                if (entry.file.delete()) {
                    totalBytes -= entry.size
                    evictedDocIds.add(protectedDocId)
                }
            }
        }

        pruneEmptyDocDirs()
        evictedDocIds
    }

    private fun pruneEmptyDocDirs() {
        cacheRootDir.listFiles { f -> f.isDirectory }.orEmpty().forEach { dir ->
            if (dir.listFiles().isNullOrEmpty()) {
                dir.delete()
            }
        }
    }

    fun countCachedParagraphs(docId: Long): Int {
        val dir = docDir(docId, create = false)
        if (!dir.exists()) return 0
        return dir.listFiles { f ->
            f.isFile && !f.name.endsWith(".tmp") && f.length() > MIN_AUDIO_BYTES
        }.orEmpty()
            .mapNotNull { it.name.substringBefore('_').toIntOrNull() }
            .distinct()
            .size
    }

    fun totalSizeBytes(): Long {
        if (!cacheRootDir.exists()) return 0L
        return cacheRootDir.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    fun deleteDocumentCache(docId: Long) = synchronized(cacheLock) {
        val dir = docDir(docId, create = false)
        if (dir.exists()) dir.deleteRecursively()
    }

    fun clearAll() = synchronized(cacheLock) {
        cacheRootDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    private fun engineTag(engine: TtsEngineChoice): String = when (engine) {
        TtsEngineChoice.EDGE -> "edge"
        TtsEngineChoice.GOOGLE_CLOUD -> "google"
        TtsEngineChoice.SUPERTONIC_OFFLINE -> "supertonic"
        TtsEngineChoice.SYSTEM_ANDROID -> "sys"
    }

    private fun canonicalOrAbsolutePath(file: File): String = try {
        file.canonicalPath
    } catch (_: Exception) {
        file.absolutePath
    }

    internal fun shortHash(value: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(value.toByteArray(Charsets.UTF_8))
        return bytes.take(8).joinToString("") { "%02x".format(it) }
    }

    internal fun legacyShortHash(value: String): String = shortHash(value).take(8)

    companion object {
        /**
         * Soft total cache cap (512 MB). Eviction targets 85% hysteresis while protecting the active
         * document's newest [MIN_PROTECTED_FILES_TO_KEEP] files and any explicitly protected files.
         */
        const val DEFAULT_MAX_CACHE_BYTES: Long = 512L * 1024L * 1024L
        const val MIN_PROTECTED_FILES_TO_KEEP: Int = 20
        const val ORPHAN_TEMP_MAX_AGE_MS: Long = 5L * 60L * 1000L
        private const val MIN_AUDIO_BYTES: Long = 64L
    }
}
