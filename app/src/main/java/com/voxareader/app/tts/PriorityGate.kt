package com.voxareader.app.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

enum class SynthesisPriority {
    HIGH,
    LOW,
}

/**
 * Single-permit cooperative lock where HIGH-priority waiters (active playback,
 * explicit release) are always served before LOW-priority background prefetch waiters.
 */
class PriorityGate {
    private val lock = Any()
    private var busy = false
    private val highQueue = ArrayDeque<CompletableDeferred<Unit>>()
    private val lowQueue = ArrayDeque<CompletableDeferred<Unit>>()

    suspend fun <T> withPermit(priority: SynthesisPriority, block: suspend () -> T): T {
        acquire(priority)
        try {
            return block()
        } finally {
            release()
        }
    }

    private suspend fun acquire(priority: SynthesisPriority) {
        val waiter: CompletableDeferred<Unit> = synchronized(lock) {
            if (!busy) {
                busy = true
                return
            }
            CompletableDeferred<Unit>().also { d ->
                if (priority == SynthesisPriority.HIGH) {
                    highQueue.addLast(d)
                } else {
                    lowQueue.addLast(d)
                }
            }
        }
        try {
            waiter.await()
        } catch (e: CancellationException) {
            val transferPermit = synchronized(lock) {
                val removed = highQueue.remove(waiter) || lowQueue.remove(waiter)
                if (removed) {
                    waiter.cancel()
                    false
                } else {
                    waiter.isCompleted && !waiter.isCancelled
                }
            }
            if (transferPermit) {
                release()
            }
            throw e
        }
    }

    private fun release() {
        synchronized(lock) {
            while (true) {
                val next = if (highQueue.isNotEmpty()) {
                    highQueue.removeFirst()
                } else if (lowQueue.isNotEmpty()) {
                    lowQueue.removeFirst()
                } else {
                    busy = false
                    return
                }
                if (next.complete(Unit)) return
            }
        }
    }
}
