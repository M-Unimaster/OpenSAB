package com.opensab.sab.session

internal actual class SessionLock {
    actual inline fun <T> guarded(block: () -> T): T = synchronized(this, block)
}

actual typealias SessionRef<V> = java.util.concurrent.atomic.AtomicReference<V>
