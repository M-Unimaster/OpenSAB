package com.opensab.sab.session

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class ForegroundRecoveryTest {
    private val loss = 4.seconds.inWholeNanoseconds
    private val expiry = loss + 30.seconds.inWholeNanoseconds

    private fun ForegroundRecovery.lose(): ForegroundRecovery.Ticket {
        assertTrue(start())
        assertFalse(start())
        assertTrue(progress(connected = true))
        assertTrue(established)
        assertTrue(closing(loss))
        assertFalse(established)
        return assertNotNull(ticket)
    }

    @Test
    fun earlyPresenceWaitsForTerminalThenRestartsExactlyOnce() {
        val owner = ForegroundRecovery()
        val offer = owner.lose()
        assertFalse(owner.present(offer, loss))
        assertNull(owner.ticket)
        assertFalse(owner.start())
        assertFalse(owner.present(offer, loss + 1))
        assertTrue(owner.closed(false, expiry - 1))
        assertTrue(owner.restarted)
        assertFalse(owner.established)
        assertTrue(owner.progress(true))
        assertTrue(owner.closing(expiry))
        assertNull(owner.ticket)
        assertFalse(owner.closed(false, expiry))
        assertFalse(owner.present(offer, expiry))
        assertTrue(owner.start())
        assertFalse(owner.restarted)
    }

    @Test
    fun duplicateClosingNeverExtendsDeadlineAndLateProgressIsIgnored() {
        val owner = ForegroundRecovery()
        val offer = owner.lose()
        assertFalse(owner.closing(expiry - 1))
        assertFalse(owner.progress(true))
        assertFalse(owner.established)
        assertSame(offer, owner.ticket)
        assertFalse(owner.closed(false, expiry - 1))
        assertFalse(owner.present(offer, expiry))
        assertNull(owner.ticket)
    }

    @Test
    fun slowTeardownOrClockReversalConsumesPendingEvidence() {
        for (now in listOf(expiry, expiry + 1, loss - 1)) {
            val owner = ForegroundRecovery()
            val offer = owner.lose()
            assertFalse(owner.present(offer, loss))
            assertFalse(owner.closed(false, now))
            assertFalse(owner.present(offer, loss))
            assertFalse(owner.restarted)
            assertTrue(owner.start())
        }
    }

    @Test
    fun foregroundRadioAndStopInvalidateBothOfferedAndAcceptedEvidence() {
        val withdraw = listOf<(ForegroundRecovery) -> Unit>(
            { it.foreground(false); it.foreground(true) },
            { assertFalse(it.radio(false)); assertFalse(it.radio(true)) },
            { assertFalse(it.stop()) }
        )
        for (action in withdraw) for (early in listOf(true, false)) {
            val owner = ForegroundRecovery()
            val offer = owner.lose()
            if (early) assertFalse(owner.present(offer, loss))
            action(owner)
            assertNull(owner.ticket)
            assertFalse(owner.closed(false, loss))
            assertFalse(owner.present(offer, loss))
            assertTrue(owner.start())
        }
    }

    @Test
    fun failedTerminalNeverRestartsEvenWithEarlyPresence() {
        for (early in listOf(true, false)) {
            val owner = ForegroundRecovery()
            val offer = owner.lose()
            if (early) assertFalse(owner.present(offer, loss))
            assertFalse(owner.closed(true, loss))
            assertNull(owner.ticket)
            assertFalse(owner.present(offer, loss))
        }
    }

    @Test
    fun evidenceBelongsToOneLossEvenForIdenticalTimestamps() {
        val owner = ForegroundRecovery()
        val first = owner.lose()
        assertFalse(owner.closed(false, loss))
        val next = owner.lose()
        val foreign = ForegroundRecovery().lose()
        assertFalse(owner.closed(false, loss))
        assertFalse(owner.present(first, loss))
        assertFalse(owner.present(foreign, loss))
        assertSame(next, owner.ticket)
        assertTrue(owner.present(next, expiry - 1))
    }

    @Test
    fun onlyEstablishedForegroundLinksCanOfferRecovery() {
        val owner = ForegroundRecovery()
        owner.foreground(false)
        assertFalse(owner.start())
        owner.foreground(true)
        assertTrue(owner.start())
        assertTrue(owner.progress(false))
        assertTrue(owner.closing(loss))
        assertNull(owner.ticket)
        assertFalse(owner.closed(false, loss))
        assertTrue(owner.start())
        assertTrue(owner.progress(true))
        owner.foreground(false)
        assertTrue(owner.established)
        assertTrue(owner.closing(loss))
        assertNull(owner.ticket)
        assertFalse(owner.closed(false, loss))
        owner.foreground(true)
        assertTrue(owner.start())
        assertTrue(owner.progress(true))
        assertTrue(owner.radio(false))
        assertFalse(owner.radio(false))
        assertFalse(owner.closing(loss))
        assertNull(owner.ticket)
        assertFalse(owner.closed(false, loss))
        assertFalse(owner.start())
    }
}
