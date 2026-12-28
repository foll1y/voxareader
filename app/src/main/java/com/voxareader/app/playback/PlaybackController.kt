package com.voxareader.app.playback

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.StateFlow

class PlaybackController(private val context: Context) {

    val state: StateFlow<PlaybackUiState> = PlaybackService.playbackState

    fun playDocument(documentId: Long, paragraphIndex: Int) {
        val intent = createIntent(PlaybackService.ACTION_PLAY_DOCUMENT).apply {
            putExtra(PlaybackService.EXTRA_DOCUMENT_ID, documentId)
            putExtra(PlaybackService.EXTRA_PARAGRAPH_INDEX, paragraphIndex)
        }
        runCatching {
            ContextCompat.startForegroundService(context, intent)
        }
    }

    fun togglePlayPause(fallbackDocumentId: Long? = null, fallbackParagraphIndex: Int = 0) {
        val current = state.value
        if (current.documentId == null) {
            if (fallbackDocumentId != null) {
                playDocument(fallbackDocumentId, fallbackParagraphIndex)
            }
            return
        }
        sendAction(PlaybackService.ACTION_TOGGLE_PLAY)
    }

    fun pause() {
        if (state.value.documentId == null) return
        sendAction(PlaybackService.ACTION_PAUSE)
    }

    fun nextParagraph() {
        if (state.value.documentId == null) return
        sendAction(PlaybackService.ACTION_NEXT)
    }

    fun previousParagraph() {
        if (state.value.documentId == null) return
        sendAction(PlaybackService.ACTION_PREV)
    }

    fun setSpeed(speed: Float) {
        val intent = createIntent(PlaybackService.ACTION_SET_SPEED).apply {
            putExtra(PlaybackService.EXTRA_SPEED, speed)
        }
        startServiceSafely(intent)
    }

    fun setSleepTimer(option: SleepTimerOption) {
        if (state.value.documentId == null) return
        val intent = createIntent(PlaybackService.ACTION_SET_SLEEP_TIMER).apply {
            putExtra(PlaybackService.EXTRA_SLEEP_TIMER_OPTION, option.name)
        }
        startServiceSafely(intent)
    }

    fun refreshQueue(restartCurrent: Boolean) {
        if (state.value.documentId == null) return
        val intent = createIntent(PlaybackService.ACTION_REFRESH_QUEUE).apply {
            putExtra(PlaybackService.EXTRA_RESTART_CURRENT, restartCurrent)
        }
        startServiceSafely(intent)
    }

    fun resetTtsSession(clearDocCache: Boolean = false) {
        if (state.value.documentId == null) return
        val intent = createIntent(PlaybackService.ACTION_RESET_TTS).apply {
            putExtra(PlaybackService.EXTRA_CLEAR_DOC_CACHE, clearDocCache)
        }
        startServiceSafely(intent)
    }

    fun stopIfDocument(documentId: Long) {
        if (state.value.documentId != documentId) return
        val intent = createIntent(PlaybackService.ACTION_STOP_IF_DOCUMENT).apply {
            putExtra(PlaybackService.EXTRA_DOCUMENT_ID, documentId)
        }
        startServiceSafely(intent)
    }

    fun stop() {
        if (state.value.documentId == null) return
        sendAction(PlaybackService.ACTION_STOP)
    }

    private fun createIntent(action: String): Intent =
        Intent(context, PlaybackService::class.java).apply {
            this.action = action
            putExtra(PlaybackService.EXTRA_CALLER_TOKEN, PlaybackService.INTERNAL_CALLER_TOKEN)
        }

    private fun sendAction(action: String) {
        startServiceSafely(createIntent(action))
    }

    private fun startServiceSafely(intent: Intent) {
        runCatching {
            context.startService(intent)
        }
    }
}
