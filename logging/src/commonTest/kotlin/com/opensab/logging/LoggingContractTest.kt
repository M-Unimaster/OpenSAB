package com.opensab.logging

import kotlin.test.*

class LoggingContractTest {
    // Two equal wrappers still have different identities for installation and removal.
    private data class Sink(val delegate: LogSink) : LogSink by delegate

    @Test
    fun onlyTheInstalledSinkCanReceiveOrRemoveCalls() {
        val calls = mutableListOf<String?>()
        val failure = IllegalStateException("synthetic")
        val sink = Sink(LogSink { level, cause, format, arguments ->
            assertEquals(Log.WARN, level)
            assertSame(failure, cause)
            assertEquals(listOf<Any?>(7, null), arguments.toList())
            calls.add(format)
        })
        val other = sink.copy()
        Log.i("no buffering")
        Log.install(sink)
        try {
            assertFailsWith<IllegalStateException> { Log.install(other) }
            Log.uninstall(other)
            Log.w(failure, "event %d %s", 7, null)
        } finally {
            Log.uninstall(sink)
        }
        Log.i("no replay")
        assertEquals(listOf<String?>("event %d %s"), calls)
    }

    @Test
    fun aliasIsCaseIndependentAndDoesNotIncludeTheIdentifier() {
        assertEquals("unknown device", DeviceAlias.of(null))
        val alias = DeviceAlias.of("FAKE-A")
        assertTrue(alias.matches(Regex("device#[0-9]+")))
        assertEquals(alias, DeviceAlias.of("fake-a"))
        assertNotEquals(alias, DeviceAlias.of("fake-b"))
    }
}
