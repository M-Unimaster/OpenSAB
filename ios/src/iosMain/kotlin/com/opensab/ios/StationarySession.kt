package com.opensab.ios

import com.opensab.sab.protocol.projection.RequestIdGenerator
import com.opensab.sab.session.*
import com.opensab.sab.session.assignment.DefaultAssignmentManager
import com.opensab.sab.session.ble.BleConnectionState
import com.opensab.sab.session.ble.LinkPreparation
import com.opensab.sab.session.crypto.AppleVerification
import com.opensab.sab.session.input.*
import com.opensab.sab.session.projection.DefaultControlPointGateway
import com.opensab.sab.session.projection.DefaultScreenProjector
import com.opensab.sab.session.vehicle.DefaultVehicleInfoReader
import com.opensab.sab.session.vehicle.VehicleCapabilitiesHolder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

enum class PilotState {
    READY, STARTING, VERIFYING, READING, SUBSCRIBING, ASSIGNING, WAITING, HINT, HONDA,
    DRAWING, PAGE_A, PAGE_B, DRAW_FAILED, MISSING, LOCKED, DENIED, FAILED, STOPPING, STOPPED
}

fun interface PilotObserver { fun pilotChanged(state: PilotState) }

/**
 * Main-actor API. A discovered peripheral and its verifier are consumed exactly once.
 * Selection and restoration happen outside this object. Unknown presence never retries.
 * State is advisory. Only the shared session can grant the screen or start projection.
 */
