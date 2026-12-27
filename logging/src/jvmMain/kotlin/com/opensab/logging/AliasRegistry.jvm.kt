package com.opensab.logging

import java.util.concurrent.ConcurrentHashMap

private val aliases = ConcurrentHashMap<String, String>()

internal actual fun aliasFor(key: String): String =
    aliases[key] ?: synchronized(aliases) {
        aliases.getOrPut(key) { nextLabel(aliases.size) }
    }
