package com.opensab.logging

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Test

class AliasConcurrencyTest {
    @Test
    fun aliasesAreUniqueAndStableDuringConcurrentRegistration() {
        val start = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(8)
        try {
            val results = List(8) { worker ->
                workers.submit<Map<Int, String>> {
                    start.await()
                    val prefix = if (worker % 2 == 0) "test" else "TEST"
                    (0 until 32).associateWith { DeviceAlias.of("$prefix-$it") }
                }
            }
            start.countDown()
            val aliases = results.map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(1, aliases.distinct().size)
            assertEquals(32, aliases.first().values.distinct().size)
        } finally {
            workers.shutdownNow()
        }
    }
}
