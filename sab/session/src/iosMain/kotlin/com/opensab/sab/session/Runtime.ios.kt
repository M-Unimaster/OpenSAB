package com.opensab.sab.session

import platform.Foundation.NSRecursiveLock

internal actual class SessionLock {
    private val lock = NSRecursiveLock()
    actual inline fun <T> guarded(block: () -> T): T {
        lock.lock()
        return try { block() } finally { lock.unlock() }
    }
}

@OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)
actual class SessionRef<V> actual constructor(initial: V) {
    private val ref = kotlin.concurrent.atomics.AtomicReference(initial)
    actual fun get(): V = ref.load()
    actual fun set(value: V) = ref.store(value)
    actual fun getAndSet(value: V): V = ref.exchange(value)
    actual fun compareAndSet(expected: V, value: V): Boolean = ref.compareAndSet(expected, value)
}
