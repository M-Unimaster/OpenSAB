package com.opensab.sab.session.input

import com.opensab.sab.protocol.input.DashboardMode

/**
 * Whether the engine may write to the screen, and on whose word.
 *
 * [CONFIRMED] and [NONE] are the cluster's SAB_MODE and HU_MODE. [ASSUMED] is the one state the BTU
 * never reported: the rider opted into projecting once the opening window closed without a 0x09.
 */
enum class ScreenGrant { NONE, ASSUMED, CONFIRMED }

/**
 * One stretch of holding the screen. [losses] goes up each time the cluster takes it back, so losing
 * it and getting it again is a different hold even for whoever only sees the end of it. What the
 * cluster answered in one hold says nothing about what it shows in the next.
 */
data class ScreenHold(val grant: ScreenGrant = ScreenGrant.NONE, val losses: Int = 0) {
    fun movedTo(next: ScreenGrant) = ScreenHold(
        grant = next,
        losses = if (next == ScreenGrant.NONE && grant != ScreenGrant.NONE) losses + 1 else losses
    )
}

/**
 * Immutable projection state. The host serializes transitions for one dispatcher and routes
 * only the active link's mode notifications here. A command receipt never changes ownership.
 */
class ScreenOwnership private constructor(
    val hold: ScreenHold,
    val hasGrantedThisSession: Boolean
) {
    constructor() : this(ScreenHold(), false)

    fun onMode(mode: DashboardMode): ScreenOwnership = when (mode) {
        DashboardMode.SAB_MODE -> ScreenOwnership(hold.movedTo(ScreenGrant.CONFIRMED), true)
        DashboardMode.HU_MODE -> when (hold.grant) {
            ScreenGrant.ASSUMED -> this
            else -> ScreenOwnership(hold.movedTo(ScreenGrant.NONE), hasGrantedThisSession)
        }
    }

    /** Android's explicit opt-in fallback. Null if already projecting or the rider took the screen back. */
    fun assume(): ScreenOwnership? =
        if (hasGrantedThisSession || hold.grant != ScreenGrant.NONE) null
        else ScreenOwnership(hold.movedTo(ScreenGrant.ASSUMED), false)

    /** End of link. Count a final loss once, even when stopping more than once. */
    fun stopped() = ScreenOwnership(hold.movedTo(ScreenGrant.NONE), false)
}
