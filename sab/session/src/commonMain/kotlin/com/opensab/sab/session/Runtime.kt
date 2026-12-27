package com.opensab.sab.session

import kotlin.time.Clock

/** For persisted timestamps only. Use a monotonic time source for durations. */
internal fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()

/** Reentrant like the original JVM monitors. Never hold across a suspension. */
internal expect class SessionLock() {
    inline fun <T> guarded(block: () -> T): T
}
