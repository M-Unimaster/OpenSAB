package com.opensab.sab.session

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class SessionLinkOwnerTest {
    private val peer = SessionPeerId("synthetic-peer")
    private val attempt = SessionAttemptId("start")

    @Test
    fun attemptRoundTripsThroughExistingStringContract() {
        val generated = SessionAttemptId.next()
        assertEquals(generated.value, Uuid.parse(generated.value).toString())
        assertNotEquals(generated, SessionAttemptId.next())
        assertEquals("start", attempt.value)
    }

    @Test
    fun peerPreservesPlatformIdentityWithoutPrintingIt() {
        assertEquals("synthetic-peer", peer.rawPeerId)
        assertNotEquals(peer, SessionPeerId("SYNTHETIC-PEER"))
        assertFalse(peer.toString().contains(peer.rawPeerId))
        assertFailsWith<IllegalArgumentException> { SessionPeerId(" ") }
    }

    @Test
    fun retryRejectsCallbacksAndDisconnectFromEarlierLinkOfSameAttempt() {
        val owner = SessionLinkOwner()
        val first = owner.open(peer, attempt)
        assertTrue(owner.accepts(first))
        assertFailsWith<IllegalStateException> { owner.open(peer, attempt) }
        var cancellations = 0
        assertTrue(owner.retire(first) {
            cancellations++
            assertFalse(owner.accepts(first))
            assertFalse(owner.retire(first) { cancellations++ })
            assertFailsWith<IllegalStateException> { owner.open(peer, attempt) }
        })
        val retry = owner.open(peer, attempt)
        assertFalse(owner.accepts(first))
        assertFalse(owner.retire(first) { cancellations++ })
        assertTrue(owner.accepts(retry))
        assertEquals(1, cancellations)
    }

    @Test
    fun failedCancellationRejectsLateCallbacksAndBlocksReplacement() {
        val owner = SessionLinkOwner()
        val link = owner.open(peer, attempt)
        assertFailsWith<IllegalArgumentException> {
            owner.retire(link) { throw IllegalArgumentException() }
        }
        assertFalse(owner.accepts(link))
        assertFailsWith<IllegalStateException> { owner.open(peer, SessionAttemptId.next()) }
    }
}
