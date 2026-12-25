package com.voxareader.app.playback

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.StateFlow

class PlaybackController(private val context: Context) {

    val state: StateFlow<PlaybackUiState> = PlaybackService.playbackState

    fun playDocument(documentId: Long, paragraphIndex: Int) {
        val intent = Intent(context, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_PLAY_DOCUMENT
            putExtra(PlaybackService.EXTRA_DOCUMENT_ID, documentId)
            putExtra(PlaybackService.EXTRA_PARAGRAPH_INDEX, paragraphIndex)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun togglePlayPause(fallbackDocumentId: Long? = null, fallbackParagraphIndex: Int = 0) {
        val current = state.value
        if (current.documentId == null && fallbackDocumentId != null) {
            playDocument(fallbackDocumentId, fallbackParagraphIndex)
            return
        }
        sendAction(PlaybackService.ACTION_TOGGLE_PLAY)
    }

    fun pause() {
        sendAction(PlaybackService.ACTION_PAUSE)
    }

    fun nextParagraph() {
        sendAction(PlaybackService.ACTION_NEXT)
    }

    fun previousParagraph() {
        sendAction(PlaybackService.ACTION_PREV)
    }

    fun setSpeed(speed: Float) {
        val intent = Intent(context, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_SET_SPEED
            putExtra(PlaybackService.EXTRA_SPEED, speed)
        }
        context.startService(intent)
    }

    fun setSleepTimer(option: SleepTimerOption) {
        val intent = Intent(context, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_SET_SLEEP_TIMER
            putExtra(PlaybackService.EXTRA_SLEEP_TIMER_OPTION, option.name)
        }
        context.startService(intent)
    }

    fun refreshQueue(restartCurrent: Boolean) {
        if (state.value.documentId == null) return
        val intent = Intent(context, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_REFRESH_QUEUE
            putExtra(PlaybackService.EXTRA_RESTART_CURRENT, restartCurrent)
        }
        context.startService(intent)
    }

    fun stopIfDocument(documentId: Long) {
        if (state.value.documentId != documentId) return
        val intent = Intent(context, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_STOP_IF_DOCUMENT
            putExtra(PlaybackService.EXTRA_DOCUMENT_ID, documentId)
        }
        context.startService(intent)
    }

    fun stop() {
        sendAction(PlaybackService.ACTION_STOP)
    }

    private fun sendAction(action: String) {
        val intent = Intent(context, PlaybackService::class.java).apply {
            this.action = action
        }
        context.startService(intent)
    }
}
