package com.opensab.ios

import com.opensab.sab.protocol.ble.SabGattIds as Ids

/** The Swift side only sees these named, allowed channels. In particular there is no DFU writer. */
class ChannelCatalog {
    private val entries = mapOf(
        "status" to (Ids.SERVICE_SECURITY to Ids.CHAR_SECURITY_STATUS),
        "security" to (Ids.SERVICE_SECURITY to Ids.CHAR_SECURITY_CONTROL_POINT),
        "source" to (Ids.SERVICE_SECURITY to Ids.CHAR_SECURITY_DATA_SOURCE),
        "assignment" to (Ids.SERVICE_ASSIGNMENT to Ids.CHAR_ASSIGNMENT_CONTROL),
        "control" to (Ids.SERVICE_DATA_COMM to Ids.CHAR_DATA_COMM_CONTROL_POINT),
        "input" to (Ids.SERVICE_DATA_COMM to Ids.CHAR_FUNCTION_NOTIFICATION),
        "display" to (Ids.SERVICE_VEHICLE_INFO to Ids.CHAR_DISPLAY_CAPABILITY),
        "switches" to (Ids.SERVICE_VEHICLE_INFO to Ids.CHAR_SWITCH_TYPE),
        "series" to (Ids.SERVICE_VEHICLE_INFO to Ids.CHAR_SERIES_CODE),
        "vehicleType" to (Ids.SERVICE_VEHICLE_INFO to Ids.CHAR_VEHICLE_TYPE),
        "category" to (Ids.SERVICE_VEHICLE_INFO to Ids.CHAR_CATEGORY_ID),
        "destination" to (Ids.SERVICE_VEHICLE_INFO to Ids.CHAR_DESTINATION_ID),
        "firmware" to (Ids.SERVICE_DFU to Ids.CHAR_DFU_FIRMWARE_VERSION)
    )

    internal fun channel(service: String, characteristic: String): String? = entries.entries.firstOrNull {
        it.value.first.toString() == service && it.value.second.toString() == characteristic
    }?.key

    fun service(channel: String): String? = entries[channel]?.first?.toString()
    fun characteristic(channel: String): String? = entries[channel]?.second?.toString()
}
