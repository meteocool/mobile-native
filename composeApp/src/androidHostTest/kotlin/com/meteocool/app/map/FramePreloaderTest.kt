package com.meteocool.app.map

import com.meteocool.shared.radar.RadarFrame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** [FramePreloader] against a fake store: order, one limit for every run, the budget, replanning, and the previews. */
@OptIn(ExperimentalCoroutinesApi::class)
class FramePreloaderTest {
    private val frames = (1L..6L).map { RadarFrame(it, "t$it", it, false) }

    /**
     * Two tiles per frame where the map is ([view]) and [previewTiles] coarse ones; each load takes [loadMs], is [size]
     * bytes and is kept until evicted.
     */
    private class Store(
        var view: String = "v1",
        val size: Long = 10,
        val loadMs: Long = 100,
        val previewTiles: Int = 0,
    ) : FramePreloader.Source {
        val started = mutableListOf<String>()
        val kept = mutableMapOf<String, Long>()
        var running = 0
        var mostRunning = 0

        override fun places(frame: RadarFrame) = listOf("$view/${frame.tileId}/a", "$view/${frame.tileId}/b")

        override fun previews(frames: List<RadarFrame>) =
            frames.map { frame -> (0 until previewTiles).map { "$view/${frame.tileId}/p$it" } }

        override suspend fun load(url: String): Long {
            started += url
            running++
            mostRunning = maxOf(mostRunning, running)
            delay(loadMs)
            running--
            kept[url] = size
            return size
        }

        /** The URLs the preloader asked [held] about, in order. */
        val asked = mutableListOf<String>()

        override fun held(url: String): Long? {
            asked += url
            return kept[url]
        }

        /** The frames an image was made for, in order, and the tiles that were in by then. */
        val prepared = mutableListOf<Pair<String, Int>>()

        override suspend fun prepare(frame: RadarFrame): Long {
            prepared += frame.tileId to kept.size
            return 64
        }

        /** The frames whose first tile was started, in order. */
        fun frames() = started.filter { it.endsWith("/a") }.map { it.split('/')[1] }

        /** The preview tiles started, as frame/place. */
        fun previews() = started.filter { "/p" in it }.map { it.substringAfter('/') }
    }

    private fun window(at: Long, playing: Boolean, list: List<RadarFrame> = frames) =
        FramePreloader.Window(list, at, playing)

    private fun TestScope.cancelAfterFirst(preloader: FramePreloader, window: FramePreloader.Window) {
        val job = launch { preloader.run(window) }
        runCurrent()
        job.cancel()
    }

    @Test
    fun `paused preloads the nearest frames first and playing the loop after the shown one`() = runTest {
        val paused = Store()
        FramePreloader(paused, parallel = 1).run(window(3, playing = false))
        assertEquals(listOf("t4", "t2", "t5", "t1"), paused.frames())

        val playing = Store()
        FramePreloader(playing, parallel = 1).run(window(3, playing = true))
        assertEquals(listOf("t4", "t5", "t6", "t1", "t2"), playing.frames())
    }

    @Test
    fun `each frame's preview image is made after every tile, nearest frame first`() = runTest {
        val store = Store(previewTiles = 1)
        FramePreloader(store, parallel = 2).run(window(3, playing = false))
        assertEquals(listOf("t3", "t4", "t2", "t5", "t1", "t6"), store.prepared.map { it.first })
        assertTrue(store.prepared.all { it.second == store.kept.size }, "made from the tiles once they are in")
    }

    @Test
    fun `tiles loaded for the same frames are not loaded again`() = runTest {
        val store = Store()
        val preloader = FramePreloader(store)
        preloader.run(window(3, playing = false))
        val first = store.started.size
        preloader.run(window(3, playing = false))
        assertEquals(first, store.started.size)
    }

    @Test
    fun `a replan never runs more tiles at once than the one limit`() = runTest {
        val store = Store(loadMs = 1000)
        val preloader = FramePreloader(store, parallel = 2)
        cancelAfterFirst(preloader, window(1, playing = true))
        assertEquals(2, store.running, "the tiles under way finish after a cancel")
        // A new frame on screen: the next run waits for those permits instead of starting two more.
        val job = launch { preloader.run(window(4, playing = true)) }
        runCurrent()
        assertEquals(2, store.running)
        advanceUntilIdle()
        assertTrue(job.isCompleted)
        assertEquals(2, store.mostRunning)
    }

