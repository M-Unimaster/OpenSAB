package com.opensab.sab.session.ble

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class SharedQueueTest {
    @Test
    fun cancellationSkipsAQueuedOperationAndLeavesTheRemainingOrderIntact() = runTest {
        val queue = SerializedGattQueue()
        val release = CompletableDeferred<Unit>()
        val order = mutableListOf<Int>()
        val first = async { queue.execute { order.add(1); release.await() } }
        val drop = async { queue.execute { order.add(2) } }
        val last = async { queue.execute { order.add(3) } }
        runCurrent()
        assertEquals(listOf(1), order)
        drop.cancel()
        release.complete(Unit)
        first.await()
        last.await()
        assertEquals(listOf(1, 3), order)
    }

    @Test
    fun watchdogReleasesWriterForNextOperation() = runTest {
        val queue = SerializedGattQueue(1.seconds)
        val timeout = assertFailsWith<BleTimeoutException> {
            queue.execute<Unit>("read") { awaitCancellation() }
        }
        assertEquals("read", timeout.operation)
        assertEquals(7, queue.execute { 7 })
    }
}
