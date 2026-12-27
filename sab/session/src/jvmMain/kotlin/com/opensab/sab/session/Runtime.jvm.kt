package com.opensab.sab.session

internal actual class SessionLock {
    actual inline fun <T> guarded(block: () -> T): T = synchronized(this, block)
}
