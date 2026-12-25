package com.voxareader.app.tts

import com.voxareader.app.data.prefs.TtsEngineChoice
import java.io.File
import java.security.MessageDigest

class AudioCacheManager(
    private val cacheRootDir: File,
    private val maxSizeBytes: Long = DEFAULT_MAX_CACHE_BYTES,
) {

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
        if (file.exists() && file.length() > 64L) {
            runCatching { file.setLastModified(System.currentTimeMillis()) }
            return file
        }
        return null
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
            if (!f.isFile || !f.name.startsWith(prefix) || f.name.endsWith(".tmp") || f.length() <= 64L) {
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
        runCatching { best.setLastModified(System.currentTimeMillis()) }
        return best to engine
    }

    /**
     * Removes older cached files for the same `(paragraphIndex, engine, voiceKey)` whose
     * prepared-text hash differs (including legacy 3-part filenames without a text hash).
     */
    fun removeStaleVariants(
        docId: Long,
        paragraphIndex: Int,
        engine: TtsEngineChoice,
        voiceKey: String,
        keepFile: File,
    ) {
        val dir = docDir(docId, create = false)
        if (!dir.exists()) return
        val basePrefix = "${paragraphIndex}_${engineTag(engine)}_${shortHash(voiceKey)}"
        val stale = dir.listFiles { f ->
            f.isFile &&
                f.name != keepFile.name &&
                !f.name.endsWith(".tmp") &&
                (f.name.startsWith("${basePrefix}_") || f.name.startsWith("${basePrefix}."))
        }.orEmpty()
        for (file in stale) {
            runCatching { file.delete() }
        }
    }

    /**
     * Enforces an LRU total cache size cap, preferring to evict files from documents other than
     * [protectedDocId]. Returns the set of document IDs that lost at least one cached file.
     */
    fun evictIfNeeded(protectedDocId: Long? = null): Set<Long> {
        if (!cacheRootDir.exists() || maxSizeBytes <= 0L) return emptySet()

        data class CachedEntry(val file: File, val docId: Long?, val size: Long, val lastModified: Long)

        val entries = cacheRootDir.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".tmp") }
            .map { file ->
                val parent = file.parentFile
                val docId = if (parent?.parentFile == cacheRootDir) parent.name.toLongOrNull() else null
                CachedEntry(file, docId, file.length(), file.lastModified())
            }
            .toList()

        var totalBytes = entries.sumOf { it.size }
        if (totalBytes <= maxSizeBytes) return emptySet()

        val targetBytes = (maxSizeBytes * 85L) / 100L
        val evictedDocIds = mutableSetOf<Long>()

        val otherEntries = entries
            .filter { it.docId != protectedDocId }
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
                protectedSorted.dropLast(MIN_PROTECTED_FILES_TO_KEEP)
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

        // Remove any empty document directories created by eviction
        cacheRootDir.listFiles { f -> f.isDirectory }.orEmpty().forEach { dir ->
            if (dir.listFiles().isNullOrEmpty()) {
                dir.delete()
            }
        }

        return evictedDocIds
    }

    fun countCachedParagraphs(docId: Long): Int {
        val dir = docDir(docId, create = false)
        if (!dir.exists()) return 0
        return dir.listFiles { f ->
            f.isFile && !f.name.endsWith(".tmp") && f.length() > 64L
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

    fun deleteDocumentCache(docId: Long) {
        val dir = docDir(docId, create = false)
        if (dir.exists()) dir.deleteRecursively()
    }

    fun clearAll() {
        cacheRootDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    private fun engineTag(engine: TtsEngineChoice): String = when (engine) {
        TtsEngineChoice.EDGE -> "edge"
        TtsEngineChoice.GOOGLE_CLOUD -> "google"
        TtsEngineChoice.SUPERTONIC_OFFLINE -> "supertonic"
        TtsEngineChoice.SYSTEM_ANDROID -> "sys"
    }

    internal fun shortHash(value: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(value.toByteArray(Charsets.UTF_8))
        return bytes.take(4).joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val DEFAULT_MAX_CACHE_BYTES: Long = 512L * 1024L * 1024L
        private const val MIN_PROTECTED_FILES_TO_KEEP: Int = 20
    }
}
