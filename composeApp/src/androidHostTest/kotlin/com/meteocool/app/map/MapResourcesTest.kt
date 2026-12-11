package com.meteocool.app.map

import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.TileIndex
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.maplibre.compose.resource.MapResourceLoad
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class MapResourcesTest {
    private val base = "https://assets.example/meteoradar"

    // z5: one tile, x 10, TMS y 20.
    private val resources = MapResources(HttpClient(MockEngine { respondError(HttpStatusCode.NotFound) })).apply {
        register("t", TileIndex(mapOf(5 to TileIndex.Rows(10, 20, 2, 1, "gA=="))))
    }

    @Test
    fun `a network tile outside its coverage is not asked for`() {
        resources.register("ch", null, com.meteocool.shared.radar.NetworkCoverage.keep("ch"))
        assertTrue(resources.exists("$base/ch/7/67/83.png"))
        assertFalse(resources.exists("$base/ch/7/67/86.png"))
    }

    @Test
    fun `a tile the index has is asked for`() {
        assertTrue(resources.exists("$base/t/5/10/20.png"))
        assertTrue(resources.exists("$base/t/5/10/20.png?mc_palette=classic"))
    }

    @Test
    fun `a tile the index rules out is not`() {
        assertFalse(resources.exists("$base/t/5/11/20.png"))
        assertFalse(resources.exists("$base/t/5/40/40.png?mc_palette=classic"))
    }

    @Test
    fun `anything the index can't answer is asked for`() {
        // Too few segments.
        assertTrue(resources.exists("t/5/11"))
        // z, x or y not a number.
        assertTrue(resources.exists("$base/t/z/11/20.png"))
        assertTrue(resources.exists("$base/t/5/x/20.png"))
        assertTrue(resources.exists("$base/t/5/11/y.png"))
        // A tile id with no index registered.
        assertTrue(resources.exists("$base/other/5/11/20.png"))
        // A zoom the index has no level for.
        assertTrue(resources.exists("$base/t/9/11/20.png"))
    }

    private val tile = TileUrls.radar("t", "classic", "meteoradar").replace("{z}", "5").replace("{x}", "10").replace("{y}", "20")

    /**
     * A server whose requests wait until [release] and then answer 404, counting requests and
     * cancellations. The first [failures] requests throw instead, as a connection that fails.
     */
    private class GatedServer(private val failures: Int = 0) {
        val calls = AtomicInteger()
        val cancelled = AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val cancelledOnce = CompletableDeferred<Unit>()
        var release = CompletableDeferred<Unit>()

        val tiles = MapResources(
            HttpClient(
                MockEngine {
                    if (calls.incrementAndGet() <= failures) throw IOException("connection reset")
                    started.complete(Unit)
                    try {
                        release.await()
                    } catch (e: CancellationException) {
                        cancelled.incrementAndGet()
                        cancelledOnce.complete(Unit)
                        throw e
                    }
                    respondError(HttpStatusCode.NotFound)
                },
            ),
        )
    }

    /** The tile id t's tile at [z] holding a place, under [cut]. */
    private fun cutTile(cut: String, lon: Double, lat: Double, z: Int = 7): String {
        val n = 1 shl z
        val x = floor((lon / 180.0 + 1) / 2 * n).toInt()
        val y = floor((ln(tan(PI / 4 + lat * PI / 360.0)) / PI + 1) / 2 * n).toInt()
        return TileUrls.radar("t", "classic", "meteoradar", cut).replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")
    }

    @Test
    fun `a tile its cut leaves nothing of gets no content and no request`() = runBlocking {
        val calls = AtomicInteger()
        val tiles = MapResources(HttpClient(MockEngine { calls.incrementAndGet(); respondError(HttpStatusCode.NotFound) }))
        // Switzerland's network over Hamburg; DWD over Utrecht on a step with the Dutch frame.
        assertIs<MapResourceLoad.NoContent>(tiles.radar(cutTile("k-ch", 10.0, 53.55)))
        assertIs<MapResourceLoad.NoContent>(tiles.radar(cutTile("h-nl", 5.12, 52.09, z = 10)))
        assertEquals(0, calls.get())
    }

    @Test
    fun `a partly cut tile has its cut pixels cleared`() {
        val url = cutTile("k-ch", 8.54, 47.37) // Zurich's border tile
        val (upstream, _) = TileUrls.paletteOf(url)!!
        val image = Pixels(64, 64, IntArray(64 * 64) { -1 })
        resources.cut(image, url, upstream)
        val cleared = image.pixels.count { it == 0 }
        assertTrue(cleared in 1 until 64 * 64, "cleared $cleared")
        assertTrue(image.pixels.all { it == 0 || it == -1 })
        // Not square: left uncut.
        val odd = Pixels(64, 32, IntArray(64 * 32) { -1 })
        resources.cut(odd, url, upstream)
        assertTrue(odd.pixels.all { it == -1 })
    }

    @Test
    fun `one tile under two cuts is two tiles`() = runBlocking {
        val server = GatedServer()
        val kept = cutTile("k-ch", 8.54, 47.37)
        val holed = cutTile("h-ch", 8.54, 47.37)
        assertTrue(kept != holed)
        val a = async { server.tiles.radar(kept) }
        val b = async { server.tiles.radar(holed) }
        server.started.await()
        withTimeout(5.seconds) { while (server.calls.get() < 2) kotlinx.coroutines.delay(10) }
        server.release.complete(Unit)
        a.await(); b.await()
        // Each is fetched on its own: the cut is part of the tile's key, so one is never served the other's pixels.
        assertEquals(2, server.calls.get())
    }

    @Test
    fun `a tile nobody waits for any more is not fetched on`() = runBlocking {
        val server = GatedServer()
        val load = launch(start = CoroutineStart.UNDISPATCHED) { server.tiles.radar(tile) }
        withTimeout(5.seconds) { server.started.await() }
        load.cancelAndJoin()

        withTimeout(5.seconds) { server.cancelledOnce.await() }
        withTimeout(5.seconds) { server.tiles.awaitSettled(listOf("t")) }
        assertEquals(1, server.cancelled.get())
        server.tiles.close()
    }

    @Test
    fun `a tile one of two waiters leaves keeps being fetched for the other`() = runBlocking {
        val server = GatedServer()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { server.tiles.radar(tile) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { server.tiles.radar(tile) }
        withTimeout(5.seconds) { server.started.await() }
        // The first waiter is gone once this returns; had that cancelled the fetch, the second's await would throw.
        first.cancelAndJoin()
        server.release.complete(Unit)

        assertIs<MapResourceLoad.NoContent>(withTimeout(5.seconds) { second.await() })
        assertEquals(1, server.calls.get())
        assertEquals(0, server.cancelled.get())
        server.tiles.close()
    }

    @Test
    fun `a tile both waiters leave is cancelled once`() = runBlocking {
        val server = GatedServer()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { server.tiles.radar(tile) }
        val second = launch(start = CoroutineStart.UNDISPATCHED) { server.tiles.radar(tile) }
        withTimeout(5.seconds) { server.started.await() }
        first.cancelAndJoin()
        second.cancelAndJoin()

        withTimeout(5.seconds) { server.cancelledOnce.await() }
        withTimeout(5.seconds) { server.tiles.awaitSettled(listOf("t")) }
        assertEquals(1, server.calls.get())
        assertEquals(1, server.cancelled.get())
        server.tiles.close()
    }

    @Test
    fun `a tile asked for again after a cancel is fetched afresh`() = runBlocking {
        val server = GatedServer()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { server.tiles.radar(tile) }
        withTimeout(5.seconds) { server.started.await() }
        first.cancelAndJoin()
        withTimeout(5.seconds) { server.cancelledOnce.await() }

        server.release.complete(Unit)
        assertIs<MapResourceLoad.NoContent>(withTimeout(5.seconds) { server.tiles.radar(tile) })
        assertEquals(2, server.calls.get())
        server.tiles.close()
    }

    @Test
    fun `a fetch a prefetch started runs on when the prefetch gives up`() = runBlocking {
        val server = GatedServer()
        val prefetch = launch(start = CoroutineStart.UNDISPATCHED) { server.tiles.radar(tile, remember = false) }
        withTimeout(5.seconds) { server.started.await() }
        // Its time limit ran out, or playback paused.
        prefetch.cancelAndJoin()

        // The map asks a moment later and joins the download under way.
        val map = async(start = CoroutineStart.UNDISPATCHED) { server.tiles.radar(tile) }
        server.release.complete(Unit)
        assertIs<MapResourceLoad.NoContent>(withTimeout(5.seconds) { map.await() })
        assertEquals(1, server.calls.get())
        assertEquals(0, server.cancelled.get())
        server.tiles.close()
    }

    @Test
    fun `a request that fails to connect is tried again`() = runBlocking {
        val server = GatedServer(failures = 2).apply { release.complete(Unit) }
        assertIs<MapResourceLoad.NoContent>(withTimeout(5.seconds) { server.tiles.radar(tile) })
        assertEquals(3, server.calls.get())
        server.tiles.close()
    }

    @Test
    fun `a request that keeps failing to connect fails in the end`() = runBlocking {
        val server = GatedServer(failures = 3)
        val result = withTimeout(5.seconds) { server.tiles.radar(tile) }
        assertIs<MapResourceLoad.Failed>(result)
        assertEquals(3, server.calls.get())
        server.tiles.close()
    }
}
