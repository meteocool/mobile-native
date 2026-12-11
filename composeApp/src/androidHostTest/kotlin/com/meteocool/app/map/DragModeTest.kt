package com.meteocool.app.map

import com.meteocool.shared.radar.RadarFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [DragMode]: a finger on the needle draws steps at once and without a fade; playing or letting go brings both back. */
class DragModeTest {
    private val frames = (1L..8L).map { RadarFrame(it, "t$it", it, false) }

    @Test
    fun `when a finger is down and the timeline rests then drag mode is active`() {
        assertTrue(DragMode.active(scrubbing = true, playing = false, composer = true))
    }

    @Test
    fun `when the finger is up then drag mode is off`() {
        assertFalse(DragMode.active(scrubbing = false, playing = false, composer = true))
        assertFalse(DragMode.active(scrubbing = false, playing = true, composer = true))
    }

    @Test
    fun `when play starts under a finger then drag mode is off`() {
        assertFalse(DragMode.active(scrubbing = true, playing = true, composer = true))
    }

    @Test
    fun `when the composer is off then drag mode is off`() {
        assertFalse(DragMode.active(scrubbing = true, playing = false, composer = false))
    }

    @Test
    fun `when drag mode is active then the fade is zero, otherwise the normal one`() {
        assertEquals(0, DragMode.fadeMs(active = true, normal = 200))
        assertEquals(200, DragMode.fadeMs(active = false, normal = 200))
    }

    @Test
    fun `when the needle is in the middle then the window is the frames within the radius`() {
        assertEquals(frames.subList(1, 6), DragMode.window(frames, step = 4))
    }

    @Test
    fun `when the needle is at an edge then the window is cut short`() {
        assertEquals(frames.subList(0, 3), DragMode.window(frames, step = 1))
        assertEquals(frames.subList(5, 8), DragMode.window(frames, step = 8))
    }

    @Test
    fun `when the step is unknown then the window is empty`() {
        assertEquals(emptyList(), DragMode.window(frames, step = 99))
        assertEquals(emptyList(), DragMode.window(emptyList(), step = 1))
    }

    @Test
    fun `when dragging then the loaded frames hold the window and one on its way out`() {
        assertEquals(DragMode.window(frames, step = 4).size + 1, DragMode.LOADED_FRAMES)
    }
}
