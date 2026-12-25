package com.voxareader.app.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
}
