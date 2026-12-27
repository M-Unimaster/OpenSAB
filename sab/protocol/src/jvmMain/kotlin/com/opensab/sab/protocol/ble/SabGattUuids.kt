package com.opensab.sab.protocol.ble

import java.util.UUID
import kotlin.time.Duration
import kotlin.uuid.toJavaUuid

/** Preserves the existing java.util.UUID API for JVM callers. */
object SabGattUuids {
    // Security Service
    val SERVICE_SECURITY: UUID = SabGattIds.SERVICE_SECURITY.toJavaUuid()
    val CHAR_SECURITY_STATUS: UUID = SabGattIds.CHAR_SECURITY_STATUS.toJavaUuid()
    val CHAR_SECURITY_CONTROL_POINT: UUID = SabGattIds.CHAR_SECURITY_CONTROL_POINT.toJavaUuid()
    val CHAR_SECURITY_DATA_SOURCE: UUID = SabGattIds.CHAR_SECURITY_DATA_SOURCE.toJavaUuid()

    // Assignment Service
    val SERVICE_ASSIGNMENT: UUID = SabGattIds.SERVICE_ASSIGNMENT.toJavaUuid()
    val CHAR_ASSIGNMENT_CONTROL: UUID = SabGattIds.CHAR_ASSIGNMENT_CONTROL.toJavaUuid()

    // Data Communication Service
    val SERVICE_DATA_COMM: UUID = SabGattIds.SERVICE_DATA_COMM.toJavaUuid()
    val CHAR_DATA_COMM_CONTROL_POINT: UUID = SabGattIds.CHAR_DATA_COMM_CONTROL_POINT.toJavaUuid()
    val CHAR_DATA_COMM_COMMAND: UUID = CHAR_DATA_COMM_CONTROL_POINT
    val CHAR_FUNCTION_NOTIFICATION: UUID = SabGattIds.CHAR_FUNCTION_NOTIFICATION.toJavaUuid()

    // Vehicle Information Service
    val SERVICE_VEHICLE_INFO: UUID = SabGattIds.SERVICE_VEHICLE_INFO.toJavaUuid()
    val CHAR_VEHICLE_TYPE: UUID = SabGattIds.CHAR_VEHICLE_TYPE.toJavaUuid()
    val CHAR_DISPLAY_CAPABILITY: UUID = SabGattIds.CHAR_DISPLAY_CAPABILITY.toJavaUuid()
    val CHAR_SWITCH_TYPE: UUID = SabGattIds.CHAR_SWITCH_TYPE.toJavaUuid()
    val CHAR_CATEGORY_ID: UUID = SabGattIds.CHAR_CATEGORY_ID.toJavaUuid()
    val CHAR_SERIES_CODE: UUID = SabGattIds.CHAR_SERIES_CODE.toJavaUuid()
    val CHAR_DESTINATION_ID: UUID = SabGattIds.CHAR_DESTINATION_ID.toJavaUuid()

    // DFU Service
    val SERVICE_DFU: UUID = SabGattIds.SERVICE_DFU.toJavaUuid()
    val CHAR_DFU_FIRMWARE_VERSION: UUID = SabGattIds.CHAR_DFU_FIRMWARE_VERSION.toJavaUuid()
    val CHAR_DFU_CONTROL_POINT: UUID = SabGattIds.CHAR_DFU_CONTROL_POINT.toJavaUuid()
    val CHAR_DFU_PACKET: UUID = SabGattIds.CHAR_DFU_PACKET.toJavaUuid()

    // Current Time Service (CTS)
    val SERVICE_CTS: UUID = SabGattIds.SERVICE_CTS.toJavaUuid()
    val CHAR_CTS_CURRENT_TIME: UUID = SabGattIds.CHAR_CTS_CURRENT_TIME.toJavaUuid()
    val CHAR_CTS_LOCAL_TIME_INFO: UUID = SabGattIds.CHAR_CTS_LOCAL_TIME_INFO.toJavaUuid()
    val DESCRIPTOR_CCCD: UUID = SabGattIds.DESCRIPTOR_CCCD.toJavaUuid()

    const val TARGET_MTU: Int = SabGattIds.TARGET_MTU
    val OPERATION_TIMEOUT: Duration = SabGattIds.OPERATION_TIMEOUT
}
