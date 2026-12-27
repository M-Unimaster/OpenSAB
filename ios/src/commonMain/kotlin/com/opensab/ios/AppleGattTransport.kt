package com.opensab.ios

import com.opensab.sab.protocol.input.FunctionNotificationParser
import com.opensab.sab.protocol.input.HandlebarEvent
import com.opensab.sab.session.input.ScreenGrant
import com.opensab.sab.session.input.ScreenHold
import com.opensab.sab.session.input.ScreenOwnership
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import com.opensab.sab.session.ble.BleConnectionState
import com.opensab.sab.session.ble.BleDisconnectedException
import com.opensab.sab.session.ble.GattCharacteristicNotFoundException
import com.opensab.sab.session.ble.GattId
import com.opensab.sab.session.ble.GattIds
import com.opensab.sab.session.ble.GattTransport
import com.opensab.sab.session.ble.WriteLimits
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One explicitly selected, already discovered peripheral. All calls and callbacks run on
 * the main actor. Never reuse a port across links. close() also releases the listener.
 */
interface AppleLinkPort {
    /** Reject a second owner synchronously with listener.disconnected(). Keep the first owner. */
    fun attach(listener: AppleLinkListener)
    fun read(token: Long, channel: String)
    fun subscribe(token: Long, channel: String)
    fun write(token: Long, channel: String, payload: ByteArray, withResponse: Boolean)
    fun close()
}

interface AppleLinkListener {
    /** Read value, written bytes, or empty bytes once the native subscription is confirmed. */
    fun completed(token: Long, bytes: ByteArray)
    fun failed(token: Long)
    fun notification(channel: String, bytes: ByteArray)
    fun disconnected()
}

/** Follows a menu draw through the command mutex and the GATT queue, before physical dispatch. */
internal class DrawPermit(val hold: ScreenHold) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<DrawPermit>
}

