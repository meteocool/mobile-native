package com.meteocool.shared

import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.RadarFrames
import com.meteocool.shared.timeline.TimelineState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
    fun `playing from the last frame wraps to the first and keeps going`() = runTest {
        val timeline = TimelineState(backgroundScope)
        timeline.setFrames(frames)
        timeline.select(300)
        runCurrent()
        timeline.play()
        runCurrent()
        assertEquals(100L, timeline.selectedStep.value)
        advanceTimeBy(TimelineState.FRAME_MS + 1)
        assertEquals(200L, timeline.selectedStep.value)
        advanceTimeBy(TimelineState.FRAME_MS + 1)
        assertEquals(300L, timeline.selectedStep.value)
        advanceTimeBy(TimelineState.LAST_FRAME_MS + 1)
        assertEquals(100L, timeline.selectedStep.value)
        assertTrue(timeline.playing.value)
    }

    @Test
    fun `a wrap lands on the first frame playback runs from - not on older ones`() = runTest {
        val timeline = TimelineState(backgroundScope)
        timeline.setFrames(RadarFrames(listOf(frame(100), frame(200), frame(300), frame(400, forecast = true))))
        timeline.setPlayFrom(300)
        timeline.select(400)
        runCurrent()
        val loads = mutableListOf<Long>()
        timeline.setLoader { loads += it.step }
        timeline.play()
        runCurrent()
        assertEquals(300L, timeline.selectedStep.value)
        advanceTimeBy(TimelineState.FRAME_MS + 1)
        assertEquals(400L, timeline.selectedStep.value)
        advanceTimeBy(TimelineState.LAST_FRAME_MS + 1)
        assertEquals(300L, timeline.selectedStep.value)
        // The frame prefetched while the last one holds is the one the wrap goes to.
        assertEquals(listOf(400L, 300L, 400L), loads)
    }

    @Test
    fun `the next index wraps to the play start and skips frames before it`() {
        val list = listOf(frame(100), frame(200), frame(300), frame(400))
        assertEquals(0, TimelineState.nextIndex(list, 400, null))
        assertEquals(2, TimelineState.nextIndex(list, 400, 300))
        assertEquals(2, TimelineState.nextIndex(list, 100, 300))
        assertEquals(3, TimelineState.nextIndex(list, 300, 300))
        assertEquals(1, TimelineState.nextIndex(list, 100, null))
        // An unknown current frame, or a start past every frame, plays from the beginning.
        assertEquals(2, TimelineState.nextIndex(list, null, 250))
        assertEquals(0, TimelineState.nextIndex(list, 400, 500))
    }

    @Test
    fun `frames preload nearest the needle first - the later one first on a tie`() {
        val list = listOf(frame(100), frame(200), frame(300), frame(400), frame(500))
        assertEquals(listOf(300L, 400L, 200L, 500L, 100L), TimelineState.preloadOrder(list, 300).map { it.step })
        assertEquals(listOf(300L, 200L, 400L, 100L, 500L), TimelineState.preloadOrder(list, 250).map { it.step })
    }

    @Test
    fun `a play start on the last frame plays from the beginning instead of standing still`() {
        val list = listOf(frame(100), frame(200), frame(300), frame(400))
        assertEquals(0, TimelineState.nextIndex(list, 400, 400))
        assertEquals(1, TimelineState.nextIndex(list, 100, 400))
        assertEquals(0, TimelineState.nextIndex(listOf(frame(100)), 100, 100))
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

    @Test
    fun `playback waits for the next frame to load`() = runTest {
        val timeline = TimelineState(backgroundScope)
        timeline.setFrames(frames)
        runCurrent()
        val asked = mutableListOf<Long>()
        timeline.setLoader { frame ->
            asked += frame.step
            delay(if (frame.step == 100L) 3_000 else 0)
        }
        timeline.play()
        runCurrent()
        assertEquals(300L, timeline.selectedStep.value)
        assertEquals(listOf(100L), asked, "the frame after the one on show loads while it holds")

        // The hold is over, but frame 100 is still loading.
        advanceTimeBy(TimelineState.LAST_FRAME_MS + 1)
        assertEquals(300L, timeline.selectedStep.value)
        advanceTimeBy(3_000 - TimelineState.LAST_FRAME_MS)
        assertEquals(100L, timeline.selectedStep.value)
        assertEquals(listOf(100L, 200L), asked)

        // A load faster than the hold keeps the clock.
        advanceTimeBy(TimelineState.FRAME_MS + 1)
        assertEquals(200L, timeline.selectedStep.value)
    }

    @Test
    fun `when scrubbing is set then it is on until cleared`() = runTest {
        val timeline = TimelineState(backgroundScope)
        assertFalse(timeline.scrubbing.value)
        timeline.setScrubbing(true)
        assertTrue(timeline.scrubbing.value)
        timeline.setScrubbing(false)
        assertFalse(timeline.scrubbing.value)
    }

    @Test
    fun `when play starts under a finger then scrubbing ends`() = runTest {
        val timeline = TimelineState(backgroundScope)
        timeline.setFrames(frames)
        runCurrent()
        timeline.setScrubbing(true)
        timeline.play()
        runCurrent()
        assertTrue(timeline.playing.value)
        assertFalse(timeline.scrubbing.value)
    }

    @Test
    fun `when a play start is set then it can be read back`() = runTest {
        val timeline = TimelineState(backgroundScope)
        assertEquals(null, timeline.playFrom)
        timeline.setPlayFrom(200)
        assertEquals(200L, timeline.playFrom)
    }
}