    @Test
    fun `the budget cuts the window by the estimate and stops loading once measured tiles fill it`() = runTest {
        // Two frames of two tiles each at the estimate before anything is measured.
        val budget = 4 * FramePreloader.DEFAULT_TILE_BYTES + 1
        val small = Store(size = 10)
        FramePreloader(small, parallel = 1, budgetBytes = budget).run(window(3, playing = true))
        assertEquals(listOf("t4", "t5"), small.frames())
        assertEquals(4, small.started.size)

        // Tiles far bigger than the estimate: loading stops when what came in reaches the budget.
        val big = Store(size = 3 * FramePreloader.DEFAULT_TILE_BYTES)
        FramePreloader(big, parallel = 1, budgetBytes = budget).run(window(3, playing = true))
        assertEquals(2, big.started.size)

        assertTrue(FramePreloader(Store(), budgetBytes = 0).run(window(3, playing = true)).isEmpty())
    }

    @Test
    fun `a new view cancels the old tiles not started and preloads the new ones`() = runTest {
        val store = Store(loadMs = 1000)
        val preloader = FramePreloader(store, parallel = 1)
        cancelAfterFirst(preloader, window(3, playing = false))
        assertEquals(listOf("v1/t4/a"), store.started)
        store.view = "v2"
        preloader.run(window(3, playing = false))
        assertEquals(listOf("v1/t4/a"), store.started.filter { it.startsWith("v1/") })
        assertEquals(8, store.started.count { it.startsWith("v2/") })
    }

    @Test
    fun `a refresh replacing a frame replans without the old frame`() = runTest {
        val store = Store(loadMs = 1000)
        val preloader = FramePreloader(store, parallel = 1)
        cancelAfterFirst(preloader, window(1, playing = true))
        val refreshed = frames.map { if (it.step == 3L) RadarFrame(3, "t3-new", 3, false) else it }
        val planned = preloader.run(window(1, playing = true, list = refreshed))
        assertFalse(planned.any { it.tileId == "t3" })
        assertFalse(store.started.any { "/t3/" in it })
        assertTrue(store.started.any { "/t3-new/" in it })
        // The tile under way when the refresh came is not in the store yet, so it is asked again (the store joins it).
        assertEquals(2, store.started.count { it == "v1/t2/a" })
    }

    @Test
    fun `panning back after the store evicted the old view's tiles loads them again`() = runTest {
        val store = Store()
        val preloader = FramePreloader(store)
        preloader.run(window(3, playing = false))
        store.view = "v2"
        preloader.run(window(3, playing = false))
        store.kept.keys.removeAll { it.startsWith("v1/") }
        store.view = "v1"
        preloader.run(window(3, playing = false))
        assertEquals(16, store.started.count { it.startsWith("v1/") })
    }

    @Test
    fun `a tile evicted after its load is loaded again and no longer counts against the budget`() = runTest {
        // Exactly two frames of two tiles each at the estimate.
        val budget = 4 * FramePreloader.DEFAULT_TILE_BYTES
        val store = Store(size = FramePreloader.DEFAULT_TILE_BYTES)
        val preloader = FramePreloader(store, parallel = 1, budgetBytes = budget)
        preloader.run(window(3, playing = true))
        assertEquals(4, store.started.size)
        store.kept.remove("v1/t4/a")
        preloader.run(window(3, playing = true))
        assertEquals(listOf("v1/t4/a"), store.started.drop(4))
    }

    @Test
    fun `previews come after the window and cover every frame, nearest the needle first and rank by rank`() = runTest {
        val store = Store(previewTiles = 2)
        FramePreloader(store, parallel = 1).run(window(3, playing = false))
        // The window's eight tiles first, then the previews of all six frames, the shown one among them.
        assertTrue(store.started.take(8).none { "/p" in it })
        assertEquals(
            listOf("t3", "t4", "t2", "t5", "t1", "t6").map { "$it/p0" } +
                listOf("t3", "t4", "t2", "t5", "t1", "t6").map { "$it/p1" },
            store.previews(),
        )
    }

    @Test
    fun `previews already in the window or the store are not loaded again`() = runTest {
        val store = Store(previewTiles = 1)
        val preloader = FramePreloader(store, parallel = 1)
        preloader.run(window(3, playing = false))
        assertEquals(6, store.previews().size)
        preloader.run(window(4, playing = false))
        assertEquals(6, store.previews().size)
    }

