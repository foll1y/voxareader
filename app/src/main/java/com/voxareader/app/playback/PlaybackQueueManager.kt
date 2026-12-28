package com.voxareader.app.playback

import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.ParagraphEntity
import java.io.File

/**
 * Pure-Kotlin representation of a queued audio item so queue/session logic can be
 * tested on the JVM without `android.net.Uri` or Media3 dependencies.
 */
data class QueuedAudioItem(
    val mediaId: String,
    val file: File,
    val title: String,
    val artist: String,
    val albumTitle: String,
)

interface PlaybackMediaPlayer {
    val isPlaying: Boolean
    val playWhenReady: Boolean
    val isEnded: Boolean
    val mediaItemCount: Int
    val currentMediaItemIndex: Int

    fun getMediaIdAt(index: Int): String?
    fun setMediaItem(item: QueuedAudioItem)
    fun addMediaItem(item: QueuedAudioItem)
    fun removeMediaItems(fromIndex: Int, toIndex: Int)
    fun clearMediaItems()
    fun seekTo(itemIndex: Int, positionMs: Long)
    fun prepare()
    fun play()
    fun pause()
    fun stop()
    fun setSpeed(speed: Float)
    fun setVolume(volume: Float)
}

/**
 * Owns queue generation numbering, queued media ID bookkeeping, per-paragraph badges/files,
 * and timeline trimming/seeking operations.
 */
data class QueuedSourceMeta(
    val badgeLabel: String,
    val engineUsed: com.voxareader.app.data.prefs.TtsEngineChoice? = null,
    val voiceLabel: String = "",
    val isFallback: Boolean = false,
)

class PlaybackQueueManager {
    var queueGeneration: Long = 0L
        private set
    var queuedUpToIndex: Int = -1
    private val queuedBadges = mutableMapOf<Int, String>()
    private val queuedSources = mutableMapOf<Int, QueuedSourceMeta>()
    private val queuedFiles = mutableMapOf<Int, File>()

    fun resetQueue(): Long {
        queueGeneration++
        queuedBadges.clear()
        queuedSources.clear()
        queuedFiles.clear()
        queuedUpToIndex = -1
        return queueGeneration
    }

    fun nextGeneration(): Long {
        queueGeneration++
        return queueGeneration
    }

    fun badgeFor(paragraphIndex: Int): String? = queuedBadges[paragraphIndex]

    fun sourceFor(paragraphIndex: Int): QueuedSourceMeta? = queuedSources[paragraphIndex]

    fun fileFor(paragraphIndex: Int): File? = queuedFiles[paragraphIndex]

    fun markParagraphQueued(
        paragraphIndex: Int,
        badgeLabel: String,
        file: File,
        engineUsed: com.voxareader.app.data.prefs.TtsEngineChoice? = null,
        voiceLabel: String = "",
        isFallback: Boolean = false,
    ) {
        queuedBadges[paragraphIndex] = badgeLabel
        queuedSources[paragraphIndex] = QueuedSourceMeta(badgeLabel, engineUsed, voiceLabel, isFallback)
        queuedFiles[paragraphIndex] = file
        if (paragraphIndex > queuedUpToIndex) {
            queuedUpToIndex = paragraphIndex
        }
    }

    fun replaceCurrentItem(
        paragraphIndex: Int,
        badgeLabel: String,
        file: File,
        engineUsed: com.voxareader.app.data.prefs.TtsEngineChoice? = null,
        voiceLabel: String = "",
        isFallback: Boolean = false,
    ) {
        queuedBadges[paragraphIndex] = badgeLabel
        queuedSources[paragraphIndex] = QueuedSourceMeta(badgeLabel, engineUsed, voiceLabel, isFallback)
        queuedFiles[paragraphIndex] = file
        queuedUpToIndex = paragraphIndex
    }

    fun buildParagraphItem(
        doc: DocumentEntity,
        totalParagraphs: Int,
        paragraphIndex: Int,
        badgeLabel: String,
        file: File,
    ): QueuedAudioItem = QueuedAudioItem(
        mediaId = paragraphMediaId(doc.id, paragraphIndex),
        file = file,
        title = doc.title,
        artist = "Абзац ${paragraphIndex + 1} из $totalParagraphs • $badgeLabel",
        albumTitle = doc.author.ifBlank { "VoxaReader" },
    )

