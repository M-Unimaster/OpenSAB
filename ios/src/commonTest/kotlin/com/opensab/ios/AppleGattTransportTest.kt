package com.opensab.ios

import com.opensab.sab.session.ble.BleConnectionState
import com.opensab.sab.session.ble.BleDisconnectedException
import com.opensab.sab.session.ble.GattCharacteristicNotFoundException
import com.opensab.sab.session.ble.GattIds as Ids
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AppleGattTransportTest {
    private class Port : AppleLinkPort {
        lateinit var listener: AppleLinkListener
        val requests = mutableListOf<String>()
        var token = 0L
        var closes = 0
        var onAttach: () -> Unit = {}
        var lastPayload: ByteArray? = null

        override fun attach(listener: AppleLinkListener) {
            if (::listener.isInitialized && this.listener !== listener) listener.disconnected()
            else this.listener = listener
            onAttach()
        }
        override fun read(token: Long, channel: String) = record(token, "read $channel")
        override fun subscribe(token: Long, channel: String) = record(token, "subscribe $channel")
        override fun write(token: Long, channel: String, payload: ByteArray, withResponse: Boolean) {
            lastPayload = payload
            record(token, "write $channel $withResponse")
        }

        private fun record(token: Long, description: String) {
            this.token = token
            requests += description
        }

        override fun close() {
            closes++
            listener.disconnected() // Reentrant close must be harmless.
        }

        fun complete(bytes: ByteArray = byteArrayOf()) = listener.completed(token, bytes)
    }

    private suspend fun TestScope.attach(port: Port) =
        AppleGattTransport.attach(port, 7, 3, StandardTestDispatcher(testScheduler))

    private suspend fun AppleGattTransport.readSeries() =
        readCharacteristic(Ids.SERVICE_VEHICLE_INFO, Ids.CHAR_SERIES_CODE)

    private fun AppleGattTransport.inputs(armed: suspend () -> Unit = {}) =
        observeNotifications(Ids.SERVICE_DATA_COMM, Ids.CHAR_FUNCTION_NOTIFICATION, armed)

    @Test
    fun cancellationBeforeAttachCannotCloseAnotherOwner() = runTest {
        val port = Port()
        val first = attach(port)
        val contender = launch(start = CoroutineStart.UNDISPATCHED) { attach(port) }
        contender.cancelAndJoin()
        assertSame(first, port.listener)
        assertEquals(0, port.closes)
        val request = async { first.readSeries() }
        runCurrent()
        port.complete(byteArrayOf(1))
        assertContentEquals(byteArrayOf(1), request.await().getOrThrow())
        first.disconnect()
        assertEquals(1, port.closes)
    }

    @Test
    fun cancellationAfterAttachRetiresTheNewOwner() = runTest {
        val port = Port()
        val opening = launch { attach(port) }
        port.onAttach = { opening.cancel() }
        opening.join()
        assertTrue(opening.isCancelled)
        assertEquals(1, port.closes)
    }

    @Test
    fun rejectedAttachCannotRetireAnExistingOwner() = runTest {
        val port = Port()
        val first = attach(port)
        val second = attach(port)
        assertSame(first, port.listener)
        assertEquals(BleConnectionState.Disconnected, second.connectionState.value)
        second.disconnect()
        assertEquals(0, port.closes)
        val request = async { first.readSeries() }
        runCurrent()
        port.complete(byteArrayOf(1))
        assertContentEquals(byteArrayOf(1), request.await().getOrThrow())
        first.disconnect()
        assertEquals(1, port.closes)
    }

    @Test
    fun onlyCatalogPairsAndValidWriteBudgetsReachNativePort() = runTest {
        val port = Port()
        val link = attach(port)
        assertIs<BleConnectionState.Connected>(link.connectionState.value)
        assertFalse(link.supportsMtuRequest)
        assertTrue(link.requestMtu().isFailure)
        assertIs<GattCharacteristicNotFoundException>(
            link.readCharacteristic(Ids.SERVICE_DATA_COMM, Ids.CHAR_SERIES_CODE).exceptionOrNull()
        )
        assertTrue(link.writeCharacteristic(Ids.SERVICE_DFU, Ids.CHAR_DFU_PACKET, byteArrayOf(1)).isFailure)
        suspend fun write(size: Int, response: Boolean) = link.writeCharacteristic(
            Ids.SERVICE_DATA_COMM, Ids.CHAR_DATA_COMM_CONTROL_POINT, ByteArray(size), response
        )
        assertTrue(write(0, false).isFailure)
        assertTrue(write(4, false).isFailure)
        assertTrue(write(8, true).isFailure)
        assertTrue(port.requests.isEmpty())
        assertTrue(link.writeCharacteristic(
            Ids.SERVICE_DATA_COMM, Ids.CHAR_DATA_COMM_CONTROL_POINT, byteArrayOf(1, 2, 3), false
        ).isFailure)
        assertTrue(port.requests.isEmpty())
        val bytes = byteArrayOf(10, 2, 3)
        val result = async {
            link.writeCharacteristic(Ids.SERVICE_DATA_COMM, Ids.CHAR_DATA_COMM_CONTROL_POINT, bytes, false)
        }
        runCurrent()
        bytes[1] = 9
        assertEquals(listOf("write control false"), port.requests)
        assertContentEquals(byteArrayOf(10, 2, 3), port.lastPayload)
        port.complete(port.lastPayload!!)
        port.lastPayload!![0] = 7
        assertContentEquals(byteArrayOf(10, 2, 3), result.await().getOrThrow())
        link.disconnect()
    }

    @Test
    fun serializedOperationsIgnoreWrongAndDuplicateTokens() = runTest {
        val port = Port()
        val link = attach(port)
        val one = async { link.readSeries() }
        val two = async { link.readCharacteristic(Ids.SERVICE_DFU, Ids.CHAR_DFU_FIRMWARE_VERSION) }
        runCurrent()
        val firstToken = port.token
        assertEquals(listOf("read series"), port.requests)
        port.listener.failed(firstToken + 1)
        runCurrent()
        assertFalse(one.isCompleted)
        port.complete(byteArrayOf(3))
        runCurrent()
        assertContentEquals(byteArrayOf(3), one.await().getOrThrow())
        assertEquals(listOf("read series", "read firmware"), port.requests)
        port.listener.completed(firstToken, byteArrayOf(99))
        runCurrent()
        assertFalse(two.isCompleted)
        port.listener.failed(port.token)
        assertTrue(two.await().isFailure)
        assertIs<BleConnectionState.Connected>(link.connectionState.value)
        link.disconnect()
    }

    @Test
    fun onlyCancellingIssuedOperationsRetiresLink() = runTest {
        val port = Port()
        val link = attach(port)
        val active = async { link.readSeries() }
        val cancelled = async { link.readSeries() }
        val queued = async { link.readSeries() }
        runCurrent()
        cancelled.cancelAndJoin()
        assertEquals(0, port.closes)
        active.cancelAndJoin()
        assertIs<BleDisconnectedException>(queued.await().exceptionOrNull())
        port.complete()
        assertIs<BleDisconnectedException>(link.readSeries().exceptionOrNull())
        assertEquals(listOf("read series"), port.requests)
        link.disconnect()
        assertEquals(1, port.closes)
    }

    @Test
    fun missingCallbackExpiresAndClosesPort() = runTest {
        val port = Port()
        val link = attach(port)
        assertIs<BleDisconnectedException>(link.readSeries().exceptionOrNull())
        assertEquals(Ids.OPERATION_TIMEOUT.inWholeMilliseconds, testScheduler.currentTime)
        assertEquals(BleConnectionState.Disconnected, link.connectionState.value)
        assertEquals(1, port.closes)
    }

    @Test
    fun confirmedSubscriptionPreservesOwnerAndFirstPacket() = runTest {
        val port = Port()
        val link = attach(port)
        var armed = false
        val stream = async {
            val owner = currentCoroutineContext()[Job]
            link.inputs {
                assertSame(owner, currentCoroutineContext()[Job])
                armed = true
            }.take(2).toList()
        }
        runCurrent()
        assertEquals(listOf("subscribe input"), port.requests)
        port.listener.notification("input", byteArrayOf(0))
        assertFalse(armed)
        port.complete()
        val bytes = byteArrayOf(1)
        port.listener.notification("input", bytes)
        bytes[0] = 2
        port.listener.notification("control", byteArrayOf(3))
        port.listener.notification("input", bytes)
        assertEquals(listOf(1, 2), stream.await().map { it.single().toInt() })
        assertTrue(armed)
        assertEquals(0, port.closes)
        link.disconnect()
    }

    @Test
    fun secondCollectorCannotStealSubscriptionAndNewOwnerRequiresItsOwnAck() = runTest {
        val port = Port()
        val link = attach(port)
        val first = async { link.inputs().first() }
        runCurrent()
        port.complete()
        runCurrent()
        assertFailsWith<IllegalStateException> { link.inputs().first() }
        port.listener.notification("input", byteArrayOf(1))
        assertContentEquals(byteArrayOf(1), first.await())
        val oldToken = port.token
        val second = async { link.inputs().first() }
        runCurrent()
        assertEquals(listOf("subscribe input", "subscribe input"), port.requests)
        port.listener.completed(oldToken, byteArrayOf())
        port.listener.notification("input", byteArrayOf(2))
        port.complete()
        port.listener.notification("input", byteArrayOf(3))
        assertContentEquals(byteArrayOf(3), second.await())
        link.disconnect()
    }

    @Test
    fun deniedSubscriptionCannotArm() = runTest {
        val port = Port()
        val link = attach(port)
        var armed = false
        val stream = launch {
            assertFailsWith<IllegalStateException> { link.inputs { armed = true }.first() }
        }
        runCurrent()
        port.listener.failed(port.token)
        stream.join()
        assertFalse(armed)
        link.disconnect()
    }

    @Test
    fun lossFailsPendingOperationAndExistingStreamOnce() = runTest {
        val port = Port()
        val link = attach(port)
        val stream = launch { assertFailsWith<BleDisconnectedException> { link.inputs().first() } }
        runCurrent()
        port.complete()
        runCurrent()
        val read = async { link.readSeries() }
        runCurrent()
        port.listener.disconnected()
        port.listener.notification("input", byteArrayOf(7))
        port.complete()
        assertIs<BleDisconnectedException>(read.await().exceptionOrNull())
        stream.join()
        assertEquals(1, port.closes)
    }

    @Test
    fun overflowNeverSilentlyDropsInput() = runTest {
        val port = Port()
        val link = attach(port)
        val stream = launch { assertFailsWith<BleDisconnectedException> { link.inputs().first() } }
        runCurrent()
        port.complete()
        repeat(100) { port.listener.notification("input", byteArrayOf(1)) }
        stream.join()
        assertEquals(BleConnectionState.Disconnected, link.connectionState.value)
        assertEquals(1, port.closes)
    }
}
