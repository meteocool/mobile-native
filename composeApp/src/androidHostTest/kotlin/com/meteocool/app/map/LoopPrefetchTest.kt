package com.meteocool.app.map

import com.meteocool.shared.radar.RadarFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** [LoopPrefetch]: the loop's frames nearest first, a bounded start of their fetches that cancelling stops, and the view it is for. */
@OptIn(ExperimentalCoroutinesApi::class)
class LoopPrefetchTest {
    private val frames = (1L..5L).map { RadarFrame(it, "t$it", it, false) }

    private fun steps(current: Long?, playFrom: Long? = null) = LoopPrefetch.order(frames, current, playFrom).map { it.step }

    @Test
    fun `when playing from a middle frame then the order is nearest first and wraps`() {
        assertEquals(listOf(4L, 5L, 1L, 2L), steps(current = 3))
    }

    @Test
    fun `when on the last frame then the order starts over from the first`() {
        assertEquals(listOf(1L, 2L, 3L, 4L), steps(current = 5))
    }

    @Test
    fun `when a play start is set then frames before it are left out`() {
        assertEquals(listOf(4L, 5L), steps(current = 3, playFrom = 3))
        assertEquals(listOf(3L, 4L), steps(current = 5, playFrom = 3))
    }

    @Test
    fun `when the current step is unknown then the order is the loop from its start`() {
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), steps(current = null))
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), steps(current = 99))
    }

    @Test
    fun `when there are no frames then the order is empty`() {
        assertEquals(emptyList(), LoopPrefetch.order(emptyList(), current = 1, playFrom = null))
    }

    @Test
    fun `when running then items start in order and never more than the bound at once`() = runTest {
        val started = mutableListOf<Int>()
        val gates = List(5) { CompletableDeferred<Unit>() }
        var running = 0
        var peak = 0
        val job = launch {
            LoopPrefetch.run((0 until 5).toList(), parallel = 2) { item ->
                started += item
                running++
                peak = maxOf(peak, running)
                gates[item].await()
                running--
            }
        }
        runCurrent()
        assertEquals(listOf(0, 1), started)
        gates[0].complete(Unit)
        runCurrent()
        assertEquals(listOf(0, 1, 2), started)
        gates.forEach { it.complete(Unit) }
        runCurrent()
        job.join()
        assertEquals(listOf(0, 1, 2, 3, 4), started)
        assertEquals(2, peak)
    }

    @Test
    fun `when cancelled then the items not started are never started`() = runTest {
        val started = mutableListOf<Int>()
        val never = CompletableDeferred<Unit>()
        val job = launch {
            LoopPrefetch.run((0 until 5).toList(), parallel = 2) { item ->
                started += item
                never.await()
            }
        }
        runCurrent()
        job.cancel()
        runCurrent()
        assertTrue(job.isCancelled)
        assertEquals(listOf(0, 1), started)
    }

    @Test
    fun `when the camera moves within a cell then the view is the same`() {
        val first = LoopPrefetch.view(50.0, 6.0, 7.2, maxZoom = 7)
        assertEquals(first, LoopPrefetch.view(50.0001, 6.0001, 7.2, maxZoom = 7))
    }

    @Test
    fun `when the camera moves to another cell or zoom then the view differs`() {
        val first = LoopPrefetch.view(50.0, 6.0, 7.2, maxZoom = 7)
        assertNotEquals(first, LoopPrefetch.view(50.0, 9.0, 7.2, maxZoom = 7))
        assertNotEquals(first, LoopPrefetch.view(50.0, 6.0, 5.2, maxZoom = 7))
    }

    @Test
    fun `when the camera is past the playback zoom then the view is at the cap`() {
        assertEquals(7, LoopPrefetch.view(50.0, 6.0, 11.0, maxZoom = 7).zoom)
    }
}
