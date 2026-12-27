package com.opensab.logging

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import platform.Foundation.NSOperationQueue

class AliasConcurrencyIosTest {
    @OptIn(ExperimentalAtomicApi::class)
    @Test
    fun concurrentLookupsAgreeAcrossCaseVariants() {
        val queue = NSOperationQueue()
        queue.maxConcurrentOperationCount = 8
        val results = List(8) { AtomicReference<List<String>?>(null) }
        results.forEachIndexed { index, result ->
            queue.addOperationWithBlock {
                val prefix = if (index % 2 == 0) "test" else "TEST"
                result.store(List(32) { DeviceAlias.of("$prefix-$it") })
            }
        }
        queue.waitUntilAllOperationsAreFinished()

        val aliases = results.map { assertNotNull(it.load()) }
        assertEquals(1, aliases.distinct().size)
        assertEquals(32, aliases.first().distinct().size)
    }
}
