package com.opensab.ios

import com.opensab.sab.protocol.assignment.FunctionId
import com.opensab.sab.protocol.projection.RequestIdGenerator
import com.opensab.sab.session.SabSession
import com.opensab.sab.session.SessionOrigin
import com.opensab.sab.session.input.DefaultInputDispatcher
import com.opensab.sab.session.projection.DefaultControlPointGateway
import com.opensab.sab.session.projection.DefaultScreenProjector
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class StationaryPagesTest {
    private class Port : AppleLinkPort {
        lateinit var listener: AppleLinkListener
        lateinit var transport: AppleGattTransport
        var waiting = false
        val frames = mutableListOf<ByteArray>()
        override fun attach(listener: AppleLinkListener) { this.listener = listener }
        override fun close() = Unit
        override fun read(token: Long, channel: String): Unit = error("Unexpected read")
        override fun subscribe(token: Long, channel: String) = listener.completed(token, byteArrayOf())
        override fun write(token: Long, channel: String, payload: ByteArray, withResponse: Boolean) {
            check(channel == "control" && !withResponse)
            if (payload[0].toInt() == 10) {
                waiting = true
                listener.completed(token, payload)
                return
            }
            check(payload[0].toInt() == 1)
            frames.add(payload)
            listener.completed(token, payload)
        }

        fun key(code: Int) = listener.notification("input", byteArrayOf(code.toByte()))
        fun receipt(index: Int, status: Byte = 1) =
            listener.notification("control", byteArrayOf(1, frames[index][1], status))
    }

    private suspend fun TestScope.exercise(block: suspend (Port, DefaultInputDispatcher, StationaryPages) -> Unit) {
        val port = Port()
        val link = AppleGattTransport.attach(port, 512, 244, StandardTestDispatcher(testScheduler))
        port.transport = link
        val session = SabSession(1, "fixture", SessionOrigin.DASHBOARD, backgroundScope.coroutineContext, null, { _, _ -> })
        val ids = RequestIdGenerator()
        val gateway = DefaultControlPointGateway()
        val input = DefaultInputDispatcher(gateway)
        val projector = DefaultScreenProjector(ids, gateway)
        val pages = StationaryPages(input, projector, ids)
        input.startListening(link, session.scope)
        projector.start(link, input.currentMode, session.scope)
        pages.onSessionStarted(session)
        runCurrent()
        try {
            block(port, input, pages)
        } finally {
            pages.onSessionClosing(session)
            assertNull(pages.page.value)
            projector.stop()
            input.stopListening()
            gateway.stop()
            link.disconnect()
            session.scope.cancel()
        }
    }

    @Test
    fun onlyAConfirmedHoldAndPhysicalPageButtonsCanDraw() = runTest {
        exercise { port, input, pages ->
            assertTrue(input.assumeSabMode())
            runCurrent()
            assertTrue(port.frames.isEmpty())
            port.key(9)
            runCurrent()
            assertTrue(port.frames.single().decodeToString().contains("OpenSAB iOS"))
            assertTrue(port.frames.single().decodeToString().contains("Test A"))
            assertNull(pages.page.value)
            port.key(2)
            runCurrent()
            port.receipt(0)
            runCurrent()
            assertEquals(StationaryPages.Outcome(input.screenHold.value, 1), pages.page.value)
            input.injectMirrorPress(FunctionId.NEXT, 1, 1).getOrThrow()
            port.key(4)
            runCurrent()
            assertEquals(1, port.frames.size)
            port.key(2)
            runCurrent()
            assertTrue(port.frames.last().decodeToString().contains("Test B"))
            assertNull(pages.page.value)
            port.receipt(1)
            runCurrent()
            assertEquals(StationaryPages.Outcome(input.screenHold.value, 2), pages.page.value)
            port.key(1)
            runCurrent()
            port.receipt(2)
            runCurrent()
            assertEquals(StationaryPages.Outcome(input.screenHold.value, 1), pages.page.value)
        }
    }

    @Test
    fun aLostHoldInvalidatesInflightReceiptsAndReentryDrawsAfresh() = runTest {
        exercise { port, input, pages ->
            port.key(9)
            runCurrent()
            port.key(10)
            port.key(9)
            runCurrent()
            assertEquals(1, port.frames.size)
            port.receipt(0)
            runCurrent()
            assertNull(pages.page.value)
            assertEquals(2, port.frames.size)
            port.receipt(0)
            runCurrent()
            assertNull(pages.page.value)
            port.receipt(1)
            runCurrent()
            assertEquals(StationaryPages.Outcome(input.screenHold.value, 1), pages.page.value)
            val older = input.screenHold.value
            port.key(10)
            runCurrent()
            assertNull(pages.page.value)
            port.key(9)
            runCurrent()
            assertEquals(3, port.frames.size)
            assertNull(pages.page.value)
            port.receipt(2)
            runCurrent()
            assertEquals(StationaryPages.Outcome(older.copy(losses = older.losses + 1), 1), pages.page.value)
        }
    }

    @Test
    fun queuedMenuCannotUseTheNextGrant() = runTest {
        exercise { port, input, pages ->
            val blocker = launch { input.requestSabMode(port.transport, 42).getOrThrow() }
            runCurrent()
            assertTrue(port.waiting)
            port.key(9)
            runCurrent()
            port.key(10)
            port.key(9)
            runCurrent()
            assertTrue(port.frames.isEmpty())
            port.listener.notification("control", byteArrayOf(10, 42, 1))
            runCurrent()
            blocker.join()
            // Request 1 belonged to the old grant. Only request 2 can reach the peer.
            assertEquals(2, port.frames.single()[1].toInt())
            port.receipt(0)
            runCurrent()
            assertEquals(StationaryPages.Outcome(input.screenHold.value, 1), pages.page.value)
        }
    }

    @Test
    fun noAutomaticRetryAfterRejectionOrTimeout() = runTest {
        exercise { port, input, pages ->
            port.key(9)
            runCurrent()
            port.receipt(0, 12)
            runCurrent()
            assertEquals(StationaryPages.Outcome(input.screenHold.value, 0), pages.page.value)
            port.key(2)
            runCurrent()
            assertEquals(1, port.frames.size)
            port.key(10)
            port.key(9)
            runCurrent()
            assertNull(pages.page.value)
            advanceTimeBy(15_000)
            assertEquals(StationaryPages.Outcome(input.screenHold.value, 0), pages.page.value)
            port.receipt(1)
            port.key(2)
            runCurrent()
            assertEquals(StationaryPages.Outcome(input.screenHold.value, 0), pages.page.value)
            assertEquals(2, port.frames.size)
        }
    }
}
