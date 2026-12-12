package com.meteocool.app.map

import com.meteocool.shared.radar.PreviewImage
import com.meteocool.shared.radar.PreviewPlan
import com.meteocool.shared.radar.RadarFrame
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [ScrubPreview]: images while the needle moves, the sharp frame once it rests, and frames with no image. */
@OptIn(ExperimentalCoroutinesApi::class)
class ScrubPreviewTest {
    private val frames = (1L..4L).map { RadarFrame(it, "t$it", it, false) }
    private val view = PreviewPlan.View(10.4, 51.2, 6.0, 411.0, 923.0)

    /** A preview made for frame [id]: an empty picture, which is all the state needs. */
    private fun image(id: String) = PreviewImage.build(id, view, 3, emptyMap())!!

    private class Screen {
        /** What the preview layer shows: a frame's tile id, or null for nothing. */
        var showing: String? = null
        var drawn: RadarFrame? = null
        val sharpened = mutableListOf<String>()

        /** Each frame's tiles come in when its deferred completes. */
        val tiles = mutableMapOf<String, CompletableDeferred<Unit>>()
    }

    private fun scrub(map: Screen, withImage: Set<String>) = ScrubPreview(
        imageOf = { frame -> if (frame.tileId in withImage) image(frame.tileId) else null },
        show = {
            map.showing = it.signature
            true
        },
        hide = { map.showing = null },
        sharpen = { frame ->
            map.sharpened += frame.tileId
            map.tiles.getOrPut(frame.tileId) { CompletableDeferred() }.await()
        },
        draw = { map.drawn = it },
    )

    /** One step, as MapScreen's effect runs it: the next step cancels it. */
    private fun TestScope.step(preview: ScrubPreview, frame: RadarFrame, answer: MutableList<Boolean>? = null): Job =
        launch { preview.step(frame).also { answer?.add(it) } }

    @Test
    fun `each frame the needle crosses shows its image at once, and nothing is mounted`() = runTest {
        val map = Screen()
        val preview = scrub(map, frames.map { it.tileId }.toSet())
        var job = step(preview, frames[0])
        runCurrent()
        assertEquals("t1", map.showing)
        assertEquals(ScrubPreview.State.SCRUBBING, preview.state)
        assertTrue(preview.covering)
        advanceTimeBy(30)
        job.cancel()
        job = step(preview, frames[1])
        runCurrent()
        assertEquals("t2", map.showing)
        assertTrue(map.sharpened.isEmpty(), "no frame is mounted while the needle moves")
        assertNull(map.drawn)
        job.cancel()
    }

    @Test
    fun `resting on a frame mounts it and draws it once its tiles are in`() = runTest {
        val map = Screen()
        val preview = scrub(map, setOf("t1"))
        step(preview, frames[0])
        advanceTimeBy(ScrubPreview.REST_MS + 1)
        assertEquals(ScrubPreview.State.RESTING, preview.state)
        assertEquals(listOf("t1"), map.sharpened)
        assertNull(map.drawn, "not before its tiles are in")
        assertEquals("t1", map.showing, "the image stays while they load")
        assertTrue(preview.covering)
        map.tiles.getValue("t1").complete(Unit)
        runCurrent()
        assertEquals(frames[0], map.drawn)
        assertFalse(preview.covering, "the radar shows again under the image")
    }

    @Test
    fun `the image is taken away once the sharp frame is in`() = runTest {
        val map = Screen()
        val preview = scrub(map, setOf("t1"))
        val answers = mutableListOf<Boolean>()
        step(preview, frames[0], answers)
        advanceTimeBy(ScrubPreview.REST_MS + 1)
        map.tiles.getValue("t1").complete(Unit)
        advanceUntilIdle()
        assertNull(map.showing)
        assertEquals(ScrubPreview.State.IDLE, preview.state)
        assertEquals(listOf(true), answers)
    }

    @Test
    fun `scrubbing again before the sharp frame is in goes back to images`() = runTest {
        val map = Screen()
        val preview = scrub(map, setOf("t1", "t2"))
        val first = step(preview, frames[0])
        advanceTimeBy(ScrubPreview.REST_MS + 1)
        assertEquals(ScrubPreview.State.RESTING, preview.state)
        first.cancel()
        val second = step(preview, frames[1])
        runCurrent()
        assertEquals("t2", map.showing)
        assertEquals(ScrubPreview.State.SCRUBBING, preview.state)
        assertTrue(preview.covering)
        assertNull(map.drawn, "the first frame was never drawn")
        map.tiles["t1"]?.complete(Unit)
        runCurrent()
        assertNull(map.drawn)
        second.cancel()
    }

