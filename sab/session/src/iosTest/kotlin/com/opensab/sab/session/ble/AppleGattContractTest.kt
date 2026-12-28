package com.opensab.sab.session.ble

import com.opensab.sab.protocol.ble.SabGattIds
import com.opensab.sab.protocol.projection.ProjectionFrame
import com.opensab.sab.session.SessionPeerId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppleGattContractTest {
    private val service = SabGattIds.SERVICE_DATA_COMM.platformId()
    private val command = SabGattIds.CHAR_DATA_COMM_COMMAND.platformId()

    private class FakeLink : AppleGattContract() {
        override var writeLimits = WriteLimits(512, 244)
        override val connectionState = MutableStateFlow<BleConnectionState>(BleConnectionState.Connected(negotiatedMtu))
        val writes = mutableListOf<Boolean>()

        override suspend fun writePayload(
            serviceUuid: GattId, characteristicUuid: GattId, payload: ByteArray, withResponse: Boolean
        ): Result<ByteArray> {
            assertEquals(SabGattIds.SERVICE_DATA_COMM, serviceUuid)
            assertEquals(SabGattIds.CHAR_DATA_COMM_CONTROL_POINT, characteristicUuid)
            writes += withResponse
            return Result.success(payload.copyOf())
        }

        override suspend fun readCharacteristic(serviceUuid: GattId, characteristicUuid: GattId) =
            error("Unexpected read")

        override fun observeNotifications(
            serviceUuid: GattId, characteristicUuid: GattId, onSubscriptionArmed: (suspend () -> Unit)?
        ) = emptyFlow<ByteArray>()

        override suspend fun disconnect() = Unit
    }

    @Test
    fun nativeLimitsAreCheckedBeforeDispatchAndReadForEveryWrite() = runTest {
        val link = FakeLink()
        assertFalse(link.supportsMtuRequest)
        assertTrue(link.requestMtu().isFailure)
        assertTrue(link.writeCharacteristic(service, command, byteArrayOf()).isFailure)
        assertTrue(link.writeCharacteristic(service, command, ByteArray(513)).isFailure)
        assertTrue(link.writeCharacteristic(service, command, ByteArray(245), false).isFailure)
        assertTrue(link.writes.isEmpty())
        assertTrue(link.writeCharacteristic(service, command, ByteArray(512)).isSuccess)
        assertTrue(link.writeCharacteristic(service, command, ByteArray(244), false).isSuccess)
        link.writeLimits = WriteLimits(0, 1)
        assertTrue(link.writeCharacteristic(service, command, byteArrayOf(1)).isFailure)
        assertTrue(link.writeCharacteristic(service, command, byteArrayOf(1), false).isSuccess)
        assertEquals(listOf(true, false, false), link.writes)
    }

    @Test
    fun disconnectedOrCancelledWriterNeverDispatches() = runTest {
        val link = FakeLink()
        var rejected = false
        launch {
            cancel()
            assertFailsWith<CancellationException> {
                link.writeCharacteristic(service, command, byteArrayOf(1))
            }
            rejected = true
        }.join()
        assertTrue(rejected)
        link.connectionState.value = BleConnectionState.Disconnected
        assertTrue(link.writeCharacteristic(service, command, byteArrayOf(1)).isFailure)
        assertTrue(link.writes.isEmpty())
    }

    @Test
    fun commonControlPointFrameReachesTheFakeUnchanged() = runTest {
        val frame = ProjectionFrame.RequestSabMode(requestId = 5).encode()
        val written = FakeLink().writeCharacteristic(service, command, frame).getOrThrow()
        assertContentEquals(byteArrayOf(0x0A, 5), written)
    }

    @Test
    fun selectionIsCancellableWithoutManufacturingAnAndroidBond() = runTest {
        val selected = SessionPeerId("synthetic-selection")
        val preparation = object : LinkPreparation {
            override suspend fun prepareSelection(peer: String): Result<Unit> {
                assertEquals(selected.rawPeerId, peer)
                throw CancellationException()
            }
        }
        assertFailsWith<CancellationException> { preparation.prepare(selected) }
    }
}
