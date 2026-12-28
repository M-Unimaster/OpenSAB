package com.opensab.sab.session

import kotlin.jvm.JvmInline

/** Opaque platform identifier. Preserve its spelling and keep it out of diagnostics. */
@JvmInline
internal value class SessionPeerId(val rawPeerId: String) {
    init { require(rawPeerId.isNotBlank()) }
    override fun toString(): String = "SessionPeerId(redacted)"
}

/**
 * Confine to one serialized transport owner. Capture the [Link] at registration and check it
 * on that owner immediately before dispatch. Retries reuse an attempt, never the link identity.
 */
internal class SessionLinkOwner {
    class Link(val peer: SessionPeerId, val attempt: SessionAttemptId)

    private var current: Link? = null
    private var retiring = false

    fun open(peer: SessionPeerId, attempt: SessionAttemptId): Link {
        check(current == null && !retiring)
        return Link(peer, attempt).also { current = it }
    }

    fun accepts(link: Link): Boolean = current === link

    /**
     * Invalidate first because cancelling pending operations may deliver callbacks synchronously.
     * If cancellation throws, leave this owner closed until the platform tears it down.
     */
    fun retire(link: Link, cancel: () -> Unit): Boolean {
        if (!accepts(link)) return false
        current = null
        retiring = true
        cancel()
        retiring = false
        return true
    }
}
