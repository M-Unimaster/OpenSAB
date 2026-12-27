package com.opensab.sab.session.ble

import com.opensab.sab.protocol.ble.SabGattIds

/** Keep UUID literals in :sab:protocol. Convert once, in the transport's native representation. */
object GattIds {
    val SERVICE_SECURITY = SabGattIds.SERVICE_SECURITY.platformId()
    val CHAR_SECURITY_STATUS = SabGattIds.CHAR_SECURITY_STATUS.platformId()
    val CHAR_SECURITY_CONTROL_POINT = SabGattIds.CHAR_SECURITY_CONTROL_POINT.platformId()
    val CHAR_SECURITY_DATA_SOURCE = SabGattIds.CHAR_SECURITY_DATA_SOURCE.platformId()
    val SERVICE_ASSIGNMENT = SabGattIds.SERVICE_ASSIGNMENT.platformId()
    val CHAR_ASSIGNMENT_CONTROL = SabGattIds.CHAR_ASSIGNMENT_CONTROL.platformId()
    val SERVICE_DATA_COMM = SabGattIds.SERVICE_DATA_COMM.platformId()
    val CHAR_DATA_COMM_CONTROL_POINT = SabGattIds.CHAR_DATA_COMM_CONTROL_POINT.platformId()
    val CHAR_DATA_COMM_COMMAND = SabGattIds.CHAR_DATA_COMM_COMMAND.platformId()
    val CHAR_FUNCTION_NOTIFICATION = SabGattIds.CHAR_FUNCTION_NOTIFICATION.platformId()
    val SERVICE_VEHICLE_INFO = SabGattIds.SERVICE_VEHICLE_INFO.platformId()
    val CHAR_VEHICLE_TYPE = SabGattIds.CHAR_VEHICLE_TYPE.platformId()
    val CHAR_DISPLAY_CAPABILITY = SabGattIds.CHAR_DISPLAY_CAPABILITY.platformId()
    val CHAR_SWITCH_TYPE = SabGattIds.CHAR_SWITCH_TYPE.platformId()
    val CHAR_CATEGORY_ID = SabGattIds.CHAR_CATEGORY_ID.platformId()
    val CHAR_SERIES_CODE = SabGattIds.CHAR_SERIES_CODE.platformId()
    val CHAR_DESTINATION_ID = SabGattIds.CHAR_DESTINATION_ID.platformId()
    val SERVICE_DFU = SabGattIds.SERVICE_DFU.platformId()
    val CHAR_DFU_FIRMWARE_VERSION = SabGattIds.CHAR_DFU_FIRMWARE_VERSION.platformId()
    val CHAR_DFU_CONTROL_POINT = SabGattIds.CHAR_DFU_CONTROL_POINT.platformId()
    val CHAR_DFU_PACKET = SabGattIds.CHAR_DFU_PACKET.platformId()
    val SERVICE_CTS = SabGattIds.SERVICE_CTS.platformId()
    val CHAR_CTS_CURRENT_TIME = SabGattIds.CHAR_CTS_CURRENT_TIME.platformId()
    val CHAR_CTS_LOCAL_TIME_INFO = SabGattIds.CHAR_CTS_LOCAL_TIME_INFO.platformId()
    val DESCRIPTOR_CCCD = SabGattIds.DESCRIPTOR_CCCD.platformId()
    const val TARGET_MTU = SabGattIds.TARGET_MTU
    val OPERATION_TIMEOUT = SabGattIds.OPERATION_TIMEOUT
}
