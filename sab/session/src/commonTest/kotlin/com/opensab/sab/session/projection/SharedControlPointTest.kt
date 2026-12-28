package com.opensab.sab.session.projection

import com.opensab.sab.protocol.projection.CommandId
import com.opensab.sab.session.ble.BleConnectionState
import com.opensab.sab.session.ble.GattId
import com.opensab.sab.session.ble.GattIds
import com.opensab.sab.session.ble.GattTransport
import com.opensab.sab.session.ble.WriteLimits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SharedControlPointTest {
    internal class FakeControlPoint : GattTransport {
        override val negotiatedMtu = 247
        override var writeLimits: WriteLimits? = null
        override val connectionState = MutableStateFlow<BleConnectionState>(
            BleConnectionState.Connected(negotiatedMtu)
        )
        val writes = mutableListOf<Int>()
        val masks = mutableListOf<Int>()
        val replies = Channel<ByteArray>(Channel.UNLIMITED)
        private var armed = false

        override fun observeNotifications(
            serviceUuid: GattId,
            characteristicUuid: GattId,
            onSubscriptionArmed: (suspend () -> Unit)?
        ) = flow {
            assertEquals(GattIds.SERVICE_DATA_COMM, serviceUuid)
            assertEquals(GattIds.CHAR_DATA_COMM_CONTROL_POINT, characteristicUuid)
            armed = true
            onSubscriptionArmed?.invoke()
            for (reply in replies) emit(reply)
        }

        override suspend fun writeCharacteristic(
            serviceUuid: GattId,
            characteristicUuid: GattId,
            payload: ByteArray,
            withResponse: Boolean
        ): Result<ByteArray> {
            assertTrue(armed)
            assertFalse(withResponse)
            assertEquals(GattIds.SERVICE_DATA_COMM, serviceUuid)
            assertEquals(GattIds.CHAR_DATA_COMM_CONTROL_POINT, characteristicUuid)
            writes.add(payload[1].toInt() and 0xff)
            if (payload.first().toInt() == CommandId.ACTIVE_INDICATORS_CONTROL.value) {
                masks.add(payload[3].toInt() and 0xff)
            }
            return Result.success(payload)
        }

        override suspend fun readCharacteristic(serviceUuid: GattId, characteristicUuid: GattId) =
            error("Unexpected read")
        override suspend fun requestMtu(mtu: Int) = error("Unexpected MTU request")
        override suspend fun disconnect() = Unit
    }

    private suspend fun DefaultControlPointGateway.request(transport: GattTransport, id: Int) =
        dispatch(transport, CommandId.REQUEST_SAB_MODE, id, byteArrayOf(10, id.toByte()))

    @Test
    fun onlyAMatchingReceiptReleasesTheNextWriter() = runTest {
        val link = FakeControlPoint()
        val gateway = DefaultControlPointGateway()
        gateway.start(link, backgroundScope)
        val first = async { gateway.request(link, 255) }
        val next = async { gateway.request(link, 1) }
        runCurrent()
        link.replies.send(byteArrayOf(10, 1, 1))
        link.replies.send(byteArrayOf(1, -1, 1))
        runCurrent()
        assertEquals(listOf(255), link.writes)
        assertFalse(first.isCompleted)
        link.replies.send(byteArrayOf(10, -1, 1))
        assertEquals(255, first.await().requestId)
        runCurrent()
        assertEquals(listOf(255, 1), link.writes)
        link.replies.send(byteArrayOf(10, 1, 1))
        assertEquals(1, next.await().requestId)
        gateway.stop()
    }

    @Test
    fun queuedFrameUsesTheLimitAtDispatchAndAFailureReleasesTheWriter() = runTest {
        val link = FakeControlPoint().apply { writeLimits = WriteLimits(512, 2) }
        val gateway = DefaultControlPointGateway()
        gateway.start(link, backgroundScope)
        val first = async { gateway.request(link, 1) }
        val queued = async { assertFailsWith<IllegalArgumentException> { gateway.request(link, 2) } }
        runCurrent()
        assertFalse(queued.isCompleted)
        link.writeLimits = WriteLimits(512, 1)
        link.replies.send(byteArrayOf(10, 1, 1))
        assertEquals(1, first.await().requestId)
        queued.await()
        assertEquals(listOf(1), link.writes)
        link.writeLimits = WriteLimits(512, 2)
        val next = async { gateway.request(link, 3) }
        runCurrent()
        link.replies.send(byteArrayOf(10, 3, 1))
        assertEquals(3, next.await().requestId)
        assertEquals(listOf(1, 3), link.writes)
        gateway.stop()
    }

    @Test
    fun endOfNotificationsCancelsTheReceiptAndPendingLeaseEvenWithALiveTransport() = runTest {
        val link = FakeControlPoint()
        val gateway = DefaultControlPointGateway()
        gateway.start(link, backgroundScope)
        val pending = async { gateway.request(link, 1) }
        runCurrent()
        val lease = async { gateway.acquireExclusive("old") }
        runCurrent()
        assertFalse(lease.isCompleted)
        link.replies.close()
        runCurrent()
        assertTrue(link.connectionState.value is BleConnectionState.Connected)
        assertTrue(pending.isCancelled)
        assertTrue(lease.isCancelled)
        assertFailsWith<IllegalStateException> { gateway.request(link, 2) }
        assertEquals(listOf(1), link.writes)
        gateway.start(FakeControlPoint(), backgroundScope)
        assertTrue(gateway.releaseExclusive(gateway.acquireExclusive("replacement")))
        gateway.stop()
    }

    @Test
    fun aStoppedLinkCannotCompleteTheNextAttemptWithAReusedId() = runTest {
        val gateway = DefaultControlPointGateway()
        val old = FakeControlPoint()
        gateway.start(old, backgroundScope)
        val pending = async { gateway.request(old, 3) }
        runCurrent()
        gateway.stop()
        val fresh = FakeControlPoint()
        gateway.start(fresh, backgroundScope)
        old.replies.send(byteArrayOf(10, 3, 1))
        val timeout = assertFailsWith<ProjectionTimeoutException> { gateway.request(fresh, 3) }
        assertTrue(pending.isCancelled)
        assertEquals("Watchdog expired waiting for Receipt on command 0x0A (requestId=3)", timeout.message)
        gateway.stop()
    }

    @Test
    fun onlyTheSubscribedLinkCanSendAndAnExclusiveLeaseBlocksNormalWriters() = runTest {
        val link = FakeControlPoint()
        val other = FakeControlPoint()
        val gateway = DefaultControlPointGateway()
        gateway.start(link, backgroundScope)
        assertFailsWith<CancellationException> { gateway.request(other, 1) }
        assertTrue(other.writes.isEmpty())
        val lease = gateway.acquireExclusive("test")
        assertFailsWith<ControlPointExclusiveHoldException> { gateway.request(link, 2) }
        assertTrue(link.writes.isEmpty())
        assertTrue(gateway.releaseExclusive(lease))
        assertFalse(gateway.releaseExclusive(lease))
        gateway.stop()
    }
}
