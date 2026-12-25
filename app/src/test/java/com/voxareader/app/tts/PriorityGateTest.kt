package com.voxareader.app.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

@OptIn(ExperimentalCoroutinesApi::class)
class PriorityGateTest {

    @Test
    fun highPriorityPreemptsLowPriorityWaiters() = runTest {
        val gate = PriorityGate()
        val holderEntered = CompletableDeferred<Unit>()
        val releaseHolder = CompletableDeferred<Unit>()
        val order = Collections.synchronizedList(mutableListOf<String>())

        val holder = launch {
            gate.withPermit(SynthesisPriority.HIGH) {
                holderEntered.complete(Unit)
                releaseHolder.await()
            }
        }
        runCurrent()
        holderEntered.await()

        val low1 = launch {
            gate.withPermit(SynthesisPriority.LOW) { order.add("low1") }
        }
        val low2 = launch {
            gate.withPermit(SynthesisPriority.LOW) { order.add("low2") }
        }
        val high1 = launch {
            gate.withPermit(SynthesisPriority.HIGH) { order.add("high1") }
        }

        // Ensure all three jobs deterministically enqueue behind the holder
        runCurrent()
        releaseHolder.complete(Unit)

        holder.join()
        high1.join()
        low1.join()
        low2.join()

        assertEquals(listOf("high1", "low1", "low2"), order)
    }

    @Test
    fun cancelledWaiterDoesNotLeakPermit() = runTest {
        val gate = PriorityGate()
        val holderEntered = CompletableDeferred<Unit>()
        val releaseHolder = CompletableDeferred<Unit>()

        val holder = launch {
            gate.withPermit(SynthesisPriority.HIGH) {
                holderEntered.complete(Unit)
                releaseHolder.await()
            }
        }
        runCurrent()
        holderEntered.await()

        val cancelled = launch {
            gate.withPermit(SynthesisPriority.LOW) {
                // Should never run
            }
        }
        runCurrent()
        cancelled.cancel()
        cancelled.join()

        val next = async {
            gate.withPermit(SynthesisPriority.HIGH) { "ok" }
        }
        runCurrent()
        releaseHolder.complete(Unit)
        holder.join()

        assertEquals("ok", next.await())
    }

    @Test
    fun promotesWaitingLowRequestToHighPriority() = runTest {
        val gate = PriorityGate()
        val holderEntered = CompletableDeferred<Unit>()
        val releaseHolder = CompletableDeferred<Unit>()
        val order = Collections.synchronizedList(mutableListOf<String>())
        val promotedToken = PriorityToken(SynthesisPriority.LOW)

        val holder = launch {
            gate.withPermit(SynthesisPriority.HIGH) {
                holderEntered.complete(Unit)
                releaseHolder.await()
            }
        }
        runCurrent()
        holderEntered.await()

        val lowStaysLow = launch {
            gate.withPermit(SynthesisPriority.LOW) { order.add("lowStaysLow") }
        }
        val lowPromoted = launch {
            gate.withPermit(promotedToken) { order.add("lowPromoted") }
        }
        runCurrent()

        assertTrue(promotedToken.promoteTo(SynthesisPriority.HIGH))
        val laterHigh = launch {
            gate.withPermit(SynthesisPriority.HIGH) { order.add("laterHigh") }
        }
        runCurrent()

        releaseHolder.complete(Unit)
        holder.join()
        lowStaysLow.join()
        lowPromoted.join()
        laterHigh.join()

        assertEquals(listOf("lowPromoted", "laterHigh", "lowStaysLow"), order)
    }

    @Test
    fun preventsLowPriorityStarvationUnderContinuousHighBurst() = runTest {
        val gate = PriorityGate(maxConsecutiveHigh = 2)
        val holderEntered = CompletableDeferred<Unit>()
        val releaseHolder = CompletableDeferred<Unit>()
        val order = Collections.synchronizedList(mutableListOf<String>())

        val holder = launch {
            gate.withPermit(SynthesisPriority.HIGH) {
                holderEntered.complete(Unit)
                releaseHolder.await()
            }
        }
        runCurrent()
        holderEntered.await()

        val low = launch {
            gate.withPermit(SynthesisPriority.LOW) { order.add("low") }
        }
        val h1 = launch {
            gate.withPermit(SynthesisPriority.HIGH) { order.add("h1") }
        }
        val h2 = launch {
            gate.withPermit(SynthesisPriority.HIGH) { order.add("h2") }
        }
        val h3 = launch {
            gate.withPermit(SynthesisPriority.HIGH) { order.add("h3") }
        }
        runCurrent()

        releaseHolder.complete(Unit)
        holder.join()
        low.join()
        h1.join()
        h2.join()
        h3.join()

        assertEquals(listOf("h1", "h2", "low", "h3"), order)
    }

    @Test
    fun highPriorityTokenCannotBeDowngradedToLow() {
        val token = PriorityToken(SynthesisPriority.HIGH)
        assertFalse(token.promoteTo(SynthesisPriority.LOW))
        assertEquals(SynthesisPriority.HIGH, token.priority)
        assertFalse(token.promoteTo(SynthesisPriority.HIGH))
        assertEquals(SynthesisPriority.HIGH, token.priority)
    }
}
