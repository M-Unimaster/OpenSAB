package com.opensab.sab.session.crypto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

class SecuritySessionValueTest {
    @Test
    fun jvmResultRetainsContentEqualityAndRedactedRendering() {
        val original = SecuritySession("synthetic-peer", byteArrayOf(7, 9), incrementId = 2)
        val same = original.copy(aesKey = original.aesKey.copyOf())
        assertEquals(original, same)
        assertEquals(original.hashCode(), same.hashCode())
        assertNotEquals(original, original.copy(macAddress = "other-peer"))
        assertNotEquals(original, original.copy(aesKey = byteArrayOf(9, 7)))
        assertNotEquals(original, original.copy(isValidated = false))
        assertNotEquals(original, original.copy(incrementId = null))
        assertFalse(original.toString().contains(original.macAddress))
        assertFalse(original.toString().contains("7, 9"))
    }
}
