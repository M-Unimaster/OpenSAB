package com.opensab.ios

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class SessionPreviewTest {
    @Test
    fun onlyTheSharedOwnerCanReachTheSimulatedLink() = runTest {
        val preview = SessionPreview(StandardTestDispatcher(testScheduler))
        val seen = mutableListOf<PreviewState>()
        preview.observe { seen += it }
        preview.grant()
        preview.start()
        preview.start()
        preview.grant()
        assertEquals(listOf(PreviewState.STOPPED, PreviewState.STARTING), seen)
        runCurrent()
        preview.grant()
        preview.grant()
        preview.releaseScreen()
        preview.grant()
        preview.stop()
        preview.stop()
        preview.releaseScreen()
        preview.start()
        runCurrent()
        assertEquals(
            listOf(
                PreviewState.STOPPED, PreviewState.STARTING, PreviewState.HONDA,
                PreviewState.DISPLAY, PreviewState.HONDA, PreviewState.DISPLAY,
                PreviewState.STOPPING, PreviewState.STOPPED
            ),
            seen
        )
        preview.start()
        runCurrent()
        assertEquals(PreviewState.HONDA, seen.last())
        preview.observe(null)
        preview.stop()
        runCurrent()
        assertEquals(PreviewState.HONDA, seen.last())
        preview.observe { seen += it }
        assertEquals(PreviewState.STOPPED, seen.last())
    }

    @Test
    fun immediateStopSuppressesLateLinkEvents() = runTest {
        val preview = SessionPreview(StandardTestDispatcher(testScheduler))
        val seen = mutableListOf<PreviewState>()
        preview.observe {
            seen += it
            if (it == PreviewState.STARTING) preview.stop()
        }
        preview.start()
        runCurrent()
        assertEquals(
            listOf(PreviewState.STOPPED, PreviewState.STARTING, PreviewState.STOPPING, PreviewState.STOPPED),
            seen
        )
    }
}
