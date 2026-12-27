package com.opensab.sab.session

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.time.TestTimeSource

class SessionClockTest {
    @Test
    fun wallClockJumpsCannotShortenOrExtendDeadline() {
        val elapsed = TestTimeSource()
        val wall = object : Clock {
            var millis = 5000L
            override fun now() = Instant.fromEpochMilliseconds(millis)
        }
        val clock = SessionClock(elapsed, wall)
        val deadline = clock.deadlineAfter(100.milliseconds)
        wall.millis += 5000
        elapsed += 99.milliseconds
        assertEquals(10000L, clock.epochMillis())
        assertFalse(deadline.hasPassedNow())
        wall.millis -= 9000
        elapsed += 1.milliseconds
        assertEquals(1000L, clock.epochMillis())
        assertTrue(deadline.hasPassedNow())
    }

    @Test
    fun zeroExpiresImmediatelyAndInvalidTimeoutsAreRejected() {
        val clock = SessionClock(TestTimeSource())
        assertTrue(clock.deadlineAfter(Duration.ZERO).hasPassedNow())
        assertFailsWith<IllegalArgumentException> { clock.deadlineAfter((-1).milliseconds) }
        assertFailsWith<IllegalArgumentException> { clock.deadlineAfter(Duration.INFINITE) }
    }
}
