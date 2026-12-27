package com.opensab.ios

import com.opensab.sab.protocol.assignment.ColorId
import com.opensab.sab.protocol.assignment.FunctionId
import com.opensab.sab.protocol.input.HandlebarEvent
import com.opensab.sab.protocol.input.InputSource
import com.opensab.sab.protocol.projection.IconId
import com.opensab.sab.protocol.projection.ProjectionFrame
import com.opensab.sab.protocol.projection.RequestIdGenerator
import com.opensab.sab.session.SabSession
import com.opensab.sab.session.SessionParticipant
import com.opensab.sab.session.input.InputDispatcher
import com.opensab.sab.session.input.ScreenGrant
import com.opensab.sab.session.input.ScreenHold
import com.opensab.sab.session.projection.ScreenProjector
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** One stationary test per session. A receipt proves acceptance only, never actual TFT output. */
internal class StationaryPages(
    private val input: InputDispatcher,
    private val projector: ScreenProjector,
    private val ids: RequestIdGenerator
) : SessionParticipant {
    override val name = "stationary-pages"
    /** The hold that issued the frame. 0 = failed, 1 = Test A, 2 = Test B. */
    internal data class Outcome(val hold: ScreenHold, val number: Int)

    private val outcome = MutableStateFlow<Outcome?>(null)
    /** Null while inactive or awaiting a receipt. Consumers must match the current hold. */
    val page: StateFlow<Outcome?> = outcome.asStateFlow()
    private var owner: SabSession? = null
    private var worker: Job? = null

    private data class Draw(val hold: ScreenHold, val number: Int)

    override fun onSessionStarted(session: SabSession) {
        check(owner == null)
        owner = session
        worker = session.scope.launch {
            val draws = Channel<Draw>(Channel.CONFLATED)

            // All three coroutines run on the session's confined dispatcher. Invalidate the
            // page immediately on loss, but do not cancel a write already issued to CoreBluetooth.
            launch {
                input.screenHold.collect { hold ->
                    outcome.value = null
                    if (hold.grant == ScreenGrant.CONFIRMED) draws.send(Draw(hold, 1))
                }
            }
            launch {
                input.events.collect { event ->
                    val current = outcome.value?.takeIf { it.number != 0 } ?: return@collect
                    if (event !is HandlebarEvent.ButtonPressed || event.source != InputSource.HANDLEBAR ||
                        event.functionId != FunctionId.NEXT && event.functionId != FunctionId.PREVIOUS ||
                        input.screenHold.value != current.hold
                    ) return@collect
                    outcome.value = null
                    draws.send(Draw(current.hold, if (current.number == 1) 2 else 1))
                }
            }
            // One writer. A rapid HU -> SAB round trip changes hold.losses even if the
            // intermediate mode is conflated. Never reuse the previous hold's cached receipt.
            for (draw in draws) {
                if (!isActive || session.isClosed || owner !== session) return@launch
                if (draw.hold != input.screenHold.value) continue
                val frame = menu(draw.number)
                projector.invalidateShownBase()
                // Bound queueing plus native operation and gateway receipt waits. No retry.
                val receipt = withTimeoutOrNull(10.seconds) {
                    withContext(DrawPermit(draw.hold)) { projector.updateBaseScreen(frame).getOrNull() }
                }
                if (!isActive || session.isClosed || owner !== session || draw.hold != input.screenHold.value) continue
                val accepted = receipt != null && receipt.isSuccess &&
                    receipt.commandId == frame.commandId && receipt.requestId == frame.requestId
                outcome.value = Outcome(draw.hold, if (accepted) draw.number else 0)
            }
        }
    }

    override fun onSessionClosing(session: SabSession) {
        if (owner !== session) return
        owner = null
        worker?.cancel()
        worker = null
        outcome.value = null
    }

    private fun menu(number: Int) = ProjectionFrame.MenuScreen(
        requestId = ids.nextId(),
        headerBgColorId = ColorId.GREY_DARK,
        headerText = "OpenSAB iOS",
        headerTextColorId = ColorId.PURE_WHITE,
        bodyBgColorId = ColorId.PURE_BLACK,
        upActionIconId = IconId.IC_NONE, upActionIconTintColorId = null,
        downActionIconId = IconId.IC_NONE, downActionIconTintColorId = null,
        leftActionIconId = IconId.IC_NONE, leftActionIconTintColorId = null,
        rightActionIconId = IconId.IC_NONE, rightActionIconTintColorId = null,
        contentIconId = IconId.IC_NONE, contentIconTintColorId = null,
        contentTextLine1 = if (number == 1) "Test A" else "Test B",
        contentTextColorIdLine1 = ColorId.PURE_WHITE,
        contentTextLine2 = null, contentTextColorIdLine2 = null
    )
}
