package com.voxareader.app.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure-Kotlin state holder for playback UI state with explicit transition methods.
 */
class PlaybackStateStore(
    private val backingFlow: MutableStateFlow<PlaybackUiState> = MutableStateFlow(PlaybackUiState()),
) {
    val state: StateFlow<PlaybackUiState> = backingFlow.asStateFlow()

    fun snapshot(): PlaybackUiState = backingFlow.value

    fun setLoadingParagraph(
        documentId: Long,
        documentTitle: String,
        chapterIndex: Int,
        paragraphIndex: Int,
        totalParagraphs: Int,
    ) {
        update {
            it.copy(
                documentId = documentId,
                documentTitle = documentTitle,
                chapterIndex = chapterIndex,
                paragraphIndex = paragraphIndex,
                totalParagraphs = totalParagraphs,
                isLoading = true,
                bufferedAheadCount = 0,
                bufferTargetCount = 0,
                isBufferingAhead = false,
                errorMessage = null,
            )
        }
    }

    fun setParagraphReady(
        isPlaying: Boolean,
        engineBadge: String,
        activeEngine: com.voxareader.app.data.prefs.TtsEngineChoice? = null,
        activeVoiceLabel: String = "",
        isFallbackEngine: Boolean = false,
    ) {
        update {
            it.copy(
                isLoading = false,
                isPlaying = isPlaying,
                engineBadge = engineBadge,
                activeEngine = activeEngine ?: it.activeEngine,
                activeVoiceLabel = activeVoiceLabel.ifBlank { it.activeVoiceLabel },
                isFallbackEngine = isFallbackEngine,
                bufferedAheadCount = 0,
                errorMessage = null,
            )
        }
    }

    fun setPlaying(isPlaying: Boolean) {
        update { it.copy(isPlaying = isPlaying) }
    }

    fun setParagraphTransition(
        documentId: Long,
        documentTitle: String,
        chapterIndex: Int,
        paragraphIndex: Int,
        totalParagraphs: Int,
        engineBadge: String?,
        bufferedAheadCount: Int,
        activeEngine: com.voxareader.app.data.prefs.TtsEngineChoice? = null,
        activeVoiceLabel: String = "",
        isFallbackEngine: Boolean = false,
    ) {
        update {
            it.copy(
                documentId = documentId,
                documentTitle = documentTitle,
                chapterIndex = chapterIndex,
                paragraphIndex = paragraphIndex,
                totalParagraphs = totalParagraphs,
                isLoading = false,
                engineBadge = engineBadge ?: it.engineBadge,
                activeEngine = activeEngine ?: it.activeEngine,
                activeVoiceLabel = activeVoiceLabel.ifBlank { it.activeVoiceLabel },
                isFallbackEngine = isFallbackEngine,
                bufferedAheadCount = bufferedAheadCount,
                errorMessage = null,
            )
        }
    }

    fun setBuffering(isBufferingAhead: Boolean) {
        update { it.copy(isBufferingAhead = isBufferingAhead) }
    }

    fun setBufferTarget(bufferTargetCount: Int) {
        update { it.copy(bufferTargetCount = bufferTargetCount) }
    }

    fun setBufferedAhead(bufferedAheadCount: Int) {
        update { it.copy(bufferedAheadCount = bufferedAheadCount) }
    }

    fun clearBufferCounts() {
        update {
            it.copy(
                bufferedAheadCount = 0,
                bufferTargetCount = 0,
                isBufferingAhead = false,
            )
        }
    }

    fun setResetWaiting(isLoading: Boolean = false) {
        update {
            it.copy(
                isPlaying = false,
                isLoading = isLoading,
                bufferedAheadCount = 0,
                bufferTargetCount = 0,
                isBufferingAhead = false,
                errorMessage = null,
            )
        }
    }

    fun setWaitingForNextItem() {
        update { it.copy(isLoading = true) }
    }

    fun setError(message: String) {
        update {
            it.copy(
                isPlaying = false,
                isLoading = false,
                errorMessage = message,
            )
        }
    }

    fun setSpeed(speed: Float) {
        update { it.copy(speed = speed) }
    }

    fun setSleepTimer(option: SleepTimerOption, secondsRemaining: Long?) {
        update { it.copy(sleepTimerOption = option, sleepSecondsRemaining = secondsRemaining) }
    }

    fun setEndedAndClearSleepTimer() {
        update {
            it.copy(
                isPlaying = false,
                isLoading = false,
                sleepTimerOption = SleepTimerOption.OFF,
                sleepSecondsRemaining = null,
            )
        }
    }

    fun resetToStopped(speed: Float) {
        backingFlow.value = PlaybackUiState(speed = speed)
    }

    private fun update(transform: (PlaybackUiState) -> PlaybackUiState) {
        backingFlow.value = transform(backingFlow.value)
    }
}
