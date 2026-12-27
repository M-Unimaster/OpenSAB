package com.opensab.logging

import platform.Foundation.NSLock

private val aliases = mutableMapOf<String, String>()
private val aliasLock = NSLock()

internal actual fun aliasFor(key: String): String {
    aliasLock.lock()
    return try {
        aliases.getOrPut(key) { nextLabel(aliases.size) }
    } finally {
        aliasLock.unlock()
    }
}
