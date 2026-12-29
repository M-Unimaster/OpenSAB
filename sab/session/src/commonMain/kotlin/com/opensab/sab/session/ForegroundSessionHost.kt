package com.opensab.sab.session

/**
 * Optional foreground-only adapter around [ForegroundRecovery]. One instance per explicit
 * selection. Serialize calls and apply each returned effect before processing the next event.
 * All time arguments are elapsed nanoseconds from the same monotonic clock.
 *
 * The adapter never owns a connection. Capture [owner] in callbacks on OPEN. STOP requires
 * the host to cancel that owner and still deliver [closed] once the link is fully retired.
 * A new OPEN always needs a new, independently verified link, even on a restart.
 */
class ForegroundSessionHost {
    class Owner internal constructor()

    enum class Effect { NONE, OPEN, STOP }
    enum class Status {
        IDLE, OPENING, ESTABLISHED, STOPPING, WAITING_FOR_PEER, WAITING_FOR_CLOSE,
        STOPPED, BACKGROUNDED, RADIO_UNAVAILABLE, LOST, FAILED, EXPIRED, RETRY_SPENT
    }

    private val recovery = ForegroundRecovery().apply {
        foreground(false)
        val _ = radio(false)
    }

    var owner: Owner? = null
        private set
    /** Last diagnostic, not authorization. Check [canStart] before offering manual start. */
    var status = Status.IDLE
        private set
    val canStart: Boolean get() = recovery.interactive && owner == null
    val ticket: ForegroundRecovery.Ticket? get() = recovery.ticket
    val restarted: Boolean get() = recovery.restarted

    /** Foreground and radio restoration are prerequisites only. Neither implies presence. */
    fun foreground(active: Boolean): Effect {
        recovery.foreground(active)
        return if (active) Effect.NONE else stop(Status.BACKGROUNDED)
    }

    fun radio(available: Boolean): Effect {
        val mustStop = recovery.radio(available)
        if (!available) status = Status.RADIO_UNAVAILABLE
        return if (mustStop) Effect.STOP else Effect.NONE
    }

    /** Explicit rider intent. A successful manual start discards any earlier loss ticket. */
    fun start(): Effect = if (recovery.start()) open() else Effect.NONE

    private fun open(): Effect {
        owner = Owner()
        status = Status.OPENING
        return Effect.OPEN
    }

    fun stop(): Effect = stop(if (owner == null) Status.STOPPED else Status.STOPPING)

    private fun stop(reason: Status): Effect {
        status = reason
        return if (recovery.stop()) Effect.STOP else Effect.NONE
    }

    /** Call on SabSessionState.Connected, never on a BLE connection or a display receipt. */
    fun established(source: Owner) {
        if (source === owner && recovery.progress(true)) status = Status.ESTABLISHED
    }

    /** The owner is already shutting down. An unclassified stop must not issue a ticket. */
    fun closing(source: Owner, reason: CloseReason, nowNanos: Long) {
        if (source !== owner) return
        if (reason != CloseReason.LINK_LOST) {
            val _ = recovery.stop()
            status = when {
                reason == CloseReason.PIPELINE_FAILED -> Status.FAILED
                status == Status.FAILED || status == Status.RADIO_UNAVAILABLE || status == Status.BACKGROUNDED -> status
                else -> Status.STOPPING
            }
        } else if (recovery.closing(nowNanos)) {
            status = when {
                ticket != null -> Status.WAITING_FOR_PEER
                restarted -> Status.RETRY_SPENT
                else -> Status.LOST
            }
        }
    }

    /** Supply failure even if loss was reported earlier. Failure cancels pending recovery. */
    fun closed(source: Owner, failed: Boolean, nowNanos: Long): Effect {
        if (source !== owner) return Effect.NONE
        owner = null
        if (recovery.closed(failed, nowNanos)) return open()
        when {
            failed -> status = Status.FAILED
            status == Status.WAITING_FOR_CLOSE -> status = Status.EXPIRED
            status == Status.STOPPING -> status = Status.STOPPED
            status == Status.OPENING || status == Status.ESTABLISHED -> status = Status.STOPPED
            else -> ticket?.let { expire(it, nowNanos) }
        }
        return Effect.NONE
    }

    /** The host must first validate positive evidence for the originally selected peer. */
    fun present(evidence: ForegroundRecovery.Ticket, nowNanos: Long): Effect {
        if (evidence !== ticket) return Effect.NONE
        if (recovery.present(evidence, nowNanos)) return open()
        status = if (recovery.fresh(evidence, nowNanos)) Status.WAITING_FOR_CLOSE else Status.EXPIRED
        return Effect.NONE
    }

    /** A timer may withdraw stale evidence. It can never create a new link. */
    fun expire(evidence: ForegroundRecovery.Ticket, nowNanos: Long) {
        if (evidence !== ticket || recovery.fresh(evidence, nowNanos)) return
        val _ = recovery.stop()
        status = Status.EXPIRED
    }
}
