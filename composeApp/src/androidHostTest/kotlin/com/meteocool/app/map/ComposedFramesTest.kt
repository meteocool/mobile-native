package com.meteocool.app.map

import com.meteocool.app.map.Sharpening.Phase
import com.meteocool.shared.radar.ComposedFrame
import com.meteocool.shared.radar.FramePlan
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.ZoomPolicy
import com.meteocool.shared.timeline.PreloadWindow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * [ComposedFrames], [mountFrame], [Sharpening] and [composedLayers]: a frame that comes again with a late network is a
 * frame of its own that fades in over its older copy, and only the frame resting on screen gets its deep variant.
 */
class ComposedFramesTest {
    private val early = RadarFrame(1, "dwd", 1, false, listOf("nl-1"), networkCodes = mapOf("nl-1" to "nl"))
    private val late = early.copy(networkTileIds = listOf("nl-1", "be-1"), networkCodes = mapOf("nl-1" to "nl", "be-1" to "be"))
    private var planned = 0
    private val frames = ComposedFrames(max = 8) { frame, palette, cap, maxZoom ->
        planned++
        FramePlan.of(frame, palette, capNetworks = cap, maxZoom = maxZoom)
    }
    private val cap = ZoomPolicy.PLAYBACK_MAX_ZOOM
    private val full = ZoomPolicy.NO_CAP

    private fun playback(frame: RadarFrame): ComposedFrame = frames.of(frame, "classic", false, cap)
    private fun deep(frame: RadarFrame): ComposedFrame = frames.of(frame, "classic", false, full)

    @Test
    fun `a frame is planned once and found again by its content`() {
        val first = frames.of(early, "classic", false, cap)
        assertSame(first, frames.of(early, "classic", false, cap))
        assertSame(first, frames.of(early.copy(), "classic", false, cap), "an equal copy is the same frame")
        assertEquals(1, planned)
    }

    @Test
    fun `the same tile id with a late network is a frame of its own, and the old copy stays planned`() {
        val before = frames.of(early, "classic", false, cap)
        val after = frames.of(late, "classic", false, cap)
        assertNotEquals(before.signature, after.signature)
        assertSame(before, frames.of(early, "classic", false, cap), "the old copy is not planned again")
        assertSame(after, frames.of(late, "classic", false, cap))
        assertEquals(2, planned)
    }

    @Test
    fun `a palette, a cap or a max zoom is a frame of its own`() {
        val classic = frames.of(early, "classic", false, cap)
        frames.of(early, "classic", true, cap)
        frames.of(early, "nws", false, cap)
        val deep = frames.of(early, "classic", false, full)
        assertSame(classic, frames.of(early, "classic", false, cap))
        assertEquals(cap, classic.maxZoom)
        assertTrue(deep.maxZoom > cap)
        assertNotEquals(classic.signature, deep.signature)
        assertEquals(4, planned)
    }

    @Test
    fun `past its limit it starts over`() {
        val small = ComposedFrames(max = 2) { frame, palette, cap, maxZoom ->
            planned++
            FramePlan.of(frame, palette, capNetworks = cap, maxZoom = maxZoom)
        }
        small.of(early, "classic", false, cap)
        small.of(early.copy(tileId = "b"), "classic", false, cap)
        small.of(early.copy(tileId = "c"), "classic", false, cap)
        small.of(early, "classic", false, cap)
        assertEquals(4, planned)
    }

    @Test
    fun `mounting a frame again with a late network puts it in its old copy's place`() {
        val other = RadarFrame(2, "dwd2", 2, false)
        val loaded = mutableListOf(early, other)
        mountFrame(loaded, late, keep = { it.tileId == late.tileId }, max = 4)
        assertEquals(listOf(late, other), loaded)
        val unchanged = loaded.toList()
        mountFrame(loaded, late.copy(), keep = { it.tileId == late.tileId }, max = 4)
        assertEquals(unchanged, loaded)
        assertSame(unchanged[0], loaded[0], "an equal copy leaves the mounted frame as it is")
    }

    @Test
    fun `a late copy is the same step and tile id, not just the same tile id`() {
        assertTrue(lateCopyOf(early, late))
        // Every DWD forecast step shares one tile id; each has network inputs of its own.
        val nextForecast = late.copy(step = 2, forecast = true)
        assertFalse(lateCopyOf(late, nextForecast))
        assertFalse(lateCopyOf(early, RadarFrame(1, "other", 1, false)))
    }

    @Test
    fun `mounting a forecast step with the same tile id as the one before adds it`() {
        val first = RadarFrame(1, "dwd-nowcast", 1, true, listOf("nl-1"))
        val second = RadarFrame(2, "dwd-nowcast", 1, true, listOf("nl-2"))
        val loaded = mutableListOf(first)
        mountFrame(loaded, second, keep = { true }, max = 4)
        assertEquals(listOf(first, second), loaded)
    }