    @Test
    fun `previews fill at most their share of the budget and no more than the window left`() = runTest {
        val tile = FramePreloader.DEFAULT_TILE_BYTES
        // The window's four frames take 8 tiles; a third of 12 tiles' budget leaves 4 for the previews.
        val shared = Store(size = tile, previewTiles = 2)
        FramePreloader(shared, parallel = 1, budgetBytes = 12 * tile).run(window(3, playing = false))
        assertEquals(8, shared.started.size - shared.previews().size)
        assertEquals(listOf("t3/p0", "t4/p0", "t2/p0", "t5/p0"), shared.previews())

        // A third of 9 tiles would be 3, but the window left only 1.
        val left = Store(size = tile, previewTiles = 2)
        FramePreloader(left, parallel = 1, budgetBytes = 9 * tile).run(window(3, playing = false))
        assertEquals(listOf("t3/p0"), left.previews())
    }

    @Test
    fun `a window that takes the whole budget leaves the held previews untouched`() = runTest {
        val tile = FramePreloader.DEFAULT_TILE_BYTES
        val store = Store(size = tile, previewTiles = 2)
        val preloader = FramePreloader(store, parallel = 1, budgetBytes = 10 * tile)
        // Paused, the window's four frames take 8 tiles and leave 2 for previews.
        preloader.run(window(3, playing = false))
        assertEquals(listOf("t3/p0", "t4/p0"), store.previews())
        store.asked.clear()
        // Playing, the window is five frames, ten tiles: the budget, with nothing left for previews.
        preloader.run(window(3, playing = true))
        assertEquals(10, store.started.count { "/p" !in it })
        assertEquals(2, store.previews().size)
        assertEquals(emptyList(), store.asked.filter { "/p" in it }, "asking counts as a use of a held tile")
    }

    @Test
    fun `previews stop asking the store once what is held reaches their limit`() = runTest {
        val tile = FramePreloader.DEFAULT_TILE_BYTES
        val store = Store(size = tile, previewTiles = 2)
        val preloader = FramePreloader(store, parallel = 1, budgetBytes = 12 * tile)
        preloader.run(window(3, playing = false))
        store.asked.clear()
        preloader.run(window(3, playing = false))
        // The four previews held fill the limit of four tiles: the rest are neither asked about nor loaded.
        assertEquals(listOf("t3/p0", "t4/p0", "t2/p0", "t5/p0"), store.asked.filter { "/p" in it }.map { it.substringAfter('/') })
        assertEquals(4, store.previews().size)
    }

    @Test
    fun `a replan during the previews keeps the one limit and starts no more of the old ones`() = runTest {
        val store = Store(loadMs = 1000, previewTiles = 2)
        val preloader = FramePreloader(store, parallel = 2)
        val job = launch { preloader.run(window(3, playing = false)) }
        // The window's 8 tiles take four rounds of two; the fifth round is the first two previews.
        advanceTimeBy(4500)
        assertEquals(listOf("t3/p0", "t4/p0"), store.previews())
        job.cancel()
        assertEquals(2, store.running, "the previews under way finish after a cancel")
        store.view = "v2"
        preloader.run(window(3, playing = false))
        assertEquals(2, store.mostRunning)
        assertEquals(2, store.started.count { it.startsWith("v1/") && "/p" in it })
        assertEquals(12, store.started.count { it.startsWith("v2/") && "/p" in it })
    }

    @Test
    fun `when the camera moves within a cell then the view is the same`() {
        val first = FramePreloader.view(50.0, 6.0, 7.2, maxZoom = 7)
        assertEquals(first, FramePreloader.view(50.0001, 6.0001, 7.2, maxZoom = 7))
    }

    @Test
    fun `when the camera moves to another cell or zoom then the view differs`() {
        val first = FramePreloader.view(50.0, 6.0, 7.2, maxZoom = 7)
        assertNotEquals(first, FramePreloader.view(50.0, 9.0, 7.2, maxZoom = 7))
        assertNotEquals(first, FramePreloader.view(50.0, 6.0, 5.2, maxZoom = 7))
    }

    @Test
    fun `when the camera is past the playback zoom then the view is at the cap`() {
        assertEquals(7, FramePreloader.view(50.0, 6.0, 11.0, maxZoom = 7).zoom)
    }
}
