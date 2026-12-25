package com.voxareader.app.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Collections

class PriorityGateTest {

    @Test
    fun highPriorityPreemptsLowPriorityWaiters() = runTest {
        val gate = PriorityGate()
        val holderEntered = CompletableDeferred<Unit>()
        val releaseHolder = CompletableDeferred<Unit>()
        val order = Collections.synchronizedList(mutableListOf<String>())

        val holder = launch(Dispatchers.Default) {
            gate.withPermit(SynthesisPriority.HIGH) {
                holderEntered.complete(Unit)
                releaseHolder.await()
            }
        }
        holderEntered.await()

        val low1 = launch(Dispatchers.Default) {
            gate.withPermit(SynthesisPriority.LOW) { order.add("low1") }
        }
        val low2 = launch(Dispatchers.Default) {
            gate.withPermit(SynthesisPriority.LOW) { order.add("low2") }
        }
        val high1 = launch(Dispatchers.Default) {
            gate.withPermit(SynthesisPriority.HIGH) { order.add("high1") }
        }

        // Wait briefly so all three jobs queue up behind the holder
        kotlinx.coroutines.delay(50L)
        releaseHolder.complete(Unit)

        holder.join()
        high1.join()
        low1.join()
        low2.join()

        assertEquals(3, order.size)
        assertEquals("high1", order.first())
    }

    @Test
    fun cancelledWaiterDoesNotLeakPermit() = runTest {
        val gate = PriorityGate()
        val holderEntered = CompletableDeferred<Unit>()
        val releaseHolder = CompletableDeferred<Unit>()

        val holder = launch(Dispatchers.Default) {
            gate.withPermit(SynthesisPriority.HIGH) {
                holderEntered.complete(Unit)
                releaseHolder.await()
            }
        }
        holderEntered.await()

        val cancelled = launch(Dispatchers.Default) {
            gate.withPermit(SynthesisPriority.LOW) {
                // Should never run
            }
        }
        kotlinx.coroutines.delay(30L)
        cancelled.cancel()
        cancelled.join()

        val next = async(Dispatchers.Default) {
            gate.withPermit(SynthesisPriority.HIGH) { "ok" }
        }
        kotlinx.coroutines.delay(30L)
        releaseHolder.complete(Unit)
        holder.join()

        assertEquals("ok", next.await())
    }
}
