package com.voxareader.app.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

enum class SynthesisPriority {
    HIGH,
    LOW,
}

enum class SynthesisTaskState {
    Created,
    WaitingForPermit,
    Running,
    Completed,
    Cancelled,
    Failed,
}

/**
 * Mutable priority token shared by deduplicated callers of an in-flight synthesis task.
 * Supports monotonic promotion (`LOW -> HIGH`) and never downgrades `HIGH -> LOW`.
 */
class PriorityToken(initialPriority: SynthesisPriority = SynthesisPriority.HIGH) {
    private val tokenLock = Any()

    @Volatile
    var priority: SynthesisPriority = initialPriority
        private set

    private var onPromote: (() -> Unit)? = null

    fun promoteTo(newPriority: SynthesisPriority): Boolean {
        val callback: (() -> Unit)?
        synchronized(tokenLock) {
            if (newPriority != SynthesisPriority.HIGH || priority == SynthesisPriority.HIGH) {
                return false
            }
            priority = SynthesisPriority.HIGH
            callback = onPromote
        }
        callback?.invoke()
        return true
    }

    internal fun attachPromoter(promoter: (() -> Unit)?): SynthesisPriority {
        synchronized(tokenLock) {
            onPromote = promoter
            return priority
        }
    }
}

/**
 * Single-permit cooperative lock where HIGH-priority waiters are served ahead of LOW-priority
 * background prefetch waiters, while supporting in-queue `LOW -> HIGH` promotion and bounded
 * anti-starvation fairness for LOW waiters.
 */
class PriorityGate(
    private val maxConsecutiveHigh: Int = DEFAULT_MAX_CONSECUTIVE_HIGH,
) {
    init {
        require(maxConsecutiveHigh >= 1) { "maxConsecutiveHigh must be >= 1" }
    }

    private class Waiter(
        val deferred: CompletableDeferred<Unit>,
        var priority: SynthesisPriority,
    )

    private val lock = Any()
    private var busy = false
    private var consecutiveHighGrants = 0
    private val highQueue = ArrayDeque<Waiter>()
    private val lowQueue = ArrayDeque<Waiter>()

    suspend fun <T> withPermit(priority: SynthesisPriority, block: suspend () -> T): T =
        withPermit(PriorityToken(priority), block = block)

    suspend fun <T> withPermit(
        priorityToken: PriorityToken,
        onWaiting: () -> Unit = {},
        onAcquired: () -> Unit = {},
        block: suspend () -> T,
    ): T {
        acquire(priorityToken, onWaiting)
        try {
            onAcquired()
            return block()
        } finally {
            release()
        }
    }

    private suspend fun acquire(
        priorityToken: PriorityToken,
        onWaiting: () -> Unit,
    ) {
        val waiter: Waiter = synchronized(lock) {
            if (!busy) {
                busy = true
                if (priorityToken.priority == SynthesisPriority.HIGH && lowQueue.isNotEmpty()) {
                    consecutiveHighGrants++
                } else {
                    consecutiveHighGrants = 0
                }
                return
            }
            Waiter(
                deferred = CompletableDeferred(),
                priority = priorityToken.priority,
            ).also { w ->
                if (w.priority == SynthesisPriority.HIGH) {
                    highQueue.addLast(w)
                } else {
                    lowQueue.addLast(w)
                }
            }
        }

        val currentPriority = priorityToken.attachPromoter { promoteWaiter(waiter) }
        if (currentPriority == SynthesisPriority.HIGH) {
            promoteWaiter(waiter)
        }
        onWaiting()

        try {
            waiter.deferred.await()
        } catch (e: CancellationException) {
            priorityToken.attachPromoter(null)
            val transferPermit = synchronized(lock) {
                val removed = highQueue.remove(waiter) || lowQueue.remove(waiter)
                if (removed) {
                    waiter.deferred.cancel()
                    false
                } else {
                    waiter.deferred.isCompleted && !waiter.deferred.isCancelled
                }
            }
            if (transferPermit) {
                release()
            }
            throw e
        } finally {
            priorityToken.attachPromoter(null)
        }
    }

    private fun promoteWaiter(waiter: Waiter) {
        synchronized(lock) {
            if (lowQueue.remove(waiter)) {
                waiter.priority = SynthesisPriority.HIGH
                highQueue.addLast(waiter)
            }
        }
    }

    private fun release() {
        synchronized(lock) {
            while (true) {
                val serveLowForFairness =
                    lowQueue.isNotEmpty() &&
                        highQueue.isNotEmpty() &&
                        consecutiveHighGrants >= maxConsecutiveHigh

                val next: Waiter
                val servedHigh: Boolean
                val hadLowWaiting = lowQueue.isNotEmpty()

                when {
                    serveLowForFairness -> {
                        next = lowQueue.removeFirst()
                        servedHigh = false
                    }
                    highQueue.isNotEmpty() -> {
                        next = highQueue.removeFirst()
                        servedHigh = true
                    }
                    lowQueue.isNotEmpty() -> {
                        next = lowQueue.removeFirst()
                        servedHigh = false
                    }
                    else -> {
                        busy = false
                        consecutiveHighGrants = 0
                        return
                    }
                }

                if (next.deferred.complete(Unit)) {
                    consecutiveHighGrants = if (servedHigh && hadLowWaiting) {
                        consecutiveHighGrants + 1
                    } else {
                        0
                    }
                    return
                }
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_CONSECUTIVE_HIGH = 8
    }
}