internal class AppleGattTransport private constructor(
    private val port: AppleLinkPort,
    override val writeLimits: WriteLimits,
    private val dispatcher: CoroutineDispatcher
) : GattTransport, AppleLinkListener {
    companion object {
        suspend fun attach(
            port: AppleLinkPort,
            withResponse: Int,
            withoutResponse: Int,
            dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
        ): AppleGattTransport {
            val link = AppleGattTransport(port, WriteLimits(withResponse, withoutResponse), dispatcher)
            try {
                withContext(dispatcher) {
                    port.attach(link)
                    link.attaching = false
                }
                return link
            } catch (error: Throwable) {
                // Cancellation can prevent dispatcher entry altogether. Only a
                // completed attach may retire this port on the return dispatch.
                if (!link.attaching) link.disconnect()
                throw error
            }
        }
    }

    // Unknown. CoreBluetooth provides per-kind payload budgets, never an ATT MTU.
    override val negotiatedMtu = 0
    override val supportsMtuRequest = false
    override suspend fun requestMtu(mtu: Int): Result<Int> =
        Result.failure(UnsupportedOperationException("The system negotiates MTU"))

    private var attaching = true
    private val state = MutableStateFlow<BleConnectionState>(BleConnectionState.Connected(negotiatedMtu))
    override val connectionState = state.asStateFlow()
    private val closed get() = state.value == BleConnectionState.Disconnected
    private val catalog = ChannelCatalog()
    // Raw notifications can arrive before the dispatcher resumes from its inbox.
    private var received = ScreenOwnership()
    private val serial = Mutex()
    private var sequence = 0L
    private var pending: Pending? = null
    private val observers = mutableMapOf<String, Observer>()

    private class Observer {
        val inbox = Channel<ByteArray>(64)
        var armed = false
    }

    private class Pending(val token: Long, val observer: Observer?) {
        val result = CompletableDeferred<Result<ByteArray>>()
    }

    override suspend fun writeCharacteristic(
        serviceUuid: GattId,
        characteristicUuid: GattId,
        payload: ByteArray,
        withResponse: Boolean
    ): Result<ByteArray> {
        val channel = catalog.channel(serviceUuid.toString(), characteristicUuid.toString())
            ?: return Result.failure(GattCharacteristicNotFoundException(characteristicUuid))
        if (payload.isEmpty() || !writeLimits.permits(payload.size, withResponse)) {
            return Result.failure(IllegalArgumentException("Invalid write length"))
        }
        val snapshot = payload.copyOf()
        val menu = channel == "control" && snapshot.first().toInt() == 1
        return execute(menu = menu) { port.write(it, channel, snapshot, withResponse) }
    }

    override suspend fun readCharacteristic(
        serviceUuid: GattId,
        characteristicUuid: GattId
    ): Result<ByteArray> {
        val channel = catalog.channel(serviceUuid.toString(), characteristicUuid.toString())
            ?: return Result.failure(GattCharacteristicNotFoundException(characteristicUuid))
        return execute { port.read(it, channel) }
    }

    // Cancellation while waiting for the mutex is harmless. Once issued, CoreBluetooth
    // cannot cancel one operation in isolation, so retire the link before releasing the lock.
    private suspend fun execute(observer: Observer? = null, menu: Boolean = false, issue: (Long) -> Unit): Result<ByteArray> =
        withContext(dispatcher) {
            serial.withLock {
                currentCoroutineContext().ensureActive()
                if (closed) return@withLock Result.failure(BleDisconnectedException())
                if (menu && (received.hold.grant != ScreenGrant.CONFIRMED ||
                        currentCoroutineContext()[DrawPermit]?.hold != received.hold)) {
                    return@withLock Result.failure(IllegalStateException("Display grant expired"))
                }
                val request = Pending(++sequence, observer)
                pending = request
                try {
                    issue(request.token)
                    withTimeoutOrNull(GattIds.OPERATION_TIMEOUT) { request.result.await() }
                        ?: run {
                            retire()
                            Result.failure(BleDisconnectedException("Native operation timed out"))
                        }
                } finally {
                    if (pending === request) retire()
                }
            }
        }

    override fun observeNotifications(
        serviceUuid: GattId,
        characteristicUuid: GattId,
        onSubscriptionArmed: (suspend () -> Unit)?
    ): Flow<ByteArray> = flow {
        val channel = catalog.channel(serviceUuid.toString(), characteristicUuid.toString())
            ?: throw GattCharacteristicNotFoundException(characteristicUuid)
        val observer = Observer()
        try {
            withContext(dispatcher) {
                if (closed) throw BleDisconnectedException()
                check(channel !in observers) { "A collector already owns this channel" }
                observers[channel] = observer
                execute(observer) { port.subscribe(it, channel) }.getOrThrow()
            }
            // The shared gateway checks the collecting Job's identity here. Never call
            // this inside withContext or in a separate callbackFlow producer.
            if (closed) throw BleDisconnectedException()
            onSubscriptionArmed?.invoke()
            for (bytes in observer.inbox) {
                if (closed) throw BleDisconnectedException()
                emit(bytes)
            }
        } finally {
            withContext(NonCancellable + dispatcher) {
                if (observers[channel] === observer) observers.remove(channel)
                observer.inbox.cancel()
            }
        }
    }

    override fun completed(token: Long, bytes: ByteArray) {
        val current = pending?.takeIf { it.token == token } ?: return
        pending = null
        // Admit the first packet immediately after the native ack, even before await resumes.
        current.observer?.armed = true
        current.result.complete(Result.success(bytes.copyOf()))
    }

    override fun failed(token: Long) {
        val current = pending?.takeIf { it.token == token } ?: return
        pending = null
        current.result.complete(Result.failure(IllegalStateException("Native GATT operation failed")))
    }

    override fun notification(channel: String, bytes: ByteArray) {
        val observer = observers[channel]?.takeIf { it.armed } ?: return
        if (channel == "input") {
            val event = FunctionNotificationParser.parse(bytes)
            if (event is HandlebarEvent.ModeChanged) received = received.onMode(event.mode)
        }
        // A gap can lose a mode change or command receipt. Fail closed on sustained overload.
        if (observer.inbox.trySend(bytes.copyOf()).isFailure) retire()
    }

    override fun disconnected() {
        // A synchronous rejection never owned the port. Calling close here would
        // retire the other session, including any outstanding read or subscription.
        if (attaching) state.value = BleConnectionState.Disconnected else retire()
    }

    override suspend fun disconnect() = withContext(NonCancellable + dispatcher) { retire() }

    private fun retire() {
        if (closed) return
        state.value = BleConnectionState.Disconnected
        val current = pending
        pending = null
        val streams = observers.values.toList()
        observers.clear()
        port.close()
        current?.result?.complete(Result.failure(BleDisconnectedException()))
        streams.forEach { it.inbox.close(BleDisconnectedException()) }
    }
}
