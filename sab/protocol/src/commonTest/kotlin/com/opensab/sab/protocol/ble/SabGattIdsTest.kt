package com.opensab.sab.protocol.ble

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class SabGattIdsTest {
    @Test
    fun allCharacteristicUuidsShouldMatchCanonicalValuesFromSpecification() {
        // Security
        assertEquals("592c1017-9c7b-4a35-aba6-f268592fb8fc", SabGattIds.SERVICE_SECURITY.toString())
        assertEquals("a65b7152-589e-4933-a426-8f729bfad439", SabGattIds.CHAR_SECURITY_STATUS.toString())
        assertEquals("4fa28b27-6938-48f8-980e-7c7c9acc6c1e", SabGattIds.CHAR_SECURITY_CONTROL_POINT.toString())
        assertEquals("ebb3656f-03a5-44ce-a22c-70cfccf5e247", SabGattIds.CHAR_SECURITY_DATA_SOURCE.toString())

        // Assignment
        assertEquals("f0746e98-61d6-4570-be7e-7635c65c21cb", SabGattIds.SERVICE_ASSIGNMENT.toString())
        assertEquals("4f5fbe6b-474b-4820-833f-95bfbf525d9f", SabGattIds.CHAR_ASSIGNMENT_CONTROL.toString())

        // Data Comm
        assertEquals("8536e103-6771-4d4b-9702-287cb5e1340f", SabGattIds.SERVICE_DATA_COMM.toString())
        assertEquals("d2e23443-f1ad-4293-a70b-a9fd163f7b00", SabGattIds.CHAR_DATA_COMM_CONTROL_POINT.toString())
        assertEquals("6c060578-d1d9-460a-b86f-eb97f01b2227", SabGattIds.CHAR_FUNCTION_NOTIFICATION.toString())

        // Vehicle Info
        assertEquals("4d87b1ea-528b-4798-b002-e2e1442a2e86", SabGattIds.SERVICE_VEHICLE_INFO.toString())
        assertEquals("5738696d-45b3-475f-81d8-cc685d56ec18", SabGattIds.CHAR_VEHICLE_TYPE.toString())
        assertEquals("0ad39e0b-b78d-4252-9917-1aa31a915da7", SabGattIds.CHAR_DISPLAY_CAPABILITY.toString())
        assertEquals("ddd14e97-636d-4338-a798-94cf7ce13667", SabGattIds.CHAR_SWITCH_TYPE.toString())
        assertEquals("3f033888-0211-472e-9405-6525d4e4ddc7", SabGattIds.CHAR_CATEGORY_ID.toString())
        assertEquals("5074e0e8-006f-41ac-aa0f-de6e4649a830", SabGattIds.CHAR_SERIES_CODE.toString())
        assertEquals("55f7910b-8cda-458b-9b54-8a7da8cd79d4", SabGattIds.CHAR_DESTINATION_ID.toString())

        // DFU
        assertEquals("0ea1bd92-5c48-41ad-9b8f-70da1bd08f35", SabGattIds.SERVICE_DFU.toString())
        assertEquals("32c7720d-440a-47a8-a866-a8b6bea9eeb6", SabGattIds.CHAR_DFU_FIRMWARE_VERSION.toString())
        assertEquals("13561ecc-f5ed-4109-95c9-2040122b5810", SabGattIds.CHAR_DFU_CONTROL_POINT.toString())
        assertEquals("ec2f22ba-a682-42af-b439-68fa72177719", SabGattIds.CHAR_DFU_PACKET.toString())

        // Current Time and notifications
        assertEquals("00001805-0000-1000-8000-00805f9b34fb", SabGattIds.SERVICE_CTS.toString())
        assertEquals("00002a2b-0000-1000-8000-00805f9b34fb", SabGattIds.CHAR_CTS_CURRENT_TIME.toString())
        assertEquals("00002a0f-0000-1000-8000-00805f9b34fb", SabGattIds.CHAR_CTS_LOCAL_TIME_INFO.toString())
        assertEquals("00002902-0000-1000-8000-00805f9b34fb", SabGattIds.DESCRIPTOR_CCCD.toString())
    }

    @Test
    fun commandAliasesTheControlPointAndDefaultsAreUnchanged() {
        assertEquals(SabGattIds.CHAR_DATA_COMM_CONTROL_POINT, SabGattIds.CHAR_DATA_COMM_COMMAND)
        assertEquals(247, SabGattIds.TARGET_MTU)
        assertEquals(5.seconds, SabGattIds.OPERATION_TIMEOUT)
    }
}
