package com.opensab.sab.session

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Persist wall timestamps only. Operation deadlines belong to the current process. */
internal class SessionClock(
    private val monotonic: TimeSource = TimeSource.Monotonic,
    private val wall: Clock = Clock.System
) {
    fun epochMillis(): Long = wall.now().toEpochMilliseconds()

    fun deadlineAfter(timeout: Duration): TimeMark {
        require(timeout.isFinite() && !timeout.isNegative())
        return monotonic.markNow() + timeout
    }
}
