package com.opensab.sab.session.ble

import com.opensab.sab.protocol.ble.SabGattIds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

sealed interface BleConnectionState {
    data object Disconnected : BleConnectionState
    data object Connecting : BleConnectionState
    data object RequestingMtu : BleConnectionState
    data object DiscoveringServices : BleConnectionState
    data class Connected(val negotiatedMtu: Int) : BleConnectionState
}

interface GattTransport {
    /** Android negotiates MTU. CoreBluetooth instead reports payload limits per write type. */
    val writeLimits: WriteLimits? get() = null
    val supportsMtuRequest: Boolean get() = true

    fun gattInventorySnapshot(): GattInventorySnapshot? = null

    val connectionState: StateFlow<BleConnectionState>
    val negotiatedMtu: Int

    /** On success, the bytes that were written. */
    suspend fun writeCharacteristic(
        serviceUuid: GattId,
        characteristicUuid: GattId,
        payload: ByteArray,
        withResponse: Boolean = true
    ): Result<ByteArray>

    suspend fun readCharacteristic(
        serviceUuid: GattId,
        characteristicUuid: GattId
    ): Result<ByteArray>

    fun observeNotifications(
        serviceUuid: GattId,
        characteristicUuid: GattId,
        onSubscriptionArmed: (suspend () -> Unit)? = null
    ): Flow<ByteArray>

    suspend fun requestMtu(mtu: Int = SabGattIds.TARGET_MTU): Result<Int>
    suspend fun disconnect()
}
