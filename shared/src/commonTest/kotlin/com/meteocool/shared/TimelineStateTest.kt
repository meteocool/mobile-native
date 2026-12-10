package com.meteocool.shared

import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.RadarFrames
import com.meteocool.shared.timeline.TimelineState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TimelineStateTest {
    private fun frame(step: Long, forecast: Boolean = false) = RadarFrame(step, "t$step", step, forecast)

    private val frames = RadarFrames(listOf(frame(100), frame(200), frame(300, forecast = true)))

    @Test
    fun `without a selection the newest observation is shown`() = runTest {
        val timeline = TimelineState(backgroundScope)
        timeline.setFrames(frames)
        runCurrent()
        assertEquals(200L, timeline.shown.value?.step)
        timeline.select(300)
        runCurrent()
        assertEquals(300L, timeline.shown.value?.step)
    }

    @Test
    fun `playing steps through the frames and wraps`() = runTest {
        val timeline = TimelineState(backgroundScope)
        timeline.setFrames(frames)
        runCurrent()
        timeline.play()
        runCurrent()
        assertTrue(timeline.playing.value)
        assertEquals(300L, timeline.selectedStep.value)
        advanceTimeBy(TimelineState.LAST_FRAME_MS + 1)
        assertEquals(100L, timeline.selectedStep.value)
        advanceTimeBy(TimelineState.FRAME_MS + 1)
        assertEquals(200L, timeline.selectedStep.value)
    }

    @Test
    fun `selecting a step stops playback`() = runTest {
        val timeline = TimelineState(backgroundScope)
        timeline.setFrames(frames)
        runCurrent()
        timeline.play()
        timeline.select(100)
        assertFalse(timeline.playing.value)
        advanceTimeBy(5_000)
        assertEquals(100L, timeline.selectedStep.value)
    }

    @Test
    fun `play does nothing without frames`() = runTest {
        val timeline = TimelineState(backgroundScope)
        timeline.play()
        assertFalse(timeline.playing.value)
    }
}