    fun appendParagraph(
        player: PlaybackMediaPlayer,
        doc: DocumentEntity,
        totalParagraphs: Int,
        paragraphIndex: Int,
        badgeLabel: String,
        file: File,
        pauseFile: File?,
        engineUsed: com.voxareader.app.data.prefs.TtsEngineChoice? = null,
        voiceLabel: String = "",
        isFallback: Boolean = false,
    ): Int {
        if (pauseFile != null) {
            player.addMediaItem(
                QueuedAudioItem(
                    mediaId = pauseMediaId(doc.id, paragraphIndex),
                    file = pauseFile,
                    title = doc.title,
                    artist = "",
                    albumTitle = doc.author.ifBlank { "VoxaReader" },
                ),
            )
        }
        val mediaItem = buildParagraphItem(doc, totalParagraphs, paragraphIndex, badgeLabel, file)
        val paragraphItemIndex = player.mediaItemCount
        player.addMediaItem(mediaItem)
        markParagraphQueued(paragraphIndex, badgeLabel, file, engineUsed, voiceLabel, isFallback)
        return paragraphItemIndex
    }

    fun seekIfQueued(player: PlaybackMediaPlayer, docId: Long, targetIndex: Int): Boolean {
        val queuedFile = queuedFiles[targetIndex]
        if (queuedFile == null || !queuedFile.exists() || queuedFile.length() == 0L) {
            return false
        }
        val targetMediaId = paragraphMediaId(docId, targetIndex)
        for (i in 0 until player.mediaItemCount) {
            if (player.getMediaIdAt(i) == targetMediaId) {
                player.seekTo(i, 0L)
                if (!player.isPlaying) {
                    player.play()
                }
                return true
            }
        }
        return false
    }

    fun trimPlayedItems(player: PlaybackMediaPlayer) {
        val curPos = player.currentMediaItemIndex
        if (curPos > 12) {
            player.removeMediaItems(0, curPos - 4)
        }
    }

    fun clearUpcomingQueue(player: PlaybackMediaPlayer, currentIndex: Int): Long {
        val gen = nextGeneration()
        val curPos = player.currentMediaItemIndex
        if (curPos >= 0 && curPos + 1 < player.mediaItemCount) {
            player.removeMediaItems(curPos + 1, player.mediaItemCount)
        }
        queuedBadges.keys.retainAll { it <= currentIndex }
        queuedSources.keys.retainAll { it <= currentIndex }
        queuedFiles.keys.retainAll { it <= currentIndex }
        queuedUpToIndex = currentIndex
        return gen
    }

    fun trimQueuedAfterChapter(
        player: PlaybackMediaPlayer,
        paragraphs: List<ParagraphEntity>,
        currentIndex: Int,
        chapterIdx: Int,
    ): Int {
        val curPos = player.currentMediaItemIndex
        var removeFrom = -1
        for (i in (curPos + 1).coerceAtLeast(0) until player.mediaItemCount) {
            val id = player.getMediaIdAt(i)
            val nextIdx = parseParagraphMediaId(id)?.second
                ?: id?.takeIf { it.startsWith("pause:") }?.substringAfterLast(':')?.toIntOrNull()
            if (nextIdx != null && paragraphs.getOrNull(nextIdx)?.chapterIndex != chapterIdx) {
                removeFrom = i
                break
            }
        }
        if (removeFrom >= 0) {
            player.removeMediaItems(removeFrom, player.mediaItemCount)
            var lastIdx = currentIndex
            for (i in 0 until player.mediaItemCount) {
                val p = parseParagraphMediaId(player.getMediaIdAt(i))?.second
                if (p != null && p > lastIdx) lastIdx = p
            }
            queuedBadges.keys.retainAll { it <= lastIdx }
            queuedSources.keys.retainAll { it <= lastIdx }
            queuedFiles.keys.retainAll { it <= lastIdx }
            queuedUpToIndex = lastIdx
        }
        return queuedUpToIndex
    }

    companion object {
        fun paragraphMediaId(docId: Long, paragraphIndex: Int): String = "p:$docId:$paragraphIndex"

        fun pauseMediaId(docId: Long, nextParagraphIndex: Int): String = "pause:$docId:$nextParagraphIndex"

        fun parseParagraphMediaId(mediaId: String?): Pair<Long, Int>? {
            if (mediaId == null || !mediaId.startsWith("p:")) return null
            val parts = mediaId.split(':')
            if (parts.size != 3) return null
            val docId = parts[1].toLongOrNull() ?: return null
            val paragraphIdx = parts[2].toIntOrNull() ?: return null
            if (docId < 0L || paragraphIdx < 0) return null
            return docId to paragraphIdx
        }
    }
}
