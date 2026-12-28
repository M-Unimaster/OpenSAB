package com.opensab.sab.protocol.ble

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** The protocol catalog shared by all transports. Platform adapters convert UUIDs at their boundary. */
object SabGattIds {
    // Security Service
    val SERVICE_SECURITY: Uuid = Uuid.parse("592c1017-9c7b-4a35-aba6-f268592fb8fc")
    val CHAR_SECURITY_STATUS: Uuid = Uuid.parse("a65b7152-589e-4933-a426-8f729bfad439")
    val CHAR_SECURITY_CONTROL_POINT: Uuid = Uuid.parse("4fa28b27-6938-48f8-980e-7c7c9acc6c1e")
    val CHAR_SECURITY_DATA_SOURCE: Uuid = Uuid.parse("ebb3656f-03a5-44ce-a22c-70cfccf5e247")

    // Assignment Service
    val SERVICE_ASSIGNMENT: Uuid = Uuid.parse("f0746e98-61d6-4570-be7e-7635c65c21cb")
    val CHAR_ASSIGNMENT_CONTROL: Uuid = Uuid.parse("4f5fbe6b-474b-4820-833f-95bfbf525d9f")

    // Data Communication Service
    val SERVICE_DATA_COMM: Uuid = Uuid.parse("8536e103-6771-4d4b-9702-287cb5e1340f")
    val CHAR_DATA_COMM_CONTROL_POINT: Uuid = Uuid.parse("d2e23443-f1ad-4293-a70b-a9fd163f7b00")
    val CHAR_DATA_COMM_COMMAND: Uuid = CHAR_DATA_COMM_CONTROL_POINT
    val CHAR_FUNCTION_NOTIFICATION: Uuid = Uuid.parse("6c060578-d1d9-460a-b86f-eb97f01b2227")

    // Vehicle Information Service
    val SERVICE_VEHICLE_INFO: Uuid = Uuid.parse("4d87b1ea-528b-4798-b002-e2e1442a2e86")
    val CHAR_VEHICLE_TYPE: Uuid = Uuid.parse("5738696d-45b3-475f-81d8-cc685d56ec18")
    val CHAR_DISPLAY_CAPABILITY: Uuid = Uuid.parse("0ad39e0b-b78d-4252-9917-1aa31a915da7")
    val CHAR_SWITCH_TYPE: Uuid = Uuid.parse("ddd14e97-636d-4338-a798-94cf7ce13667")
    val CHAR_CATEGORY_ID: Uuid = Uuid.parse("3f033888-0211-472e-9405-6525d4e4ddc7")
    val CHAR_SERIES_CODE: Uuid = Uuid.parse("5074e0e8-006f-41ac-aa0f-de6e4649a830")
    val CHAR_DESTINATION_ID: Uuid = Uuid.parse("55f7910b-8cda-458b-9b54-8a7da8cd79d4")

    // DFU Service
    val SERVICE_DFU: Uuid = Uuid.parse("0ea1bd92-5c48-41ad-9b8f-70da1bd08f35")
    val CHAR_DFU_FIRMWARE_VERSION: Uuid = Uuid.parse("32c7720d-440a-47a8-a866-a8b6bea9eeb6")
    val CHAR_DFU_CONTROL_POINT: Uuid = Uuid.parse("13561ecc-f5ed-4109-95c9-2040122b5810")
    val CHAR_DFU_PACKET: Uuid = Uuid.parse("ec2f22ba-a682-42af-b439-68fa72177719")

    // Current Time Service (CTS)
    val SERVICE_CTS: Uuid = Uuid.parse("00001805-0000-1000-8000-00805f9b34fb")
    val CHAR_CTS_CURRENT_TIME: Uuid = Uuid.parse("00002a2b-0000-1000-8000-00805f9b34fb")
    val CHAR_CTS_LOCAL_TIME_INFO: Uuid = Uuid.parse("00002a0f-0000-1000-8000-00805f9b34fb")
    val DESCRIPTOR_CCCD: Uuid = Uuid.parse("00002902-0000-1000-8000-00805f9b34fb")

    // Requested only by transports with explicit MTU negotiation.
    const val TARGET_MTU: Int = 247
    val OPERATION_TIMEOUT: Duration = 5.seconds
}