class StationarySession(
    private val port: AppleLinkPort,
    private val verifier: AppleVerifier,
    private val withResponse: Int,
    private val withoutResponse: Int
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var observer: PilotObserver? = null
    private var current = PilotState.READY
    private var owner: SabSessionController? = null
    private var link: AppleGattTransport? = null
    private var terminal = false
    private var failure = PilotState.FAILED
    private var requestAgain: (() -> Unit)? = null

    fun observe(observer: PilotObserver?) {
        this.observer = observer
        observer?.pilotChanged(current)
    }

    private fun publish(next: PilotState) {
        if (next == current) return
        current = next
        observer?.pilotChanged(next)
    }

    fun start() {
        if (terminal || current != PilotState.READY) return
        publish(PilotState.STARTING)
        if (terminal) return
        if (withResponse <= 0 || withoutResponse <= 0) return finish(PilotState.FAILED)
        scope.launch {
            if (terminal) return@launch
            val transport = AppleGattTransport.attach(port, withResponse, withoutResponse)
            link = transport
            if (terminal || transport.connectionState.value !is BleConnectionState.Connected) {
                finish(PilotState.FAILED)
                return@launch
            }
            connect(transport)
        }
    }

    private suspend fun verify(transport: AppleGattTransport): Result<Unit> {
        val reply = VerificationReply()
        val outcome = try {
            verifier.begin(reply)
            withTimeoutOrNull(20.seconds) {
                combine(reply.answerFlow(), transport.connectionState) { result, state ->
                    if (state is BleConnectionState.Disconnected) VerificationOutcome.FAILED else result
                }.filterNotNull().first()
            } ?: VerificationOutcome.FAILED
        } finally {
            reply.answer.cancel()
            verifier.cancel()
        }
        if (outcome == VerificationOutcome.VERIFIED &&
            transport.connectionState.value is BleConnectionState.Connected) return Result.success(Unit)
        failure = when (outcome) {
            VerificationOutcome.MISSING -> PilotState.MISSING
            VerificationOutcome.LOCKED -> PilotState.LOCKED
            VerificationOutcome.DENIED -> PilotState.DENIED
            else -> PilotState.FAILED
        }
        return Result.failure(IllegalStateException("Native verification unavailable"))
    }

    private fun VerificationReply.answerFlow() = flow<VerificationOutcome?> {
        emit(null)
        emit(answer.await())
    }

    private fun connect(transport: AppleGattTransport) {
        val ids = RequestIdGenerator()
        val gateway = DefaultControlPointGateway()
        val input = DefaultInputDispatcher(gateway)
        val projector = DefaultScreenProjector(ids, gateway)
        val pages = StationaryPages(input, projector, ids)
        val hint = MutableStateFlow(false)
        val live = LiveSessionLinkHolder()
        val pipeline = DefaultSessionPipeline(
            AppleVerification { verify(transport) },
            DefaultVehicleInfoReader.stationaryPilot(), DefaultAssignmentManager.strict(),
            input, projector, ids, VehicleCapabilitiesHolder(), gateway,
            SabModeWatchdog(10.seconds), SabModeRetry(), { hint.value = true }, { SabModeFallbacks() },
            activeIndicatorsPublisher = null, ctsServer = null, clockSyncEnabled = { false },
            liveLinkHolder = live, announcer = null, storedProfileResolver = null
        )
        val token = Uuid.random().toString()
        val selected = object : LinkPreparation {
            override suspend fun prepareSelection(peer: String): Result<Unit> =
                if (peer == token && transport.connectionState.value is BleConnectionState.Connected)
                    Result.success(Unit) else Result.failure(IllegalStateException("Selection expired"))
        }
        val controller = SabSessionController(
            selected, LinkOpener { Result.success(transport) }, pipeline, listOf(pages),
            scope.coroutineContext, null, ReconnectPolicy.NONE, VehiclePresence.Unknown, { false }
        )
        owner = controller
        requestAgain = {
            live.current?.session?.scope?.launch {
                if (!terminal && !input.hasGrantedThisSession) {
                    input.requestSabMode(transport, ids.nextId())
                }
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            controller.idle.first()
            finish(if (controller.state.value is SabSessionState.Error) failure else PilotState.STOPPED)
        }
        scope.launch {
            combine(controller.state, input.screenHold, pages.page, hint) { state, hold, page, timedOut ->
                when (state) {
                    SabSessionState.Disconnected, is SabSessionState.Error -> null
                    is SabSessionState.Connecting -> when (state.step) {
                        ConnectionStep.ESTABLISHING_SECURITY -> PilotState.VERIFYING
                        ConnectionStep.READING_VEHICLE_IDENTITY -> PilotState.READING
                        ConnectionStep.ARMING_CHANNELS -> PilotState.SUBSCRIBING
                        ConnectionStep.RUNNING_ASSIGNMENT -> PilotState.ASSIGNING
                        else -> PilotState.STARTING
                    }
                    is SabSessionState.Connected -> when {
                        hold.grant == ScreenGrant.CONFIRMED -> when (page?.takeIf { it.hold == hold }?.number) {
                            1 -> PilotState.PAGE_A
                            2 -> PilotState.PAGE_B
                            0 -> PilotState.DRAW_FAILED
                            else -> PilotState.DRAWING
                        }
                        hold.losses > 0 -> PilotState.HONDA
                        timedOut -> PilotState.HINT
                        else -> PilotState.WAITING
                    }
                }
            }.collect { if (!terminal && it != null) publish(it) }
        }
        controller.submit(SessionCommand.Start(token, SessionOrigin.SCANNER, 1))
    }

    /** One explicit request after the watchdog. A receipt still cannot grant a display. */
    fun retryDisplay(): Boolean {
        if (terminal || current != PilotState.HINT) return false
        val retry = requestAgain ?: return false
        requestAgain = null
        retry()
        return true
    }

    fun stop() = finish(PilotState.STOPPED)

    private fun finish(result: PilotState) {
        if (terminal) return
        terminal = true
        requestAgain = null
        if (result == PilotState.STOPPED) publish(PilotState.STOPPING)
        scope.launch {
            owner?.shutdown()
            owner = null
            link?.disconnect() ?: port.close()
            link = null
            publish(result)
            observer = null
            scope.cancel()
        }
    }
}