    @Test
    fun `a frame with no image yet is drawn as before, and takes an image that was up away`() = runTest {
        val map = Screen()
        val preview = scrub(map, setOf("t1"))
        val first = step(preview, frames[0])
        runCurrent()
        assertEquals("t1", map.showing)
        first.cancel()
        val answers = mutableListOf<Boolean>()
        step(preview, frames[1], answers)
        runCurrent()
        assertEquals(listOf(false), answers, "the caller draws it")
        assertNull(map.showing)
        assertFalse(preview.covering)
        assertEquals(ScrubPreview.State.IDLE, preview.state)
        assertTrue(map.sharpened.isEmpty())
    }

    @Test
    fun `a step that is not a drag, while the image covers the radar, takes it away and draws at once`() = runTest {
        val map = Screen()
        val preview = scrub(map, setOf("t1"))
        val first = step(preview, frames[0])
        advanceTimeBy(ScrubPreview.REST_MS + 1)
        assertTrue(preview.covering, "resting: the sharp frame's tiles are still loading")
        // Play pressed after the finger lifted: the new frame's effect cancels the step and draws without a drag.
        first.cancel()
        assertTrue(preview.interrupt(), "the caller draws the new frame at once")
        assertNull(map.showing)
        assertFalse(preview.covering)
        assertEquals(ScrubPreview.State.IDLE, preview.state)
    }

    @Test
    fun `a step that is not a drag during the handover takes the image away too`() = runTest {
        val map = Screen()
        val preview = scrub(map, setOf("t1"))
        val first = step(preview, frames[0])
        advanceTimeBy(ScrubPreview.REST_MS + 1)
        map.tiles.getValue("t1").complete(Unit)
        runCurrent()
        assertFalse(preview.covering, "the sharp frame is drawn")
        assertEquals("t1", map.showing, "the image stays for the handover")
        first.cancel()
        assertTrue(preview.interrupt())
        assertNull(map.showing)
        assertEquals(ScrubPreview.State.IDLE, preview.state)
    }

    @Test
    fun `a step that is not a drag with no scrub under way draws as before`() = runTest {
        val map = Screen()
        val preview = scrub(map, setOf("t1"))
        assertFalse(preview.interrupt(), "nothing was up: the caller crossfades")
        step(preview, frames[0])
        advanceTimeBy(ScrubPreview.REST_MS + 1)
        map.tiles.getValue("t1").complete(Unit)
        advanceUntilIdle()
        assertFalse(preview.interrupt(), "the scrub had ended")
    }

    @Test
    fun `an uncover while the first step's image is being made leaves nothing shown and the radar uncovered`() = runTest {
        val map = Screen()
        // The real layer, on a fake map: the image goes on only if no hide came while it was built.
        val target = object : PreviewLayer.Target<String> {
            override fun setOpacity(opacity: Double) {}

            override fun setImage(area: PreviewPlan.Area, pixels: String) {
                map.showing = pixels
            }

            override fun clear() {
                map.showing = null
            }
        }
        lateinit var preview: ScrubPreview
        val layer = PreviewLayer(
            target,
            // A new style or palette while the first image of a drag is built: MapScreen's effect uncovers.
            build = { image ->
                preview.uncover()
                image.signature
            },
            background = StandardTestDispatcher(testScheduler),
        )
        preview = ScrubPreview(
            imageOf = { frame -> image(frame.tileId) },
            show = layer::show,
            hide = layer::hide,
            sharpen = { map.sharpened += it.tileId },
            draw = { map.drawn = it },
        )
        val answer = mutableListOf<Boolean>()
        step(preview, frames[0], answer)
        advanceUntilIdle()
        assertEquals(listOf(false), answer, "the caller draws the frame as it is")
        assertNull(map.showing, "the stale image is not put on the map")
        assertFalse(preview.covering, "the radar is not hidden under an image that is not there")
        assertEquals(ScrubPreview.State.IDLE, preview.state)
        assertTrue(map.sharpened.isEmpty())
    }
}
