package com.meteocool.app.map

import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.RadarPng
import com.meteocool.shared.radar.TileIndex
import com.meteocool.shared.radar.TileMask
import com.meteocool.shared.radar.ValuePng
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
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
     * A server whose requests wait until [release] and then answer [png], or 404 without one, counting
     * requests and cancellations. Fetching itself is [com.meteocool.app.map.tiles.ValueTileStoreTest]'s;
     * these check what the provider asks of it.
     */
    private class GatedServer(private val png: ByteArray? = null) {
        val calls = AtomicInteger()
        val cancelled = AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val cancelledOnce = CompletableDeferred<Unit>()
        var release = CompletableDeferred<Unit>()

        val tiles = MapResources(
            HttpClient(
                MockEngine {
                    calls.incrementAndGet()
                    started.complete(Unit)
                    try {
                        release.await()
                    } catch (e: CancellationException) {
                        cancelled.incrementAndGet()
                        cancelledOnce.complete(Unit)
                        throw e
                    }
                    if (png != null) respond(png) else respondError(HttpStatusCode.NotFound)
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
    fun `one tile under two cuts is two tiles from one download`() = runBlocking {
        val server = GatedServer(png = grayPng(64) { 100 })
        val kept = cutTile("k-ch", 8.54, 47.37)
        val holed = cutTile("h-ch", 8.54, 47.37)
        assertTrue(kept != holed)
        val a = async { server.tiles.radar(kept) }
        val b = async { server.tiles.radar(holed) }
        withTimeout(5.seconds) { server.started.await() }
        server.release.complete(Unit)
        val keptTile = assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { a.await() })
        val holedTile = assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { b.await() })
        // The download is shared, the cut is part of the coloured tile's key: one is never served the other's pixels.
        assertEquals(1, server.calls.get())
        assertFalse(keptTile.bytes.contentEquals(holedTile.bytes))
        // Asked again, both are coloured tiles kept.
        assertContentEquals(keptTile.bytes, assertIs<MapResourceLoad.Bytes>(server.tiles.radar(kept)).bytes)
        assertEquals(1, server.calls.get())
        server.tiles.close()
    }

    @Test
    fun `a tile whose mask leaves it whole is only recoloured`() {
        val png = grayPng(64) { it % 200 }
        val lut = RadarLut.forPalette("classic")
        // The shortcut: no decode, no cut, no encode; the tile keeps its compressed rows.
        assertContentEquals(assertNotNull(RadarPng.colour(png, lut)), resources.cutValues(png, lut, TileMask.Whole))
        // A mask that does cut goes through the values.
        val half = TileMask.Partial(64, LongArray(64) { if (it < 32) -1L else 0L })
        val tile = assertNotNull(ValuePng.read(png)).also { it.cut(half) }
        assertContentEquals(ValuePng.write(tile, lut), resources.cutValues(png, lut, half))
    }

    /** [grayPng] of [size] with its IDAT chunk's data cut to [keep] bytes: a valid header over a corrupt body. */
    private fun truncated(size: Int, keep: Int): ByteArray {
        val png = grayPng(size) { 100 }
        // IHDR ends at 33; the IDAT chunk's length is at 33, its data from 41.
        return png.copyOfRange(0, 41 + keep)
    }

    @Test
    fun `a tile that can't be coloured is a failed tile, not an exception`() = runBlocking {
        // Each falls through to the platform decoder, which throws here (the host has no BitmapFactory), as a codec
        // can on a device: the exception must become a failed tile, never leave the provider.
        val bodies = listOf(byteArrayOf(1, 2, 3), truncated(64, 5), truncated(64, 0))
        for (body in bodies) {
            val tiles = MapResources(HttpClient(MockEngine { respond(body) }))
            // Whole, and crossed by Switzerland's border at Zurich.
            for (url in listOf(tile, cutTile("k-ch", 8.54, 47.37))) {
                assertIs<MapResourceLoad.Failed>(withTimeout(5.seconds) { tiles.radar(url) }, "${body.size} bytes, $url")
            }
            tiles.close()
        }
    }

    @Test
    fun `a header claiming a huge tile gets no mask`() = runBlocking {
        val png = grayPng(64) { 100 }
        // Width and height 65536 in the IHDR, the CRC left as it was: no mask of 2^32 pixels is built.
        val huge = png.copyOf().also { for (at in listOf(16, 20)) { it[at] = 0; it[at + 1] = 1; it[at + 2] = 0; it[at + 3] = 0 } }
        val tiles = MapResources(HttpClient(MockEngine { respond(huge) }))
        // Not taken for a value tile, so it is handed to the decoder, which fails it.
        assertIs<MapResourceLoad.Failed>(withTimeout(5.seconds) { tiles.radar(cutTile("k-ch", 8.54, 47.37)) })
        tiles.close()
    }

    @Test
    fun `the map and a prefetch asking at once share one colouring`() = runBlocking {
        val server = GatedServer(png = grayPng(64) { 100 })
        val url = cutTile("k-ch", 8.54, 47.37)
        val map = async { server.tiles.radar(url) }
        val prefetch = async { server.tiles.radar(url, remember = false) }
        withTimeout(5.seconds) { server.started.await() }
        server.release.complete(Unit)
        val a = assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { map.await() })
        val b = assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { prefetch.await() })
        // One result: the same array, not two equal ones.
        assertTrue(a.bytes === b.bytes)
        assertEquals(1, server.calls.get())
        server.tiles.close()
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
}
