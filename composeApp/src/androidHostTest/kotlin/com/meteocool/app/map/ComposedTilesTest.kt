package com.meteocool.app.map

import com.meteocool.app.map.tiles.ComposedTileStore
import com.meteocool.app.map.tiles.ValueTileStore
import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.ComposedFrame
import com.meteocool.shared.radar.FrameComposer
import com.meteocool.shared.radar.FramePlan
import com.meteocool.shared.radar.PreviewPlan
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.RadarPng
import com.meteocool.shared.radar.TileAddress
import com.meteocool.shared.radar.ValuePng
import com.meteocool.shared.radar.ZoomPolicy
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.maplibre.compose.resource.MapResourceLoad
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The composed path of [MapResources] ([TileUrls.composed]) and its [ComposedTileStore]. */
class ComposedTilesTest {
    private val codes = mapOf("nl-1" to "nl", "be-1" to "be")
    private val hx = RadarFrame(1, "dwd", 1, false, codes.keys.toList(), networkCodes = codes)
    private val dwdOnly = RadarFrame(2, "dwd2", 2, false)
    private val lut = RadarLut.forPalette("classic")

    private fun tileAt(z: Int, lon: Double, lat: Double): TileAddress {
        val n = 1 shl z
        val x = floor((lon / 180.0 + 1) / 2 * n).toInt()
        val y = floor((ln(tan(PI / 4 + lat * PI / 360.0)) / PI + 1) / 2 * n).toInt()
        return TileAddress(z, x, y)
    }

    private val aachen = tileAt(7, 6.08, 50.78) // the Netherlands, Belgium and Germany
    private val hamburg = tileAt(7, 10.0, 53.55) // DWD alone

    private fun url(frame: ComposedFrame, at: TileAddress) =
        TileUrls.composed(frame.signature).replace("{z}", "${at.z}").replace("{x}", "${at.x}").replace("{y}", "${at.tmsY}")

    /**
     * A server answering each tile id's tiles by [answer] (a PNG, or null for 404), counting requests per tile id. The
     * tile ids in [gated] wait for [release] first, counting cancellations.
     */
    private class Server(
        private val gated: Set<String> = emptySet(),
        private val answer: (String) -> ByteArray? = { grayPng(512) { 100 } },
    ) {
        val calls = ConcurrentHashMap<String, AtomicInteger>()
        val cancelled = AtomicInteger()
        val cancelledOnce = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        fun calls(tileId: String) = calls[tileId]?.get() ?: 0
        val total get() = calls.values.sumOf { it.get() }

        val client = HttpClient(
            MockEngine { request ->
                val tileId = ValueTileStore.tileIdOf(request.url.toString())
                calls.getOrPut(tileId) { AtomicInteger() }.incrementAndGet()
                if (tileId in gated) {
                    started.complete(Unit)
                    try {
                        release.await()
                    } catch (e: CancellationException) {
                        cancelled.incrementAndGet()
                        cancelledOnce.complete(Unit)
                        throw e
                    }
                }
                val png = answer(tileId)
                if (png != null) respond(png) else respondError(HttpStatusCode.NotFound)
            },
        )
        val tiles = MapResources(client)
    }

    /** The width in a PNG's IHDR chunk. */
    private fun pngWidth(png: ByteArray) = (16..19).fold(0) { width, i -> (width shl 8) or (png[i].toInt() and 0xff) }

    private fun MapResources.frame(frame: RadarFrame) = FramePlan.of(frame, "classic").also { register(it) }

