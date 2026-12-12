package com.meteocool.shared

import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.timeline.PreloadWindow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PreloadWindowTest {
    private fun frame(step: Long, tileId: String = "t$step") = RadarFrame(step, tileId, step, step > 500)

    private val frames = listOf(100L, 200, 300, 400, 500, 600).map { frame(it) }

    private fun steps(list: List<RadarFrame>) = list.map { it.step }

    private fun plan(
        at: Long,
        playing: Boolean = true,
        playFrom: Long? = null,
        budget: Long = Long.MAX_VALUE,
        list: List<RadarFrame> = frames,
        sizeOf: (RadarFrame) -> Long = { 10 },
    ) = PreloadWindow.plan(list, at, playing, playFrom, budget, tilesInView = 8, sizeOf = sizeOf)

    @Test
    fun `playing preloads the loop after the shown frame and wraps at the end`() {
        assertEquals(listOf(400L, 500, 600, 100, 200), steps(PreloadWindow.order(frames, 300, true, null)))
        assertEquals(listOf(100L, 200, 300, 400, 500), steps(PreloadWindow.order(frames, 600, true, null)))
    }

    @Test
    fun `playFrom starts the loop and leaves out the frames playback never reaches`() {
        assertEquals(listOf(400L, 500, 600, 200), steps(PreloadWindow.order(frames, 300, true, 200)))
        // From a frame before playFrom the next step is playFrom itself.
        assertEquals(listOf(200L, 300, 400, 500, 600), steps(PreloadWindow.order(frames, 100, true, 200)))
    }

    @Test
    fun `a playFrom on the last frame leaves nothing to play so the loop runs from the start`() {
        assertEquals(listOf(200L, 300, 400, 500, 600), steps(PreloadWindow.order(frames, 100, true, 600)))
    }

    @Test
    fun `an unknown shown step starts at the loop start`() {
        assertEquals(listOf(100L, 200, 300, 400, 500, 600), steps(PreloadWindow.order(frames, 150, true, null)))
    }

    @Test
    fun `paused preloads nearest first and the later frame first on a tie`() {
        assertEquals(listOf(400L, 200, 500, 100, 600), steps(PreloadWindow.order(frames, 300, false, null)))
        assertEquals(listOf(400L, 200, 500, 100), steps(plan(300, playing = false).frames))
    }

    @Test
    fun `paused at an end takes the neighbours on its one side`() {
        assertEquals(listOf(200L, 300, 400, 500), steps(plan(100, playing = false).frames))
    }

    @Test
    fun `the byte budget cuts the window in order without skipping a frame`() {
        val sizes = mapOf(400L to 10L, 500L to 50L, 600L to 10L)
        val cut = plan(300, budget = 30) { sizes[it.step] ?: 10 }
        // 500 does not fit, so 600 and the wrapped frames behind it are not loaded in its place.
        assertEquals(listOf(400L), steps(cut.frames))
        assertEquals(listOf(400L, 500, 600), steps(plan(300, budget = 70) { sizes[it.step] ?: 10 }.frames))
    }

    @Test
    fun `a budget smaller than one frame keeps nothing`() {
        assertTrue(plan(300, budget = 9).frames.isEmpty())
        assertEquals(0, PreloadWindow.fit(budgetBytes = 9, frameBytes = 10))
        assertEquals(3, PreloadWindow.fit(budgetBytes = 35, frameBytes = 10))
    }

    @Test
    fun `a frame replaced by a refresh takes its place in the window with the estimate of an unknown size`() {
        val refreshed = frames.map { if (it.step == 500L) frame(500, "t500-new") else it }
        val known = mapOf("t400" to 10L, "t500" to 999L, "t600" to 10L)
        val result = plan(300, list = refreshed, budget = 100) { known[it.tileId] ?: 20 }
        assertEquals(listOf("t400", "t500-new", "t600", "t100", "t200"), result.frames.map { it.tileId })
        // The old frame is gone from the window: its big size does not follow the step.
        assertTrue(result.frames.none { it.tileId == "t500" })
    }

    @Test
    fun `a single frame has nothing to preload`() {
        val one = listOf(frame(300))
        assertTrue(plan(300, list = one).frames.isEmpty())
        assertTrue(plan(300, playing = false, list = one).frames.isEmpty())
        // A shown step that is not the one frame still preloads it.
        assertEquals(listOf(300L), steps(plan(100, list = one).frames))
    }

    @Test
    fun `a budget of zero keeps nothing`() {
        assertTrue(plan(300, budget = 0).frames.isEmpty())
        assertTrue(plan(300, playing = false, budget = 0).frames.isEmpty())
        assertEquals(0, PreloadWindow.fit(budgetBytes = 0, frameBytes = 10))
    }

    @Test
    fun `frames of zero bytes fit any budget up to the window limit`() {
        assertEquals(listOf(400L, 500, 600, 100, 200), steps(plan(300, budget = 0) { 0 }.frames))
        assertEquals(listOf(400L, 200, 500, 100), steps(plan(300, playing = false, budget = 0) { 0 }.frames))
        assertEquals(Int.MAX_VALUE, PreloadWindow.fit(budgetBytes = 0, frameBytes = 0))
    }

    @Test
    fun `no frames give an empty window`() {
        assertTrue(plan(300, list = emptyList()).frames.isEmpty())
        assertTrue(plan(300, playing = false, list = emptyList()).frames.isEmpty())
    }

    @Test
    fun `mounted frames follow the texture budget between three and six`() {
        assertEquals(6, PreloadWindow.mounted(PreloadWindow.TEXTURE_BUDGET, 8))
        assertEquals(3, PreloadWindow.mounted(PreloadWindow.TEXTURE_BUDGET, 16))
        assertEquals(3, PreloadWindow.mounted(PreloadWindow.TEXTURE_BUDGET, 40))
        assertEquals(6, PreloadWindow.mounted(PreloadWindow.TEXTURE_BUDGET, 2))
        assertEquals(6, PreloadWindow.mounted(PreloadWindow.TEXTURE_BUDGET, 0))
        assertEquals(4, PreloadWindow.mounted(PreloadWindow.TEXTURE_BUDGET, 12))
    }

    @Test
    fun `while playing the whole loop stays mounted as far as the playing budget holds`() {
        assertEquals(30, PreloadWindow.mountedWhilePlaying(29, 4), "the loop and one late copy")
        assertEquals(21, PreloadWindow.mountedWhilePlaying(29, 6), "128 MiB over 6 MiB a frame")
        assertEquals(6, PreloadWindow.mountedWhilePlaying(3, 4), "a short loop keeps what paused would")
        assertEquals(3, PreloadWindow.mountedWhilePlaying(29, 200), "never fewer than paused")
        assertEquals(6, PreloadWindow.mountedWhilePlaying(29, 0), "unmeasured is as paused")
    }
}
