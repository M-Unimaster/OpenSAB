package com.opensab.sab.session

import platform.Foundation.NSRecursiveLock

internal actual class SessionLock {
    private val lock = NSRecursiveLock()
    actual inline fun <T> guarded(block: () -> T): T {
        lock.lock()
        return try { block() } finally { lock.unlock() }
    }
}