    @Test
    fun `a tile of one uncut part is the value tile recoloured, and kept`() = runBlocking {
        val png = grayPng(512) { it % 200 }
        val server = Server(answer = { png })
        val frame = server.tiles.frame(dwdOnly)
        assertTrue(assertNotNull(frame.recipe(hamburg.z, hamburg.x, hamburg.tmsY)).passThrough)
        val got = assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { server.tiles.composed(url(frame, hamburg)) })
        assertContentEquals(assertNotNull(RadarPng.colour(png, lut)), got.bytes)
        assertTrue(assertNotNull(got.expires) > Clock.System.now() + 30.minutes)
        // A hit: no second request.
        assertContentEquals(got.bytes, assertIs<MapResourceLoad.Bytes>(server.tiles.composed(url(frame, hamburg))).bytes)
        assertEquals(1, server.total)
        server.tiles.close()
    }

    @Test
    fun `a frame not registered has no tile to preload, and held says so too`() = runBlocking {
        val server = Server()
        val unknown = url(FramePlan.of(hx, "classic", maxZoom = ZoomPolicy.PLAYBACK_MAX_ZOOM), aachen)
        assertEquals(0L, server.tiles.preload(unknown))
        assertEquals(0L, server.tiles.held(unknown))
        assertEquals(0, server.calls("dwd"))
        server.tiles.close()
    }

    @Test
    fun `the playback and the deep variant of a frame share every tile at the playback cap`() = runBlocking {
        val server = Server()
        val playback = FramePlan.of(hx, "classic", maxZoom = ZoomPolicy.PLAYBACK_MAX_ZOOM).also { server.tiles.register(it) }
        val deep = FramePlan.of(hx, "classic", maxZoom = ZoomPolicy.NO_CAP).also { server.tiles.register(it) }
        assertNotEquals(playback.signature, deep.signature)
        assertEquals(ZoomPolicy.PLAYBACK_MAX_ZOOM, aachen.z)
        val capped = assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { server.tiles.composed(url(playback, aachen)) })
        val full = assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { server.tiles.composed(url(deep, aachen)) })
        assertContentEquals(capped.bytes, full.bytes)
        // The deep variant's tile at the cap is the playback one's: nothing is fetched for it again.
        assertEquals(listOf(1, 1, 1), listOf("dwd", "nl-1", "be-1").map(server::calls))
        server.tiles.close()
    }

    @Test
    fun `a border tile is composed from all its parts with one request each`() = runBlocking {
        val server = Server()
        val frame = server.tiles.frame(hx)
        val recipe = assertNotNull(frame.recipe(aachen.z, aachen.x, aachen.tmsY))
        assertEquals(listOf("dwd", "nl-1", "be-1"), recipe.parts.map { it.input.tileId })
        val got = assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { server.tiles.composed(url(frame, aachen)) })
        assertTrue(assertNotNull(got.expires) > Clock.System.now() + 30.minutes, "complete: kept as long as the timeline")
        // What the composer makes of the parts, painted.
        val parts = recipe.parts.map { ValuePng.read(grayPng(512) { 100 }) }
        val composed = FrameComposer.compose(recipe, parts) { piece, at, size -> piece.inside(at.z, at.x, at.tmsY, size) }
        assertContentEquals(ValuePng.write(composed, lut), got.bytes)
        assertIs<MapResourceLoad.Bytes>(server.tiles.composed(url(frame, aachen)))
        assertEquals(listOf(1, 1, 1), listOf("dwd", "nl-1", "be-1").map(server::calls))
        server.tiles.close()
    }

    @Test
    fun `a place no part has a tile at gets no content and no request`() = runBlocking {
        val server = Server()
        val frame = server.tiles.frame(hx)
        // Past the frame's max zoom, and a place the Benelux networks' boxes miss with DWD ruled out by a cut... the
        // first suffices: the recipe is null, so nothing is asked.
        val deep = tileAt(frame.maxZoom + 1, 6.08, 50.78)
        assertNull(frame.recipe(deep.z, deep.x, deep.tmsY))
        assertIs<MapResourceLoad.NoContent>(server.tiles.composed(url(frame, deep)))
        // A frame the provider was never told about: no content for now, asked again soon.
        val unknown = TileUrls.composed("classic-z9-0").replace("{z}/{x}/{y}", "7/66/85")
        val none = assertIs<MapResourceLoad.NoContent>(server.tiles.composed(unknown))
        assertTrue(assertNotNull(none.expires) <= Clock.System.now() + ValueTileStore.MISSING_LIFETIME)
        assertEquals(0, server.total)
        server.tiles.close()
    }

    @Test
    fun `a tile missing a part is answered for a minute and not kept under its key`() = runBlocking {
        val server = Server(answer = { if (it == "nl-1") null else grayPng(512) { 100 } })
        val frame = server.tiles.frame(hx)
        val before = Clock.System.now()
        val got = assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { server.tiles.composed(url(frame, aachen)) })
        assertTrue(assertNotNull(got.expires) >= before + ValueTileStore.MISSING_LIFETIME && assertNotNull(got.expires) <= Clock.System.now() + 1.minutes)
        // Asked again within the minute, the partial tile is answered as it is.
        assertIs<MapResourceLoad.Bytes>(server.tiles.composed(url(frame, aachen)))
        assertEquals(1, server.calls("nl-1"))
        server.tiles.close()
    }

    @Test
    fun `a partial tile is kept apart from its key and composed again once it expires`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var missing = true
        val server = Server(answer = { if (it == "nl-1" && missing) null else grayPng(512) { 100 } })
        var now = Clock.System.now()
        val store = ComposedTileStore(
            ValueTileStore(server.client, scope), scope, { piece, at, size -> piece.inside(at.z, at.x, at.tmsY, size) }, now = { now },
        )
        val recipe = assertNotNull(FramePlan.of(hx, "classic").recipe(aachen.z, aachen.x, aachen.tmsY))
        val partial = assertIs<ComposedTileStore.Result.Bytes>(withTimeout(5.seconds) { store.get(recipe, preload = false) })
        assertEquals(now + ValueTileStore.MISSING_LIFETIME, partial.expires)
        // The Dutch tile is uploaded. Within the minute the partial tile is still answered as it is.
        missing = false
        assertEquals(partial.expires, assertIs<ComposedTileStore.Result.Bytes>(store.cached(recipe)).expires)
        assertEquals(1, store.partialCount())
        // Once it is up, the partial tile is gone, and asked again, the whole one is composed and kept under its key.
        now += ValueTileStore.MISSING_LIFETIME
        assertNull(store.cached(recipe))
        val whole = assertIs<ComposedTileStore.Result.Bytes>(withTimeout(5.seconds) { store.get(recipe, preload = false) })
        assertNull(whole.expires)
        assertNull(assertIs<ComposedTileStore.Result.Bytes>(store.cached(recipe)).expires)
        assertEquals(0, store.partialCount(), "the whole tile leaves no partial one behind to take up budget")
        assertEquals(2, server.calls("nl-1"))
        scope.cancel()
    }

    @Test
    fun `a tile none of whose parts are on the server is no content for a minute`() = runBlocking {
        val server = Server(answer = { null })
        val frame = server.tiles.frame(hx)
        val got = assertIs<MapResourceLoad.NoContent>(withTimeout(5.seconds) { server.tiles.composed(url(frame, aachen)) })
        assertTrue(assertNotNull(got.expires) <= Clock.System.now() + ValueTileStore.MISSING_LIFETIME)
        server.tiles.close()
    }

    @Test
    fun `a network tile at half the size is enlarged, not a failure`() = runBlocking {
        val server = Server(answer = { if (it == "dwd") grayPng(512) { 100 } else grayPng(256) { 120 } })
        val frame = server.tiles.frame(hx)
        val got = assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { server.tiles.composed(url(frame, aachen)) })
        assertTrue(assertNotNull(got.expires) > Clock.System.now() + 30.minutes, "nothing left out")
        assertEquals(512, pngWidth(got.bytes))
        server.tiles.close()
    }

    @Test
    fun `a tile whose parts can't be read is a failed tile, not an exception`() = runBlocking {
        val server = Server(answer = { byteArrayOf(1, 2, 3) })
        val frame = server.tiles.frame(hx)
        assertIs<MapResourceLoad.Failed>(withTimeout(5.seconds) { server.tiles.composed(url(frame, aachen)) })
        assertIs<MapResourceLoad.Failed>(withTimeout(5.seconds) { server.tiles.composed(url(server.tiles.frame(dwdOnly), hamburg)) })
        server.tiles.close()
    }

    @Test
    fun `a slow part holds up its own tile and no other`() = runBlocking {
        val server = Server(gated = setOf("nl-1"))
        val frame = server.tiles.frame(hx)
        val slow = async { server.tiles.composed(url(frame, aachen)) }
        withTimeout(5.seconds) { server.started.await() }
        // Meanwhile a DWD-only tile of the same frame is made at once.
        assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { server.tiles.composed(url(frame, hamburg)) })
        assertTrue(slow.isActive)
        server.release.complete(Unit)
        val got = assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { slow.await() })
        assertTrue(assertNotNull(got.expires) > Clock.System.now() + 30.minutes)
        server.tiles.close()
    }

    @Test
    fun `a tile nobody waits for any more is not composed on, and its parts not fetched on`() = runBlocking {
        val server = Server(gated = setOf("nl-1"))
        val frame = server.tiles.frame(hx)
        val load = launch(start = CoroutineStart.UNDISPATCHED) { server.tiles.composed(url(frame, aachen)) }
        withTimeout(5.seconds) { server.started.await() }
        load.cancelAndJoin()
        withTimeout(5.seconds) { server.tiles.awaitComposed() }
        withTimeout(5.seconds) { server.cancelledOnce.await() }
        assertEquals(1, server.cancelled.get())
        server.tiles.close()
    }

    @Test
    fun `a composition a prefetch started runs on when the prefetch gives up`() = runBlocking {
        val server = Server(gated = setOf("nl-1"))
        val frame = server.tiles.frame(hx)
        val prefetch = launch(start = CoroutineStart.UNDISPATCHED) { server.tiles.composed(url(frame, aachen), remember = false) }
        withTimeout(5.seconds) { server.started.await() }
        prefetch.cancelAndJoin()
        val map = async(start = CoroutineStart.UNDISPATCHED) { server.tiles.composed(url(frame, aachen)) }
        server.release.complete(Unit)
        assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { map.await() })
        assertEquals(1, server.calls("nl-1"))
        assertEquals(0, server.cancelled.get())
        server.tiles.close()
    }

    /**
     * The map's view at camera zoom 7 around Hamburg, a phone's size. A place is in it when it meets the circle around
     * the view (it may be rotated): 7.4 to 12.6 degrees east, so Brussels is outside it.
     */
    private val hamburgView = PreviewPlan.View(10.0, 53.55, 7.0, 400.0, 870.0)
    private val brussels = tileAt(7, 4.35, 50.85)

    @Test
    fun `tiles in view count the places at the view zoom in the view, not coarser ones or those of another view`() = runBlocking {
        val server = Server()
        val frame = server.tiles.frame(hx)
        assertTrue(frame.maxZoom >= 7, "the frame is drawn at the view zoom")
        withTimeout(5.seconds) {
            server.tiles.composed(url(frame, hamburg))
            server.tiles.composed(url(frame, tileAt(5, 10.0, 53.55)))
            server.tiles.composed(url(frame, brussels))
        }
        assertEquals(3, server.tiles.places(frame, listOf(frame.signature), 7).size, "the places the map asked for")
        assertEquals(1, server.tiles.tilesInView(frame, listOf(frame.signature), 7, hamburgView))
        server.tiles.close()
    }

    @Test
    fun `readiness in a view waits only for the places in it, not those remembered from before a pan`() = runBlocking {
        val server = Server()
        val frame = server.tiles.frame(hx)
        withTimeout(5.seconds) { server.tiles.composed(url(frame, brussels)) }
        val asks = server.tiles.mounted(frame.signature)
        withTimeout(5.seconds) { server.tiles.composed(url(frame, hamburg)) }
        val anywhere = server.tiles.progress(frame, listOf(frame.signature))
        assertEquals(setOf(url(frame, brussels), url(frame, hamburg)), anywhere.expected)
        assertTrue(url(frame, brussels) !in anywhere.delivered, "Brussels's tile is never asked for again in this view")
        val inView = server.tiles.progress(frame, listOf(frame.signature), hamburgView)
        assertEquals(setOf(url(frame, hamburg)), inView.expected)
        assertEquals(inView.expected, inView.delivered)
        server.tiles.unmounted(frame.signature, asks)
        server.tiles.close()
    }

    @Test
    fun `the map's asks for a composed frame count towards its readiness`() = runBlocking {
        val server = Server()
        val frame = server.tiles.frame(hx)
        val asks = server.tiles.mounted(frame.signature)
        withTimeout(5.seconds) { server.tiles.composed(url(frame, aachen)) }
        val progress = server.tiles.progress(frame, listOf(frame.signature))
        assertEquals(setOf(url(frame, aachen)), progress.expected)
        assertEquals(progress.expected, progress.delivered)
        assertEquals(0, progress.waiting)
        server.tiles.unmounted(frame.signature, asks)
        server.tiles.close()
    }

    @Test
    fun `when a frame stays mounted then its answered asks survive, and a new mount starts over`() = runBlocking {
        val server = Server()
        val frame = server.tiles.frame(hx)
        val asks = server.tiles.mounted(frame.signature)
        withTimeout(5.seconds) { server.tiles.composed(url(frame, aachen)) }
        val answered = server.tiles.progress(frame, listOf(frame.signature))
        // A look change (hidden to ahead and back) keeps the mounted record, so the answered asks still count.
        val again = server.tiles.progress(frame, listOf(frame.signature))
        assertEquals(answered.expected, again.expected)
        assertEquals(setOf(url(frame, aachen)), again.delivered)
        assertEquals(0, again.waiting)
        server.tiles.unmounted(frame.signature, asks)
        server.tiles.mounted(frame.signature)
        assertTrue(server.tiles.progress(frame, listOf(frame.signature)).delivered.isEmpty(), "a new record knows no answers")
        server.tiles.close()
    }

    @Test
    fun `a preload composes and keeps a tile and reports its size`() = runBlocking {
        val server = Server()
        val frame = server.tiles.frame(hx)
        val bytes = withTimeout(5.seconds) { server.tiles.preload(url(frame, aachen)) }
        assertTrue(bytes > 0)
        val calls = server.calls("nl-1")
        val got = assertIs<MapResourceLoad.Bytes>(withTimeout(5.seconds) { server.tiles.composed(url(frame, aachen)) })
        assertEquals(bytes, got.bytes.size.toLong())
        assertEquals(calls, server.calls("nl-1"), "the tile was kept, so no part is fetched again")
        server.tiles.close()
    }

    @Test
    fun `places are those the map asked for at the zoom it draws now or coarser, capped at the frame's zoom`() = runBlocking {
        val server = Server()
        val frame = FramePlan.of(hx, "classic", maxZoom = ZoomPolicy.PLAYBACK_MAX_ZOOM).also { server.tiles.register(it) }
        val up = tileAt(6, 6.08, 50.78)
        withTimeout(5.seconds) {
            server.tiles.composed(url(frame, aachen))
            server.tiles.composed(url(frame, up))
        }
        val like = listOf(frame.signature)
        // The coarser tile is a placeholder the map asks with every frame, so it is kept.
        assertEquals(listOf(url(frame, aachen), url(frame, up)), server.tiles.places(frame, like, tileZoom = 7))
        // Deeper than the frame goes: its tiles at its own zoom.
        assertEquals(listOf(url(frame, aachen), url(frame, up)), server.tiles.places(frame, like, tileZoom = 10))
        // Zoomed out: the tiles asked at z7 before are not the ones drawn now.
        assertEquals(listOf(url(frame, up)), server.tiles.places(frame, like, tileZoom = 6))
        server.tiles.close()
    }

    @Test
    fun `previews keep only the places asked at the preview zoom that meet the view, the latest first`() = runBlocking {
        val server = Server()
        val frame = FramePlan.of(hx, "classic", maxZoom = ZoomPolicy.PLAYBACK_MAX_ZOOM).also { server.tiles.register(it) }
        // Aachen at z9 is drawn at z7, so its previews are z4 tiles.
        val view = PreviewPlan.View(lon = 6.08, lat = 50.78, zoom = 9.0, widthDp = 400.0, heightDp = 870.0)
        assertEquals(4, PreviewPlan.zoomFor(view, frame))
        val here = tileAt(4, 6.08, 50.78)
        val below = tileAt(3, 6.08, 50.78)
        val away = tileAt(4, -3.7, 40.4) // Madrid, a view left behind
        val finer = tileAt(6, 6.08, 50.78) // asked, but finer than a preview
        withTimeout(5.seconds) {
            server.tiles.composed(url(frame, below))
            server.tiles.composed(url(frame, away))
            server.tiles.composed(url(frame, finer))
            server.tiles.composed(url(frame, here))
        }
        val previews = server.tiles.previews(frame, listOf(frame.signature), tileZoom = 7, view = view)
        assertEquals(listOf(url(frame, here), url(frame, below)), previews.take(2))
        assertTrue(url(frame, away) !in previews, "a place from another view is no preview of this one")
        assertTrue(url(frame, finer) !in previews, "a place finer than the preview zoom is no preview")
        server.tiles.close()
    }

    @Test
    fun `warming works out the masks at the composed tiles, no deeper than the frame goes`() = runBlocking {
        val server = Server()
        val frame = FramePlan.of(hx, "classic", maxZoom = ZoomPolicy.PLAYBACK_MAX_ZOOM).also { server.tiles.register(it) }
        withTimeout(5.seconds) { server.tiles.warm(frame, 50.78, 6.08, zoom = 10.0).join() }
        val masked = server.tiles.maskedTiles()
        assertTrue(masked.isNotEmpty(), "the border tiles around Aachen are cut")
        assertTrue(masked.all { (z, _, _) -> z == ZoomPolicy.PLAYBACK_MAX_ZOOM }, "$masked")
        // Within two tiles of the camera's, at the address the composer asks for.
        assertTrue(masked.all { (_, x, y) -> x in aachen.x - 2..aachen.x + 2 && y in aachen.tmsY - 2..aachen.tmsY + 2 })
        assertEquals(0, server.total, "warming fetches nothing")
        server.tiles.close()
    }
}
