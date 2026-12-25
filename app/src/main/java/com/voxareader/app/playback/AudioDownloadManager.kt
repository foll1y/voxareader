package com.voxareader.app.playback

import com.voxareader.app.data.db.DocumentDao
import com.voxareader.app.tts.AudioCacheManager
import com.voxareader.app.tts.SynthesisPriority
import com.voxareader.app.tts.TtsOrchestrator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AudioDownloadState(
    val isDownloading: Boolean = false,
    val documentId: Long? = null,
    val done: Int = 0,
    val total: Int = 0,
    val message: String? = null,
)

class AudioDownloadManager(
    private val documentDao: DocumentDao,
    private val cacheManager: AudioCacheManager,
    private val ttsOrchestrator: TtsOrchestrator,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private val _state = MutableStateFlow(AudioDownloadState())
    val state: StateFlow<AudioDownloadState> = _state.asStateFlow()

    fun downloadRange(documentId: Long, chapterIndex: Int? = null) {
        if (job?.isActive == true) return
        job = scope.launch {
            val doc = documentDao.getDocument(documentId) ?: return@launch
            val allParagraphs = documentDao.getParagraphs(documentId)
            val targets = if (chapterIndex != null) {
                allParagraphs.filter { it.chapterIndex == chapterIndex }
            } else {
                allParagraphs
            }
            if (targets.isEmpty()) return@launch

            _state.value = AudioDownloadState(
                isDownloading = true,
                documentId = documentId,
                done = 0,
                total = targets.size,
                message = null,
            )

            var failures = 0
            try {
                targets.forEachIndexed { idx, p ->
                    val res = ttsOrchestrator.getOrSynthesize(
                        docId = doc.id,
                        paragraphIndex = p.paragraphIndex,
                        rawText = p.text,
                        language = doc.language,
                        priority = SynthesisPriority.LOW,
                    )
                    if (res.isFailure) failures++
                    val step = idx + 1
                    if (res.getOrNull()?.fromCache == false || step % 5 == 0 || step == targets.size) {
                        val cachedCount = cacheManager.countCachedParagraphs(doc.id)
                        documentDao.updateAudioCachedCount(doc.id, cachedCount)
                    }
                    _state.value = AudioDownloadState(
                        isDownloading = true,
                        documentId = documentId,
                        done = step,
                        total = targets.size,
                    )
                    if (res.getOrNull()?.fromCache == false && step < targets.size) {
                        delay(80L)
                    }
                }
                val summary = if (failures == 0) {
                    "Сохранено в кэш: ${targets.size} абз."
                } else {
                    "Сохранено ${targets.size - failures}/${targets.size} (ошибок: $failures)"
                }
                _state.value = AudioDownloadState(
                    isDownloading = false,
                    documentId = documentId,
                    done = targets.size,
                    total = targets.size,
                    message = summary,
                )
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    val cachedCount = cacheManager.countCachedParagraphs(doc.id)
                    documentDao.updateAudioCachedCount(doc.id, cachedCount)
                }
                _state.value = AudioDownloadState(
                    isDownloading = false,
                    documentId = documentId,
                    message = "Загрузка отменена",
                )
                throw e
            }
        }
    }

    fun cancelIfDocument(documentId: Long) {
        if (_state.value.documentId == documentId) {
            cancel()
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = null)
    }
}
