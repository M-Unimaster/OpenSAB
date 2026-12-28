package com.opensab.sab.session

import com.opensab.sab.session.ble.GattTransport
import kotlinx.coroutines.Job

/** Preserve the JVM atomic-reference ABI while sharing the link holder. */
expect class SessionRef<V>(initial: V) {
    fun get(): V
    fun set(value: V)
    fun getAndSet(value: V): V
    fun compareAndSet(expected: V, value: V): Boolean
}

data class LiveSessionLink(
    val session: SabSession,
    val transport: GattTransport,
    val watchdogJob: SessionRef<Job?> = SessionRef(null)
)

class LiveSessionLinkHolder {
    private val ref = SessionRef<LiveSessionLink?>(null)

    val current: LiveSessionLink? get() = ref.get()

    fun set(link: LiveSessionLink) {
        ref.set(link)
    }

    fun clear(link: LiveSessionLink): Boolean =
        ref.compareAndSet(link, null)
}
