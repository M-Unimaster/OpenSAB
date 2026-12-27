package com.opensab.sab.session.projection

import com.opensab.sab.protocol.projection.CommandId
import com.opensab.sab.session.ble.BleConnectionState
import com.opensab.sab.session.ble.GattId
import com.opensab.sab.session.ble.GattIds
import com.opensab.sab.session.ble.GattTransport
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
