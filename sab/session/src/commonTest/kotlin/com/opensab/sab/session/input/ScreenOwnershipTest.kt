package com.opensab.sab.session.input

import com.opensab.sab.protocol.input.DashboardMode.HU_MODE
import com.opensab.sab.protocol.input.DashboardMode.SAB_MODE
import com.opensab.sab.protocol.input.FunctionNotificationParser
import com.opensab.sab.protocol.input.HandlebarEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScreenOwnershipTest {
    @Test
    fun onlyARealModeNotificationConfirmsTheGrant() {
        var state = ScreenOwnership()
        assertEquals(ScreenHold(), state.hold)
        assertFalse(state.hasGrantedThisSession)
        for (code in listOf(10, 9, 10)) {
            val event = FunctionNotificationParser.parse(byteArrayOf(code.toByte()))
            state = state.onMode(assertIs<HandlebarEvent.ModeChanged>(event).mode)
            assertEquals(if (code == 9) ScreenGrant.CONFIRMED else ScreenGrant.NONE, state.hold.grant)
        }
        assertTrue(state.hasGrantedThisSession)
        assertNull(state.assume())
    }

    @Test
    fun repeatedNotificationsDoNotCountAsExtraLosses() {
        val first = ScreenOwnership().onMode(HU_MODE).onMode(SAB_MODE).onMode(SAB_MODE)
        val second = first.onMode(HU_MODE).onMode(HU_MODE).onMode(SAB_MODE)
        assertEquals(ScreenHold(ScreenGrant.CONFIRMED, 0), first.hold)
        assertEquals(ScreenHold(ScreenGrant.CONFIRMED, 1), second.hold)
        assertEquals(ScreenHold(ScreenGrant.NONE, 2), second.onMode(HU_MODE).hold)
    }

    @Test
    fun assumptionIsExplicitAndCanOnlyPrecedeTheFirstGrant() {
        val assumed = assertNotNull(ScreenOwnership().onMode(HU_MODE).assume())
        assertFalse(assumed.hasGrantedThisSession)
        assertNull(assumed.assume())
        assertEquals(ScreenHold(ScreenGrant.ASSUMED), assumed.onMode(HU_MODE).hold)
        val confirmed = assumed.onMode(SAB_MODE)
        assertTrue(confirmed.hasGrantedThisSession)
        assertEquals(ScreenHold(ScreenGrant.CONFIRMED), confirmed.hold)
        assertNull(confirmed.assume())
        val returned = confirmed.onMode(HU_MODE)
        assertEquals(ScreenHold(ScreenGrant.NONE, 1), returned.hold)
        assertNull(returned.assume())
    }

    @Test
    fun stopForgetsTheGrantButPreservesTheLossCounterAcrossLinks() {
        val fresh = ScreenOwnership()
        for (held in listOf(assertNotNull(fresh.assume()), fresh.onMode(SAB_MODE))) {
            val stopped = held.stopped().stopped()
            assertFalse(stopped.hasGrantedThisSession)
            assertEquals(ScreenHold(ScreenGrant.NONE, 1), stopped.hold)
            assertNotNull(stopped.assume())
            assertEquals(ScreenHold(ScreenGrant.CONFIRMED, 1), stopped.onMode(SAB_MODE).hold)
        }
        val returned = fresh.onMode(SAB_MODE).onMode(HU_MODE).stopped()
        assertFalse(returned.hasGrantedThisSession)
        assertEquals(ScreenHold(ScreenGrant.NONE, 1), returned.hold)
    }
}