    @Test
    fun `mounted by content, a late network's copy is added beside the old one`() {
        val other = RadarFrame(2, "dwd2", 2, false)
        val loaded = mutableListOf(early, other)
        mountFrame(loaded, late, keep = { it == early || it == late }, max = 4, byContent = true)
        assertEquals(listOf(early, other, late), loaded, "the old copy stays drawn while the new one loads")
        mountFrame(loaded, late.copy(), keep = { it == late }, max = 4, byContent = true)
        assertEquals(listOf(early, other, late), loaded)
        // Once it is neither drawn nor held, the old copy is the first to go.
        val next = RadarFrame(3, "dwd3", 3, false)
        mountFrame(loaded, next, keep = { it == late || it == next }, max = 3, byContent = true)
        assertEquals(listOf(other, late, next), loaded)
    }

    @Test
    fun `mounting drops the oldest frames past the limit, never a kept one`() {
        val a = RadarFrame(1, "a", 1, false)
        val b = RadarFrame(2, "b", 2, false)
        val c = RadarFrame(3, "c", 3, false)
        val loaded = mutableListOf(a, b)
        mountFrame(loaded, c, keep = { it.tileId in setOf("a", "c") }, max = 2)
        assertEquals(listOf(a, c), loaded)
    }

    @Test
    fun `the deep variant is wanted only at rest and past the cap`() {
        val depth = deep(early).maxZoom
        assertTrue(depth > cap)
        assertTrue(Sharpening.wanted(early, depth, playing = false, viewZoom = 9.0))
        assertFalse(Sharpening.wanted(early, depth, playing = true, viewZoom = 9.0), "playing stays capped")
        assertFalse(Sharpening.wanted(early, depth, playing = false, viewZoom = 7.4), "at the cap the playback source suffices")
        assertTrue(Sharpening.wanted(early, depth, playing = false, viewZoom = 7.5))
        assertFalse(Sharpening.wanted(early, depth = cap, playing = false, viewZoom = 9.0), "a frame no deeper than the cap")
        assertFalse(Sharpening.wanted(null, depth, playing = false, viewZoom = 9.0))
    }

    private fun layers(
        loaded: List<RadarFrame>,
        shown: RadarFrame?,
        held: RadarFrame? = null,
        ahead: List<RadarFrame> = emptyList(),
        sharp: Sharpening? = null,
    ) = composedLayers(loaded, shown, held, ahead, sharp, ::playback, ::deep).map { it.frame.signature to it.look }

    @Test
    fun `when the selected step runs ahead of shown then its frame is ahead, not hidden`() {
        val n1 = RadarFrame(1, "dwd1", 1, false)
        val n = RadarFrame(2, "dwd2", 2, false)
        val n2 = RadarFrame(3, "dwd3", 3, false)
        val ahead = aheadFrames(next = n2, shown = n1, selected = n)
        assertEquals(listOf(n2, n1, n), ahead)
        assertEquals(
            listOf(
                playback(n).signature to Look.AHEAD,
                playback(n2).signature to Look.AHEAD,
                playback(n1).signature to Look.VISIBLE,
            ),
            layers(listOf(n1, n, n2), shown = n1, ahead = ahead),
        )
    }

    @Test
    fun `when frames repeat or are missing then ahead lists each once and keeps the dragged window`() {
        val other = RadarFrame(2, "dwd2", 2, false)
        assertEquals(listOf(early), aheadFrames(next = early, shown = early, selected = early))
        assertEquals(listOf(early, other), aheadFrames(next = null, shown = early, selected = null, around = listOf(early, other)))
        assertEquals(emptyList(), aheadFrames(next = null, shown = null, selected = null))
    }

    @Test
    fun `without a deep variant each frame is one playback layer`() {
        val other = RadarFrame(2, "dwd2", 2, false)
        val after = RadarFrame(3, "dwd3", 3, false)
        assertEquals(
            listOf(
                playback(other).signature to Look.HIDDEN,
                playback(after).signature to Look.AHEAD,
                playback(early).signature to Look.VISIBLE,
            ),
            layers(listOf(early, other, after), shown = early, ahead = listOf(after, early)),
        )
    }

    @Test
    fun `two copies of one tile id are two layers, the old one held under the new one`() {
        assertEquals(
            listOf(playback(early).signature to Look.VISIBLE, playback(late).signature to Look.VISIBLE),
            layers(listOf(early, late), shown = late, held = early),
        )
        assertEquals(
            listOf(playback(early).signature to Look.HIDDEN, playback(late).signature to Look.VISIBLE),
            layers(listOf(early, late), shown = late),
            "the old copy is not visible just because it has the same tile id",
        )
    }

    @Test
    fun `the frame stepped to is on top and the one it steps from stays fully drawn under it`() {
        // A step back in the loop: the frame stepped to was mounted before the one it takes over from.
        assertEquals(
            listOf(playback(early).signature to Look.VISIBLE, playback(late).signature to Look.VISIBLE),
            layers(listOf(late, early), shown = late, held = early),
            "while the new frame fades in, the old one is drawn under it at full opacity",
        )
        assertEquals(
            listOf(playback(early).signature to Look.HIDDEN, playback(late).signature to Look.VISIBLE),
            layers(listOf(late, early), shown = late),
            "once the fade is done, the old one is hidden",
        )
    }

