package com.meteocool.app.map

import com.meteocool.shared.radar.PreviewImage
import com.meteocool.shared.radar.PreviewPlan
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [PreviewLayer]: the last show or hide wins over a show still building its image, and the layer follows the opacity. */
@OptIn(ExperimentalCoroutinesApi::class)
class PreviewLayerTest {
    private val view = PreviewPlan.View(10.4, 51.2, 6.0, 411.0, 923.0)

    private fun image(id: String) = PreviewImage.build(id, view, 3, emptyMap())!!

    /** The map's preview layer: the image it shows (its signature, as the fake pixels) and the opacity it is drawn at. */
    private class Layer : PreviewLayer.Target<String> {
        var showing: String? = null
        var drawnAt = 1.0
        var images = 0

        override fun setOpacity(opacity: Double) {
            drawnAt = opacity
        }

        override fun setImage(area: PreviewPlan.Area, pixels: String) {
            showing = pixels
            images++
        }

        override fun clear() {
            showing = null
        }
    }

    /** A layer whose images are built on [TestScope]'s scheduler, with [during] run inside each build. */
    private fun TestScope.layer(target: Layer, during: (PreviewImage) -> Unit = {}) = PreviewLayer(
        target,
        build = { image ->
            during(image)
            image.signature
        },
        background = StandardTestDispatcher(testScheduler),
    )

    @Test
    fun `a show cancelled while its image is built puts nothing on the map`() = runTest {
        val target = Layer()
        lateinit var job: Job
        val layer = layer(target) { job.cancel() }
        job = launch { layer.show(image("t1")) }
        advanceUntilIdle()
        assertTrue(job.isCancelled)
        assertNull(target.showing)
        assertEquals(0, target.images)
    }

    @Test
    fun `a hide while a show builds wins, and that show answers false`() = runTest {
        val target = Layer()
        lateinit var preview: PreviewLayer<String>
        preview = layer(target) { preview.hide() }
        val answers = mutableListOf<Boolean>()
        launch { answers += preview.show(image("t1")) }
        advanceUntilIdle()
        assertEquals(listOf(false), answers)
        assertNull(target.showing)
    }

    @Test
    fun `a later show wins over an earlier one that finishes its build after it`() = runTest {
        val target = Layer()
        val preview = layer(target)
        val first = launch { preview.show(image("t1")) }
        val answers = mutableListOf<Boolean>()
        launch { answers += preview.show(image("t2")) }
        advanceUntilIdle()
        assertEquals(listOf(true), answers)
        assertEquals("t2", target.showing)
        assertEquals(1, target.images)
        assertTrue(first.isCompleted)
    }

    @Test
    fun `a new opacity applies to the image already up, with nothing rebuilt`() = runTest {
        val target = Layer()
        var builds = 0
        val preview = layer(target) { builds++ }
        preview.opacity = 0.9
        launch { preview.show(image("t1")) }
        advanceUntilIdle()
        assertEquals(0.9, target.drawnAt)
        // The lightning map toggled with the needle resting on the frame: no other show comes.
        preview.opacity = 0.35
        runCurrent()
        assertEquals(0.35, target.drawnAt)
        assertEquals("t1", target.showing)
        assertEquals(1, builds)
    }

    @Test
    fun `each image sets the opacity again, as a new style resets the layer`() = runTest {
        val target = Layer()
        val preview = layer(target)
        preview.opacity = 0.35
        target.drawnAt = 1.0
        launch { preview.show(image("t1")) }
        advanceUntilIdle()
        assertEquals(0.35, target.drawnAt)
    }
}
