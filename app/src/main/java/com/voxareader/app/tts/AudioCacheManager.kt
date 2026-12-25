package com.voxareader.app.tts

import com.voxareader.app.data.prefs.TtsEngineChoice
import java.io.File
import java.security.MessageDigest

class AudioCacheManager(private val cacheRootDir: File) {

    init {
        cacheRootDir.mkdirs()
    }

    fun docDir(docId: Long): File = File(cacheRootDir, docId.toString()).apply { mkdirs() }

    fun targetFile(
        docId: Long,
        paragraphIndex: Int,
        engine: TtsEngineChoice,
        voiceKey: String,
        extension: String,
    ): File {
        val hash = shortHash(voiceKey)
        return File(docDir(docId), "${paragraphIndex}_${engineTag(engine)}_${hash}.$extension")
    }

    fun findExact(
        docId: Long,
        paragraphIndex: Int,
        engine: TtsEngineChoice,
        voiceKey: String,
        extension: String,
    ): File? {
        val file = targetFile(docId, paragraphIndex, engine, voiceKey, extension)
        return file.takeIf { it.exists() && it.length() > 64L }
    }

    /**
     * Finds any cached audio for the paragraph (preferring higher-quality cloud voices).
     * Used when offline so already-downloaded articles play at best quality.
     */
    fun findAnyForParagraph(docId: Long, paragraphIndex: Int): Pair<File, TtsEngineChoice>? {
        val dir = File(cacheRootDir, docId.toString())
        if (!dir.exists()) return null
        val prefix = "${paragraphIndex}_"
        val candidates = dir.listFiles { f ->
            f.isFile && f.name.startsWith(prefix) && !f.name.endsWith(".tmp") && f.length() > 64L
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
        return best to engine
    }

    fun countCachedParagraphs(docId: Long): Int {
        val dir = File(cacheRootDir, docId.toString())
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
        val dir = File(cacheRootDir, docId.toString())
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

    private fun shortHash(value: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(value.toByteArray(Charsets.UTF_8))
        return bytes.take(4).joinToString("") { "%02x".format(it) }
    }
}
