package com.opensab.sab.session.projection

import com.opensab.sab.protocol.assignment.ColorId
import com.opensab.sab.protocol.input.DashboardMode
import com.opensab.sab.protocol.projection.ActiveIndicator
import com.opensab.sab.protocol.projection.IconId
import com.opensab.sab.protocol.projection.ProjectionFrame
import com.opensab.sab.protocol.projection.RequestIdGenerator
import com.opensab.sab.session.projection.SharedControlPointTest.FakeControlPoint
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SharedProjectionTest {
    @Test
    fun theSameScreenMustBeWrittenAgainAfterReturningFromHonda() = runTest {
        val gateway = DefaultControlPointGateway()
        val link = FakeControlPoint()
        val mode = MutableStateFlow(DashboardMode.SAB_MODE)
        val projector = DefaultScreenProjector(RequestIdGenerator(), gateway)
        projector.start(link, mode, backgroundScope)
        runCurrent()
        val menu = ProjectionFrame.MenuScreen(
            requestId = 1,
            headerBgColorId = ColorId.PURE_BLACK,
            headerText = "Menu",
            headerTextColorId = ColorId.PURE_WHITE,
            bodyBgColorId = ColorId.PURE_BLACK,
            upActionIconId = IconId.IC_NONE,
            upActionIconTintColorId = null,
            downActionIconId = IconId.IC_NONE,
            downActionIconTintColorId = null,
            leftActionIconId = IconId.IC_NONE,
            leftActionIconTintColorId = null,
            rightActionIconId = IconId.IC_NONE,
            rightActionIconTintColorId = null,
            contentIconId = IconId.IC_NONE,
            contentIconTintColorId = null,
            contentTextLine1 = "Music",
            contentTextColorIdLine1 = ColorId.PURE_WHITE,
            contentTextLine2 = null,
            contentTextColorIdLine2 = null
        )
        suspend fun draw(id: Int) = projector.updateBaseScreen(menu.copy(requestId = id)).getOrThrow()
        val first = async { draw(1) }
        runCurrent()
        link.replies.send(byteArrayOf(1, 1, 1))
        assertEquals(1, first.await().requestId)
        assertEquals(1, draw(2).requestId)
        mode.value = DashboardMode.HU_MODE
        runCurrent()
        mode.value = DashboardMode.SAB_MODE
        runCurrent()
        val redraw = async { draw(3) }
        runCurrent()
        // The receipt belongs to the previous grant. It cannot confirm this page for the new one.
        mode.value = DashboardMode.HU_MODE
        runCurrent()
        mode.value = DashboardMode.SAB_MODE
        runCurrent()
        link.replies.send(byteArrayOf(1, 3, 1))
        assertEquals(3, redraw.await().requestId)
        val fresh = async { draw(4) }
        runCurrent()
        assertEquals(listOf(1, 3, 4), link.writes)
        link.replies.send(byteArrayOf(1, 4, 1))
        assertEquals(4, fresh.await().requestId)
        projector.stop()
        gateway.stop()
    }

    @Test
    fun failedIndicatorWriteRetriesTheCombinedMaskThenSkipsDuplicates() = runTest {
        val gateway = DefaultControlPointGateway()
        val link = FakeControlPoint()
        val projector = DefaultScreenProjector(RequestIdGenerator(), gateway)
        projector.start(link, MutableStateFlow(DashboardMode.SAB_MODE), backgroundScope)
        runCurrent()
        val publisher = ActiveIndicatorsPublisher(projector)
        val music = async { publisher.set(ActiveIndicator.MUSIC, true) }
        val navigation = async { publisher.set(ActiveIndicator.NAVIGATION, true) }
        runCurrent()
        assertEquals(listOf(4), link.masks)
        link.replies.send(byteArrayOf(3, 1, 1))
        music.await()
        runCurrent()
        assertEquals(listOf(4, 6), link.masks)
        link.replies.send(byteArrayOf(3, 2, 12))
        navigation.await()
        val retry = async { publisher.set(ActiveIndicator.NAVIGATION, true) }
        runCurrent()
        link.replies.send(byteArrayOf(3, 3, 1))
        retry.await()
        publisher.set(ActiveIndicator.MUSIC, true)
        assertEquals(listOf(4, 6, 6), link.masks)
        assertEquals(6, publisher.mask)
        publisher.clear()
        assertTrue(publisher.state.value.isEmpty())
        assertEquals(0, publisher.mask)
        projector.stop()
        gateway.stop()
    }
}
