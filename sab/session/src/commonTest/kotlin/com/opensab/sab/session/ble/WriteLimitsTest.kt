package com.opensab.sab.session.ble

import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WriteLimitsTest {
    @Test
    fun eachTypeUsesItsOwnInclusiveLimit() {
        for (limits in listOf(WriteLimits(512, 244), WriteLimits(20, 64))) {
            for (response in listOf(true, false)) {
                val max = if (response) limits.withResponse else limits.withoutResponse
                assertTrue(limits.permits(max, response))
                assertFalse(limits.permits(max + 1, response))
                assertFalse(limits.permits(-1, response))
                assertFalse(limits.permits(0, response))
            }
        }
    }

    @Test
    fun unavailableWriteTypeDoesNotBorrowOtherBudget() {
        assertFalse(WriteLimits(0, 512).permits(1, true))
        assertFalse(WriteLimits(512, 0).permits(1, false))
        assertFailsWith<IllegalArgumentException> { WriteLimits(-1, 0) }
        assertFailsWith<IllegalArgumentException> { WriteLimits(0, -1) }
    }
}
