package com.opensab.sab.session

import com.opensab.sab.session.ble.LinkPreparation
import com.opensab.sab.session.ble.WriteLimits
import com.opensab.sab.session.ble.GattTransport
import com.opensab.sab.session.ble.GattIds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds

internal expect fun preparationForTest(action: suspend (String) -> Result<Unit>): LinkPreparation

@OptIn(ExperimentalCoroutinesApi::class)
class PortableControllerTest {
    @Test
    fun preparationFailureNeverOpensTheTransport() = runTest {
        var opens = 0
        val owner = owner(preparationForTest { Result.failure(IllegalStateException()) }, LinkOpener {
            opens++
            error("unexpected transport open")
        })
        owner.submit(start())
        runCurrent()
        assertIs<SabSessionState.Error>(owner.state.value)
        assertEquals(0, opens)
        owner.shutdown()
    }

    @Test
    fun anotherStartJoinsAndOldDisconnectCannotCancelIt() = runTest {
        var opens = 0
        var closes = 0
        val owner = owner(preparationForTest { Result.success(Unit) }, LinkOpener {
            opens++
            try { awaitCancellation() } finally { closes++ }
        })
        val first = start()
        owner.submit(first)
        runCurrent()
        owner.submit(start())
        owner.submit(SessionCommand.Disconnect(SessionOrigin.DASHBOARD, 3, first.attempt))
        runCurrent()
        assertEquals(1, opens)
        assertEquals(0, closes)
        owner.shutdown()
        owner.shutdown()
        assertEquals(1, closes)
        assertEquals(SabSessionState.Disconnected, owner.state.value)
    }

    @Test
    fun retryWaitsForPresenceAndStopCancelsTheTimer() = runTest {
        val attempts = mutableListOf<Long>()
        val owner = owner(preparationForTest { Result.success(Unit) }, LinkOpener {
            attempts.add(testScheduler.currentTime)
            Result.failure(IllegalStateException())
        })
        owner.submit(start())
        runCurrent()
        advanceTimeBy(7.seconds)
        runCurrent()
        assertEquals(listOf(0L, 2000L, 7000L), attempts)
        owner.submit(SessionCommand.Disconnect(SessionOrigin.DASHBOARD, 2))
        advanceUntilIdle()
        assertEquals(3, attempts.size)
        assertEquals(SabSessionState.Disconnected, owner.state.value)
        owner.shutdown()
    }

    @Test
    fun retryBudgetIsFiniteAndNeedsContinuousPresence() = runTest {
        val present = MutableStateFlow(true)
        val attempts = mutableListOf<Long>()
        fun ownerWith(presence: VehiclePresence) = owner(preparationForTest { Result.success(Unit) }, LinkOpener {
            attempts.add(testScheduler.currentTime)
            Result.failure(IllegalStateException())
        }, presence)

        val linked = ownerWith(VehiclePresence { present })
        linked.submit(start())
        advanceUntilIdle()
        assertEquals(listOf(0L, 2000L, 7000L, 17000L), attempts)
        assertIs<SabSessionState.Error>(linked.state.value)
        linked.shutdown()

        val unknown = ownerWith(VehiclePresence.Unknown)
        unknown.submit(start())
        advanceUntilIdle()
        assertEquals(5, attempts.size)
        assertIs<SabSessionState.Error>(unknown.state.value)
        unknown.shutdown()

        val lost = ownerWith(VehiclePresence { present })
        lost.submit(start())
        runCurrent()
        present.value = false
        advanceUntilIdle()
        assertEquals(6, attempts.size)
        assertIs<SabSessionState.Error>(lost.state.value)
        lost.shutdown()

        present.value = true
        val stopped = ownerWith(VehiclePresence { present })
        stopped.submit(start())
        runCurrent()
        assertEquals(ConnectionStep.WAITING_TO_RETRY, assertIs<SabSessionState.Connecting>(stopped.state.value).step)
        stopped.shutdown()
        stopped.submit(start())
        advanceUntilIdle()
        assertEquals(7, attempts.size)
        assertEquals(SabSessionState.Disconnected, stopped.state.value)
    }

    @Test
    fun cleanupIsBoundedReverseOrderedAndIdempotent() = runTest {
        val actions = mutableListOf<String>()
        val session = SabSession(
            id = 1, macAddress = "synthetic", origin = SessionOrigin.SCANNER,
            parent = coroutineContext, stallThreshold = null, onCloseRequested = { _, _ -> },
            closeActionTimeout = 1.seconds
        )
        session.onClose("link") { actions += "link" }
        session.onClose("participant") { actions += "participant"; awaitCancellation() }
        session.onCloseOnce("cancel") { actions += "cancel" }
        session.onCloseOnce("cancel") { actions += "duplicate" }
        session.close(CloseReason.LINK_LOST)
        session.close(CloseReason.DISCONNECT)
        assertEquals(listOf("cancel", "participant", "link"), actions)
        assertEquals(1000L, testScheduler.currentTime)
    }

    @Test
    fun separateWriteLimitsAndPortableIdentifiers() {
        val limits = WriteLimits(512, 244)
        assertTrue(limits.permits(245, true))
        assertFalse(limits.permits(245, false))
        assertTrue(limits.permits(244, false))
        assertFalse(limits.permits(-1, false))
        assertFalse(limits.permits(513, true))
        assertEquals("d2e23443-f1ad-4293-a70b-a9fd163f7b00", GattIds.CHAR_DATA_COMM_CONTROL_POINT.toString())
    }

    private fun start() = SessionCommand.Start("synthetic", SessionOrigin.SCANNER, 1, SessionAttemptId.next())
    private fun TestScope.owner(
        preparation: LinkPreparation, opener: LinkOpener,
        presence: VehiclePresence = VehiclePresence { MutableStateFlow(true) }
    ) =
        SabSessionController(preparation, opener, object : SessionPipeline {
            override suspend fun open(session: SabSession, transport: GattTransport, report: (ConnectionStep) -> Unit): SabSessionState.Connected =
                error("unexpected pipeline")
            override fun announceOpened(session: SabSession) = Unit
            override fun announceClosing(session: SabSession) = Unit
        }, emptyList(), coroutineContext, null, ReconnectPolicy.DEFAULT, presence, { false })
}
