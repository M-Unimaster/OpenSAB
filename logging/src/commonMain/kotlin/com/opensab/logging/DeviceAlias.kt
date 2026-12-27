package com.opensab.logging

/**
 * What a log line calls a Bluetooth device. Its address identifies the rider's motorcycle for good
 * and the journal is a file riders share, so the address itself is never logged: a log needs to tell
 * two devices apart, not to know which ones they are.
 *
 * An alias lasts as long as the process and is never stored, so two journals cannot be matched by it.
 */
object DeviceAlias {
    /** Canonicalize first so the same peer receives one process-local label. */
    fun of(address: String?): String =
        if (address == null) "unknown device" else aliasFor(address.uppercase())
}

// Each platform allocates the next label atomically without copying the registry.
internal expect fun aliasFor(key: String): String

internal fun nextLabel(size: Int) = "device#${size + 1}"
