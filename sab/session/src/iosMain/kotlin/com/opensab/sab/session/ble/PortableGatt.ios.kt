package com.opensab.sab.session.ble

import com.opensab.sab.session.SessionPeerId
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.uuid.Uuid

actual typealias GattId = Uuid
internal actual fun Uuid.platformId() = this

internal actual interface LinkPreparation {
    suspend fun prepareSelection(peer: SessionPeerId): Result<Unit>
}
internal actual suspend fun LinkPreparation.prepare(peer: SessionPeerId) = prepareSelection(peer)

/** No native I/O here. An adapter supplies the selected link's current CoreBluetooth limits. */
internal abstract class AppleGattContract : GattTransport {
    abstract override val writeLimits: WriteLimits
    final override val supportsMtuRequest get() = false
    final override val negotiatedMtu get() = 0 // Unknown. Never used as a payload limit.
    final override suspend fun requestMtu(mtu: Int): Result<Int> =
        Result.failure(UnsupportedOperationException("The system negotiates MTU"))

    final override suspend fun writeCharacteristic(
        serviceUuid: GattId,
        characteristicUuid: GattId,
        payload: ByteArray,
        withResponse: Boolean
    ): Result<ByteArray> {
        currentCoroutineContext().ensureActive()
        if (connectionState.value !is BleConnectionState.Connected) {
            return Result.failure(IllegalStateException("GATT link is not connected"))
        }
        if (!writeLimits.permits(payload.size, withResponse)) {
            return Result.failure(IllegalArgumentException("Invalid GATT payload size"))
        }
        return writePayload(serviceUuid, characteristicUuid, payload, withResponse)
    }

    /** A queuing adapter must recheck ownership, cancellation and limits after any suspension. */
    protected abstract suspend fun writePayload(
        serviceUuid: GattId,
        characteristicUuid: GattId,
        payload: ByteArray,
        withResponse: Boolean
    ): Result<ByteArray>
}
