package com.opensab.ios

import com.opensab.sab.session.ForegroundRecovery

/** Opaque evidence for one loss. No session module types are exported to Swift. */
class PilotTicket internal constructor(internal val evidence: ForegroundRecovery.Ticket)

enum class PilotTransition { IGNORE, UPDATE, CLOSED, REOPEN }

/** Main-actor adapter translating the Apple owner's callbacks into shared lifecycle events. */
class PilotRecovery {
    private val policy = ForegroundRecovery()
    var ticket: PilotTicket? = null
        private set
    val established: Boolean get() = policy.established
    val restarted: Boolean get() = policy.restarted
    val interactive: Boolean get() = policy.interactive

    // Keep an offered ticket stable across SwiftUI updates, and release it on revocation.
    private inline fun <T> update(event: () -> T): T {
        val result = event()
        val offered = policy.ticket
        if (ticket?.evidence !== offered) ticket = offered?.let(::PilotTicket)
        return result
    }

    fun start(): Boolean = update { policy.start() }
    fun stop(): Boolean = update { policy.stop() }
    fun foreground(active: Boolean) = update { policy.foreground(active) }
    fun radio(available: Boolean): Boolean = update { policy.radio(available) }
    fun present(evidence: PilotTicket, nanos: Long): Boolean = update { policy.present(evidence.evidence, nanos) }

    fun receive(state: PilotState, nanos: Long): PilotTransition = update {
        val accepted = when (state) {
            PilotState.READY -> false
            PilotState.MISSING, PilotState.LOCKED, PilotState.DENIED, PilotState.FAILED, PilotState.STOPPED ->
                return@update if (policy.closed(state != PilotState.STOPPED, nanos)) PilotTransition.REOPEN
                              else PilotTransition.CLOSED
            PilotState.STOPPING -> policy.closing(nanos)
            PilotState.STARTING, PilotState.VERIFYING, PilotState.READING, PilotState.SUBSCRIBING,
            PilotState.ASSIGNING -> policy.progress(connected = false)
            PilotState.WAITING, PilotState.HINT, PilotState.HONDA, PilotState.DRAWING, PilotState.PAGE_A,
            PilotState.PAGE_B, PilotState.DRAW_FAILED -> policy.progress(connected = true)
        }
        if (accepted) PilotTransition.UPDATE else PilotTransition.IGNORE
    }
}
