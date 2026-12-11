package com.meteocool.app.map

import com.meteocool.shared.radar.ComposedFrame
import com.meteocool.shared.radar.FramePlan
import com.meteocool.shared.radar.RadarFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame

/** [ComposedFrames] and [mountFrame]: a frame that comes again with a late network replaces its older copy. */
class ComposedFramesTest {
    private val early = RadarFrame(1, "dwd", 1, false, listOf("nl-1"), networkCodes = mapOf("nl-1" to "nl"))
    private val late = early.copy(networkTileIds = listOf("nl-1", "be-1"), networkCodes = mapOf("nl-1" to "nl", "be-1" to "be"))
    private var planned = 0
    private val frames = ComposedFrames(max = 8) { frame, palette, cap -> planned++; FramePlan.of(frame, palette, capNetworks = cap) }

    @Test
    fun `a frame is planned once and found again by its content`() {
        val first = frames.of(early, "classic", false)
        assertSame(first, frames.of(early, "classic", false))
        assertSame(first, frames.of(early.copy(), "classic", false), "an equal copy is the same frame")
        assertEquals(1, planned)
    }

    @Test
    fun `the same tile id with a late network gets a new signature`() {
        val before = frames.of(early, "classic", false).signature
        val after = frames.of(late, "classic", false).signature
        assertNotEquals(before, after)
        assertEquals(2, planned)
    }

    @Test
    fun `a palette or a cap is a frame of its own`() {
        val classic = frames.of(early, "classic", false)
        frames.of(early, "classic", true)
        frames.of(early, "nws", false)
        assertSame(classic, frames.of(early, "classic", false))
        assertEquals(3, planned)
    }

    @Test
    fun `past its limit it starts over`() {
        val small = ComposedFrames(max = 2) { frame, palette, cap -> planned++; FramePlan.of(frame, palette, capNetworks = cap) }
        small.of(early, "classic", false)
        small.of(early.copy(tileId = "b"), "classic", false)
        small.of(early.copy(tileId = "c"), "classic", false)
        small.of(early, "classic", false)
        assertEquals(4, planned)
    }

    @Test
    fun `mounting a frame again with a late network puts it in its old copy's place`() {
        val other = RadarFrame(2, "dwd2", 2, false)
        val loaded = mutableListOf(early, other)
        mountFrame(loaded, late, keep = setOf(late.tileId), max = 4)
        assertEquals(listOf(late, other), loaded)
        val unchanged = loaded.toList()
        mountFrame(loaded, late.copy(), keep = setOf(late.tileId), max = 4)
        assertEquals(unchanged, loaded)
        assertSame(unchanged[0], loaded[0], "an equal copy leaves the mounted frame as it is")
    }

    @Test
    fun `mounting drops the oldest frames past the limit, never a kept one`() {
        val a = RadarFrame(1, "a", 1, false)
        val b = RadarFrame(2, "b", 2, false)
        val c = RadarFrame(3, "c", 3, false)
        val loaded = mutableListOf(a, b)
        mountFrame(loaded, c, keep = setOf("a", "c"), max = 2)
        assertEquals(listOf(a, c), loaded)
    }
}
