package com.opensab.sab.session.ble

import com.opensab.sab.protocol.ble.SabGattIds
import com.opensab.sab.protocol.ble.SabGattUuids
import com.opensab.sab.session.SessionPeerId
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class PlatformGattTest {
    @Test
    fun preparationDelegatesToExistingBonderAndPropagatesFailure() = runTest {
        val peer = SessionPeerId("synthetic-peer")
        val refusal = IllegalStateException()
        val calls = mutableListOf<String>()
        val bonder: LinkPreparation = object : DeviceBonder {
            override suspend fun ensureBonded(macAddress: String): Result<Unit> {
                calls += macAddress
                return Result.failure(refusal)
            }
        }
        assertSame(refusal, bonder.prepare(peer).exceptionOrNull())
        assertEquals(listOf(peer.rawPeerId), calls)
        assertEquals(SabGattUuids.CHAR_DATA_COMM_COMMAND, SabGattIds.CHAR_DATA_COMM_COMMAND.platformId())
    }
}
