package com.opensab.sab.session.assignment

import com.opensab.sab.session.ble.BleConnectionState
import com.opensab.sab.session.ble.GattId
import com.opensab.sab.session.ble.GattIds
import com.opensab.sab.session.ble.GattTransport
import com.opensab.sab.session.ble.WriteLimits
import com.opensab.sab.session.vehicle.ClusterDisplay
import com.opensab.sab.session.vehicle.DefaultVehicleInfoReader
import com.opensab.sab.session.vehicle.VehicleProfile
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AssignmentPolicyTest {
    private enum class Subscription { ARMED, FAIL, STALL, CLOSED }

    private class Link(
        val subscription: Subscription = Subscription.ARMED,
        override val writeLimits: WriteLimits? = null,
        val reply: (ByteArray) -> ByteArray? = { byteArrayOf(it[0], it[1], it[2], 1) }
    ) : GattTransport {
        override val negotiatedMtu = 247
        override val connectionState = MutableStateFlow<BleConnectionState>(BleConnectionState.Connected(negotiatedMtu))
        override suspend fun requestMtu(mtu: Int) = Result.success(mtu)
        override suspend fun disconnect() = Unit

        val identity = mutableMapOf(
            GattIds.CHAR_SERIES_CODE to byteArrayOf(0x36, 0x05),
            GattIds.CHAR_DISPLAY_CAPABILITY to byteArrayOf(7),
            GattIds.CHAR_SWITCH_TYPE to byteArrayOf(0),
            GattIds.CHAR_VEHICLE_TYPE to byteArrayOf(1),
            GattIds.CHAR_CATEGORY_ID to byteArrayOf(1),
            GattIds.CHAR_DESTINATION_ID to byteArrayOf(1),
            GattIds.CHAR_DFU_FIRMWARE_VERSION to byteArrayOf(10, 1)
        )
        override suspend fun readCharacteristic(serviceUuid: GattId, characteristicUuid: GattId): Result<ByteArray> =
            identity[characteristicUuid]?.let { Result.success(it) } ?: Result.failure(IllegalStateException("Absent"))

        val writes = mutableListOf<ByteArray>()
        val inbox = Channel<ByteArray>(Channel.UNLIMITED)
        override suspend fun writeCharacteristic(
            serviceUuid: GattId, characteristicUuid: GattId, payload: ByteArray, withResponse: Boolean
        ): Result<ByteArray> {
            check(serviceUuid == GattIds.SERVICE_ASSIGNMENT && characteristicUuid == GattIds.CHAR_ASSIGNMENT_CONTROL)
            check(!withResponse)
            writes.add(payload)
            if (payload.size >= 3) reply(payload)?.let { inbox.send(it) }
            return Result.success(payload)
        }

        override fun observeNotifications(
            serviceUuid: GattId, characteristicUuid: GattId, onSubscriptionArmed: (suspend () -> Unit)?
        ): Flow<ByteArray> = flow {
            check(serviceUuid == GattIds.SERVICE_ASSIGNMENT && characteristicUuid == GattIds.CHAR_ASSIGNMENT_CONTROL)
            if (subscription == Subscription.FAIL) error("Unavailable")
            if (subscription == Subscription.STALL) awaitCancellation()
            onSubscriptionArmed?.invoke()
            if (subscription != Subscription.CLOSED) for (value in inbox) emit(value)
        }
    }

    @Test
    fun strictFailsBeforeWritingIfObservationCannotBeEstablished() = runTest {
        for (state in listOf(Subscription.FAIL, Subscription.STALL, Subscription.CLOSED)) {
            val link = Link(state)
            assertTrue(DefaultAssignmentManager.strict().executeAssignment(link, backgroundScope).isFailure)
            assertTrue(link.writes.isEmpty())
        }
    }

    @Test
    fun insufficientWriteLimitFailsBeforeStartingTheBatch() = runTest {
        val link = Link(writeLimits = WriteLimits(withResponse = 512, withoutResponse = 1))
        assertTrue(DefaultAssignmentManager.strict().executeAssignment(link, backgroundScope).isFailure)
        assertTrue(link.writes.isEmpty())
    }

    @Test
    fun androidDefaultStillCompletesABlindBatch() = runTest {
        val link = Link(Subscription.FAIL)
        val report = DefaultAssignmentManager().executeAssignment(link, backgroundScope).getOrThrow()
        assertFalse(report.isClean)
        assertEquals(27, report.timedOut.size)
        assertEquals(28, link.writes.size)
        assertContentEquals(byteArrayOf(3), link.writes.last())
    }

    @Test
    fun strictStopsBeforeTheNextRecordOnMissingRejectedOrMismatchedAnswers() = runTest {
        for (answer in listOf(null, byteArrayOf(1, 0, 1, 11), byteArrayOf(2, 0, 1, 1), byteArrayOf(1, 0, 2, 1))) {
            val link = Link { answer }
            assertTrue(DefaultAssignmentManager.strict().executeAssignment(link, backgroundScope).isFailure)
            assertEquals(1, link.writes.size)
        }
    }

    @Test
    fun anEarlyReplyCannotConfirmAFutureWriteInStrictMode() = runTest {
        val link = Link { if (it[2].toInt() == 1) byteArrayOf(1, 0, 1, 1) else null }
        link.inbox.send(byteArrayOf(1, 0, 2, 1))
        assertTrue(DefaultAssignmentManager.strict().executeAssignment(link, backgroundScope).isFailure)
        assertEquals(2, link.writes.size)
    }

    @Test
    fun strictClosesTheBatchAfterSuccessOrAlreadyRegistered() = runTest {
        val link = Link { byteArrayOf(it[0], it[1], it[2], if (it[0].toInt() == 1) 1 else 13) }
        val report = DefaultAssignmentManager.strict().executeAssignment(link, backgroundScope).getOrThrow()
        assertTrue(report.isClean)
        assertEquals(27, report.accepted)
        assertEquals(28, link.writes.size)
        assertContentEquals(byteArrayOf(3), link.writes.last())
    }

    @Test
    fun extendedFirmwareIsRejectedOnlyByTheStationaryPilot() = runTest {
        val link = Link()
        link.identity[GattIds.CHAR_DFU_FIRMWARE_VERSION] = byteArrayOf(10, 1, 99)
        assertTrue(DefaultVehicleInfoReader.stationaryPilot().readVehicleIdentity("fixture", link).isFailure)
        val android = DefaultVehicleInfoReader().readVehicleIdentity("fixture", link).getOrThrow()
        assertEquals("10.01", android.firmwareVersion?.versionString)
    }

    @Test
    fun stationaryPilotRequiresTheMeasuredColorClusterAndKnownControls() = runTest {
        val pilot = DefaultVehicleInfoReader.stationaryPilot()
        val link = Link()
        assertTrue(pilot.readVehicleIdentity("fixture", link).isSuccess)
        val segment = VehicleProfile(clusterDisplay = ClusterDisplay.SEGMENT)
        assertTrue(pilot.readVehicleIdentity("fixture", link, segment).isFailure)
        for ((key, bytes) in listOf(
            GattIds.CHAR_SERIES_CODE to byteArrayOf(0x37, 0x05),
            GattIds.CHAR_DISPLAY_CAPABILITY to byteArrayOf(3),
            GattIds.CHAR_SWITCH_TYPE to byteArrayOf(1),
            GattIds.CHAR_CATEGORY_ID to byteArrayOf(),
            GattIds.CHAR_DFU_FIRMWARE_VERSION to byteArrayOf(10, 2)
        )) {
            val altered = Link()
            altered.identity[key] = bytes
            assertTrue(pilot.readVehicleIdentity("fixture", altered).isFailure)
        }
        for (missing in link.identity.keys) {
            val altered = Link()
            altered.identity.remove(missing)
            assertTrue(pilot.readVehicleIdentity("fixture", altered).isFailure)
        }
        link.identity.remove(GattIds.CHAR_DFU_FIRMWARE_VERSION)
        assertTrue(pilot.readVehicleIdentity("fixture", link).isFailure)
        assertTrue(DefaultVehicleInfoReader().readVehicleIdentity("fixture", link).isSuccess)
    }
}
