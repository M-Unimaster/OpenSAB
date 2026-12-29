package com.opensab.sab.session

import kotlin.time.Duration.Companion.seconds

/**
 * One optional restart after losing an established session. This is separate from the
 * controller's setup retries. The host serializes calls, filters retired observers and
 * checks that presence belongs to the selected peer. No peer identifier enters this object.
 *
 * Supply elapsed nanoseconds from a single monotonic clock. No timer, persistence or
 * connection side effects. A true result from start, present or closed requests a new owner.
 */
class ForegroundRecovery {
    class Ticket internal constructor(internal val issued: Long)

    private enum class Phase { IDLE, OPENING, ESTABLISHED, CLOSING }
    private var phase = Phase.IDLE
    private var foreground = true
    private var radio = true
    private var pending: Ticket? = null

    var ticket: Ticket? = null
        private set
    var restarted = false
        private set
    val established: Boolean get() = phase == Phase.ESTABLISHED
    val interactive: Boolean get() = foreground && radio

    fun start(): Boolean {
        if (phase != Phase.IDLE || !interactive) return false
        revoke()
        restarted = false
        phase = Phase.OPENING
        return true
    }

    fun foreground(active: Boolean) {
        foreground = active
        if (!active) revoke()
    }

    /** Returns true only if the host must stop a live owner. */
    fun radio(available: Boolean): Boolean {
        radio = available
        return !available && stop()
    }

    fun stop(): Boolean {
        revoke()
        if (phase == Phase.IDLE || phase == Phase.CLOSING) return false
        phase = Phase.CLOSING
        return true
    }

    fun progress(connected: Boolean): Boolean {
        if (phase == Phase.IDLE || phase == Phase.CLOSING) return false
        if (connected) phase = Phase.ESTABLISHED
        return true
    }

    /** Only an unexpected loss can issue evidence. Repeated callbacks cannot extend it. */
    fun closing(nowNanos: Long): Boolean {
        if (phase == Phase.IDLE || phase == Phase.CLOSING) return false
        if (established && interactive && !restarted && nowNanos >= 0) ticket = Ticket(nowNanos)
        phase = Phase.CLOSING
        return true
    }

    fun closed(failed: Boolean, nowNanos: Long): Boolean {
        if (phase == Phase.IDLE) return false
        phase = Phase.IDLE
        if (failed) revoke()
        return resumeIfReady(nowNanos)
    }

    fun present(evidence: Ticket, nowNanos: Long): Boolean {
        if (evidence !== ticket) return false
        ticket = null
        if (!fresh(evidence, nowNanos)) return false
        pending = evidence
        return resumeIfReady(nowNanos)
    }

    private fun resumeIfReady(nowNanos: Long): Boolean {
        if (phase != Phase.IDLE) return false
        val evidence = pending ?: return false
        pending = null
        // Recheck at use, since teardown can outlast the remaining window.
        if (!interactive || restarted || !fresh(evidence, nowNanos)) return false
        restarted = true
        phase = Phase.OPENING
        return true
    }

    internal fun fresh(evidence: Ticket, nowNanos: Long) =
        nowNanos >= evidence.issued && nowNanos - evidence.issued < 30.seconds.inWholeNanoseconds

    private fun revoke() {
        ticket = null
        pending = null
    }
}
