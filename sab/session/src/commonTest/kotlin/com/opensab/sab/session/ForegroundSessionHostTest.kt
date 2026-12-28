package com.opensab.sab.session

import com.opensab.sab.session.ForegroundSessionHost.Effect
import com.opensab.sab.session.ForegroundSessionHost.Status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class ForegroundSessionHostTest {
    private val loss = 1.seconds.inWholeNanoseconds
    private val expiry = loss + 30.seconds.inWholeNanoseconds

    private fun ready() = ForegroundSessionHost().apply {
        assertFalse(canStart)
        assertEquals(Effect.NONE, start())
        assertEquals(Effect.NONE, foreground(true))
        assertEquals(Effect.NONE, start())
        assertEquals(Effect.NONE, radio(true))
        assertTrue(canStart)
        assertEquals(Effect.OPEN, start())
        assertFalse(canStart)
        assertEquals(Effect.NONE, start())
    }

    private fun ForegroundSessionHost.lose(): ForegroundRecovery.Ticket {
        val active = assertNotNull(owner)
        established(active)
        closing(active, CloseReason.LINK_LOST, loss)
        assertEquals(Status.WAITING_FOR_PEER, status)
        return assertNotNull(ticket)
    }

    @Test
    fun presenceAndTeardownInEitherOrderRestartExactlyOnce() {
        for (early in listOf(true, false)) {
            val host = ready()
            val old = assertNotNull(host.owner)
            val proof = host.lose()
            if (early) {
                assertEquals(Effect.NONE, host.present(proof, loss))
                assertEquals(Status.WAITING_FOR_CLOSE, host.status)
                assertEquals(Effect.OPEN, host.closed(old, false, expiry - 1))
            } else {
                assertEquals(Effect.NONE, host.closed(old, false, loss))
                assertEquals(Effect.OPEN, host.present(proof, expiry - 1))
            }
            val next = assertNotNull(host.owner)
            assertNotSame(old, next)
            assertTrue(host.restarted)
            host.established(old)
            host.closing(old, CloseReason.PIPELINE_FAILED, expiry)
            assertEquals(Effect.NONE, host.closed(old, true, expiry))
            assertEquals(Effect.NONE, host.present(proof, expiry))
            assertEquals(Status.OPENING, host.status)
            assertSame(next, host.owner)
            host.established(next)
            host.closing(next, CloseReason.LINK_LOST, expiry)
            assertNull(host.ticket)
            assertEquals(Status.RETRY_SPENT, host.status)
            assertEquals(Effect.NONE, host.closed(next, false, expiry))
            assertEquals(Effect.OPEN, host.start())
            assertFalse(host.restarted)
        }
    }

    @Test
    fun losingForegroundOrRadioOrStoppingRetiresOnceAndRequiresExplicitStart() {
        for (cancel in listOf<(ForegroundSessionHost) -> Effect>(
            { it.foreground(false) }, { it.radio(false) }, { it.stop() }
        )) {
            val host = ready()
            val active = assertNotNull(host.owner)
            host.established(active)
            assertEquals(Effect.STOP, cancel(host))
            assertEquals(Effect.NONE, cancel(host))
            host.closing(active, CloseReason.LINK_LOST, loss)
            assertNull(host.ticket)
            assertEquals(Effect.NONE, host.foreground(true))
            assertEquals(Effect.NONE, host.radio(true))
            assertEquals(Effect.NONE, host.start())
            assertEquals(Effect.NONE, host.closed(active, false, loss))
            assertTrue(host.canStart)
            assertEquals(Effect.OPEN, host.start())
        }
    }

    @Test
    fun pendingPresenceCannotSurviveRevocationOrSlowTeardown() {
        for (expected in listOf(Status.BACKGROUNDED, Status.RADIO_UNAVAILABLE, Status.STOPPED,
            Status.FAILED, Status.EXPIRED)) {
            val host = ready()
            val active = assertNotNull(host.owner)
            val proof = host.lose()
            assertEquals(Effect.NONE, host.present(proof, loss))
            when (expected) {
                Status.BACKGROUNDED -> assertEquals(Effect.NONE, host.foreground(false))
                Status.RADIO_UNAVAILABLE -> assertEquals(Effect.NONE, host.radio(false))
                Status.STOPPED -> assertEquals(Effect.NONE, host.stop())
                else -> Unit
            }
            val now = if (expected == Status.EXPIRED) expiry else loss
            assertEquals(Effect.NONE, host.closed(active, expected == Status.FAILED, now))
            assertEquals(expected, host.status)
            assertNull(host.owner)
            assertEquals(Effect.NONE, host.present(proof, now))
        }
    }

    @Test
    fun onlyAnEstablishedUnexpectedLossMayIssueATicket() {
        for (reason in CloseReason.entries) {
            val host = ready()
            val active = assertNotNull(host.owner)
            if (reason != CloseReason.LINK_LOST) host.established(active)
            host.closing(active, reason, loss)
            host.established(active)
            host.closing(active, CloseReason.LINK_LOST, loss)
            assertNull(host.ticket)
            assertEquals(Effect.NONE, host.closed(active, false, loss))
        }
    }

    @Test
    fun staleTimersAndEvidenceCannotCancelOrReopenAnotherLoss() {
        val host = ready()
        val first = host.lose()
        assertEquals(Effect.NONE, host.closed(assertNotNull(host.owner), false, loss))
        assertEquals(Effect.OPEN, host.start())
        val second = host.lose()
        assertEquals(Effect.NONE, host.present(first, loss))
        host.expire(first, expiry)
        host.expire(second, expiry - 1)
        assertSame(second, host.ticket)
        host.expire(second, expiry)
        assertEquals(Status.EXPIRED, host.status)
        assertNull(host.ticket)
        assertEquals(Effect.NONE, host.closed(assertNotNull(host.owner), false, expiry))
        assertEquals(Effect.NONE, host.present(second, expiry))
    }

    @Test
    fun lateNonLossReasonRevokesPreviouslyAcceptedPresence() {
        for (reason in listOf(CloseReason.PIPELINE_FAILED, CloseReason.REPLACED, CloseReason.DISCONNECT)) {
            val host = ready()
            val active = assertNotNull(host.owner)
            val proof = host.lose()
            assertEquals(Effect.NONE, host.present(proof, loss))
            host.closing(active, reason, loss)
            host.closing(active, CloseReason.LINK_LOST, loss)
            assertEquals(Effect.NONE, host.closed(active, false, loss))
            assertEquals(if (reason == CloseReason.PIPELINE_FAILED) Status.FAILED else Status.STOPPED, host.status)
            assertNull(host.owner)
            assertNull(host.ticket)
            assertFalse(host.restarted)
            assertTrue(host.canStart)
        }
    }
}