    @Test
    fun `a whole playing loop stays mounted when the limit holds it`() {
        val loop = (1L..29L).map { RadarFrame(it, "t$it", it, false) }
        val max = PreloadWindow.mountedWhilePlaying(loop.size, tilesInView = 4)
        val loaded = mutableListOf<RadarFrame>()
        repeat(2) { loop.forEach { mountFrame(loaded, it, keep = { false }, max = max, byContent = true) } }
        assertEquals(loop, loaded, "the second time round mounts nothing new and drops nothing")
    }

    @Test
    fun `the deep variant is mounted above its frame, loads faintly, fades in and then draws alone`() {
        val p = playback(early).signature
        val d = deep(early).signature
        fun at(phase: Phase) = layers(listOf(early), shown = early, sharp = Sharpening(early, phase))
        assertEquals(listOf(p to Look.VISIBLE, d to Look.AHEAD), at(Phase.LOADING))
        assertEquals(listOf(p to Look.VISIBLE, d to Look.VISIBLE), at(Phase.FADING))
        assertEquals(listOf(p to Look.AHEAD, d to Look.VISIBLE), at(Phase.SHARP), "the playback variant keeps loading unseen")
        assertEquals(listOf(p to Look.VISIBLE, d to Look.VISIBLE), at(Phase.LEAVING), "playing again draws it at once")
        assertEquals(listOf(p to Look.VISIBLE), layers(listOf(early), shown = early), "dropped, only the playback one is left")
    }

    @Test
    fun `only the frame it was made for has a deep variant, and it is hidden once that frame is gone from view`() {
        val other = RadarFrame(2, "dwd2", 2, false)
        val sharp = Sharpening(early, Phase.SHARP)
        // Stepped on: the sharp frame is held under the next one while that fades in, then hidden.
        assertEquals(
            listOf(playback(early).signature to Look.AHEAD, deep(early).signature to Look.VISIBLE, playback(other).signature to Look.VISIBLE),
            layers(listOf(early, other), shown = other, held = early, sharp = sharp),
        )
        assertEquals(
            listOf(playback(early).signature to Look.HIDDEN, deep(early).signature to Look.HIDDEN, playback(other).signature to Look.VISIBLE),
            layers(listOf(early, other), shown = other, sharp = sharp),
        )
        // The late network's copy is another frame: it gets no deep variant from the old copy's.
        assertEquals(
            listOf(playback(early).signature to Look.VISIBLE, deep(early).signature to Look.VISIBLE, playback(late).signature to Look.VISIBLE),
            layers(listOf(early, late), shown = late, held = early, sharp = Sharpening(early, Phase.FADING)),
        )
    }

    @Test
    fun `a late network's copy at rest has its deep variant mounted ahead while it loads`() {
        val layers = composedLayers(
            listOf(early, late), early, null, listOf(late), Sharpening(early, Phase.SHARP), ::playback, ::deep, deepAhead = late,
        ).map { it.frame.signature to it.look }
        assertEquals(
            listOf(
                playback(late).signature to Look.AHEAD,
                deep(late).signature to Look.AHEAD,
                playback(early).signature to Look.AHEAD,
                deep(early).signature to Look.VISIBLE,
            ),
            layers,
        )
    }

    @Test
    fun `the frame a late network's copy took over from stays drawn sharp under it while it is held`() {
        val layers = composedLayers(
            listOf(early, late), late, early, emptyList(), Sharpening(late, Phase.FADING), ::playback, ::deep,
            releasing = Sharpening(early, Phase.SHARP),
        ).map { it.frame.signature to it.look }
        assertEquals(
            listOf(
                playback(early).signature to Look.AHEAD,
                deep(early).signature to Look.VISIBLE,
                playback(late).signature to Look.VISIBLE,
                deep(late).signature to Look.VISIBLE,
            ),
            layers,
        )
    }

    @Test
    fun `the same frame asked for again is found by identity and not planned again`() {
        val first = playback(early)
        repeat(3) { assertSame(first, playback(early)) }
        assertSame(first, playback(early.copy()), "an equal copy still finds it by content")
        assertEquals(1, planned)
    }

    @Test
    fun `a frame no deeper than the cap gets no second layer`() {
        val shallow = ComposedFrames(max = 8) { frame, palette, cap, _ -> FramePlan.of(frame, palette, capNetworks = cap, maxZoom = 5) }
        val layers = composedLayers(
            listOf(early), early, null, emptyList(), Sharpening(early, Phase.SHARP),
            { shallow.of(it, "classic", false, cap) }, { shallow.of(it, "classic", false, full) },
        )
        assertEquals(listOf(Look.VISIBLE), layers.map { it.look })
    }
}
