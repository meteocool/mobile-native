package com.meteocool.app.map

import com.meteocool.app.resources.Res
import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.NetworkCoverage
import com.meteocool.shared.radar.RadarLayerPlan
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.RadarPng
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import com.meteocool.shared.radar.TileCache
import com.meteocool.shared.radar.TileIndex
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.io.IOException
import org.maplibre.compose.resource.MapResourceError
import org.maplibre.compose.resource.MapResourceLoad
import org.maplibre.compose.resource.MapResourceLoadRequest
import org.maplibre.compose.resource.MapResourceProvider
import org.maplibre.compose.resource.MapResourceRequest
import org.jetbrains.compose.resources.ExperimentalResourceApi
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * Answers the two kinds of request the map must not send to the network as they are:
 *
 * - radar tiles, marked with a palette by [TileUrls.radar]. They are served as grayscale
 *   bytes (`rvp6-u8`); this fetches one, colours it with [RadarLut] (through [RadarPng],
 *   which rewrites only the palette) and hands MapLibre the coloured PNG. Coloured tiles
 *   are kept in a [TileCache], so playback and [prefetch] fetch each tile once. The
 *   colouring lives here, in common code, so both platforms draw the same colours from
 *   the same tested table. A tile the map asked for is fetched only while someone waits for
 *   it: when the map stops waiting and nobody else does, the fetch is cancelled. Zooming makes
 *   MapLibre ask for, then drop, hundreds of tiles; if those kept running they would fill the
 *   HTTP engine's few connections per host, and the tiles the map still needs would queue
 *   behind them until they time out. A fetch a [prefetch] started runs to the end even when
 *   the prefetch gives up (its time limit, or a pause): it is for a tile the map is about to
 *   show, and at most [PREFETCH_PARALLEL] are open per prefetch. MapLibre keeps a failed tile
 *   and does not ask again, so a fetch that fails to connect is tried [CONNECTION_RETRIES]
 *   more times before it reports the failure;
 * - glyphs, from the Noto Sans ranges bundled as Compose resources.
 */
class MapResources(private val client: HttpClient) : MapResourceProvider {

    override fun accepts(request: MapResourceRequest): Boolean =
        request.url.startsWith(GLYPH_PREFIX) || TileUrls.paletteOf(request.url) != null

    override suspend fun load(request: MapResourceLoadRequest): MapResourceLoad =
        if (request.url.startsWith(GLYPH_PREFIX)) glyphs(request.url) else radar(request.url)

    /**
     * Tells the provider which tiles [tileId] has ([index]) and where its network may draw ([keep]), so the
     * tiles it lacks or would not draw are answered here instead of being asked for. Keeps the most recent
     * [MAX_INDEXES]. With neither, every tile is asked for.
     */
    fun register(tileId: String, index: TileIndex?, keep: NetworkCoverage.Box? = null) = synchronized(lock) {
        indexes.remove(tileId)
        if (index == null && keep == null) return@synchronized
        indexes[tileId] = Known(index, keep)
        while (indexes.size > MAX_INDEXES) indexes.remove(indexes.keys.first())
    }

    internal fun exists(upstream: String): Boolean {
        val (tileId, at) = place(upstream) ?: return true
        val known = synchronized(lock) { indexes[tileId] } ?: return true
        val (z, x, y) = at
        return NetworkCoverage.keeps(known.keep, z, x, y) && known.index?.has(z, x, y) != false
    }

    /**
     * Fetches [layers]' tiles into the cache before the map asks for them, at the places the
     * map asked for [likeIds]' tiles (the frames it draws now), so the next playback step finds
     * them ready. Only layers with an index are fetched, and only the tiles their index has:
     * without one, every place another network covers would be a request in vain.
     */
    suspend fun prefetch(layers: List<RadarLayerPlan.TileLayer>, likeIds: Collection<String>) {
        val urls = layers.flatMap { layer -> if (layer.index == null) emptyList() else urlsAt(layer, likeIds) }
        val gate = Semaphore(PREFETCH_PARALLEL)
        coroutineScope {
            urls.forEach { url -> launch { gate.withPermit { radar(url, remember = false) } } }
        }
    }

    /**
     * Whether every tile of [layers] at the places the map asked for [likeIds]' tiles is cached,
     * so the map can draw them at once. False when that is not known: a layer without an index,
     * or no place asked for yet.
     */
    fun cached(layers: List<RadarLayerPlan.TileLayer>, likeIds: Collection<String>): Boolean {
        val urls = layers.flatMap { layer -> if (layer.index == null) return false else urlsAt(layer, likeIds) }
        return urls.isNotEmpty() && synchronized(lock) { urls.all { it in cache } }
    }

    /**
     * [layer]'s tiles at the places the map asked for [likeIds]' tiles: a place deeper than the layer goes
     * (its [RadarLayerPlan.TileLayer.maxZoom]) becomes the tile covering it there, as the map overzooms it.
     */
    private fun urlsAt(layer: RadarLayerPlan.TileLayer, likeIds: Collection<String>): List<String> {
        val requestedPlaces = synchronized(lock) { likeIds.flatMap { requested[it].orEmpty() } }
        val deepest = layer.maxZoom
        val places = requestedPlaces.map { (z, x, y) ->
            val up = if (deepest == null) 0 else (z - deepest).coerceAtLeast(0)
            Triple(z - up, x shr up, y shr up)
        }.toSet()
        return places.filter { (z, x, y) -> layer.has(z, x, y) && !blank(layer.cut, z, x, y) }
            .map { (z, x, y) -> layer.url.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y") }
    }

    /** Suspends until none of [tileIds]' tiles is being fetched any more. */
    suspend fun awaitSettled(tileIds: Collection<String>) {
        val ids = tileIds.toSet()
        while (synchronized(lock) { inFlight.values.any { it.tileId in ids } }) delay(SETTLE_POLL)
    }

    /** Stops what is still being fetched. */
    fun close() = fetches.cancel()

    internal suspend fun radar(url: String, remember: Boolean = true): MapResourceLoad {
        val (upstream, palette) = TileUrls.paletteOf(url) ?: return failed(MapResourceError.NotFound, url)
        if (remember) place(upstream)?.let { (tileId, at) -> rememberPlace(tileId, at) }
        // A tile id's tiles never change, so MapLibre may keep what it gets for as long as the timeline does.
        val expires = Clock.System.now() + TILE_LIFETIME
        // A tile the frame's index rules out is answered here: no round trip, and no 404 for MapLibre to retry.
        // So is one its cut leaves nothing of: a network's tile outside its own ground, DWD's inside the holes.
        if (!exists(upstream) || shapeAt(url, upstream) == EMPTY) return MapResourceLoad.NoContent(expires = expires)
        synchronized(lock) { cache.hit(url) }?.let { return MapResourceLoad.Bytes(it, expires = expires) }
        // One fetch per tile, shared by the map and a prefetch. One the map started runs only while someone waits
        // for it: fetches the map dropped (a zoom or a pan away) would otherwise hold the engine's few connections
        // and starve the tiles it needs now, which then time out, and MapLibre does not retry a failed tile.
        // One a prefetch started or joined is kept to the end, so a prefetch cut off by its time limit or a pause
        // doesn't throw away a half-downloaded tile the map asks for a moment later.
        val fetch = synchronized(lock) {
            val running = inFlight[url]?.also {
                it.awaiters++
                if (!remember) it.prefetched = true
            }
            running ?: Fetch(place(upstream)?.first ?: "", fetches.async { fetch(url, upstream, palette) }, prefetched = !remember).also { created ->
                inFlight[url] = created
                created.job.invokeOnCompletion { synchronized(lock) { if (inFlight[url] === created) inFlight.remove(url) } }
            }
        }
        try {
            return fetch.job.await()
        } finally {
            release(url, fetch)
        }
    }

    /**
     * Ends one wait for [fetch]. The last one to leave cancels a fetch the map started that has not finished, and
     * takes it out of [inFlight] in the same step, so nobody can attach to a job that is being cancelled. A
     * prefetched one runs on; its completion takes it out.
     */
    private fun release(url: String, fetch: Fetch) = synchronized(lock) {
        fetch.awaiters--
        if (fetch.awaiters == 0 && !fetch.prefetched && !fetch.job.isCompleted) {
            if (inFlight[url] === fetch) inFlight.remove(url)
            fetch.job.cancel()
        }
    }

    /**
     * Fetches and colours one tile. A request that fails to connect or times out (for instance after waiting
     * behind others for the engine's connections) is tried again after [RETRY_BACKOFF], then twice that, up to
     * [CONNECTION_RETRIES] times; only then is the tile [MapResourceError.Connection], which MapLibre keeps.
     * Only an [IOException] counts as such a failure (Ktor's connect, socket and request timeouts are
     * IOExceptions too); anything else is no reason to ask again and fails the tile at once
     * as [MapResourceError.Server].
     */
    private suspend fun fetch(url: String, upstream: String, palette: String): MapResourceLoad {
        repeat(CONNECTION_RETRIES) { attempt ->
            try {
                return fetchOnce(url, upstream, palette)
            } catch (e: IOException) {
                delay(RETRY_BACKOFF * (attempt + 1))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return failed(MapResourceError.Server, e.message ?: upstream)
            }
        }
        return try {
            fetchOnce(url, upstream, palette)
        } catch (e: IOException) {
            failed(MapResourceError.Connection, e.message ?: upstream)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(MapResourceError.Server, e.message ?: upstream)
        }
    }

    /** One attempt at [fetch]; throws when the request itself fails. */
    private suspend fun fetchOnce(url: String, upstream: String, palette: String): MapResourceLoad {
        val expires = Clock.System.now() + TILE_LIFETIME
        val response = client.get(upstream)
        return when {
            // The radar covers only part of the world; tiles outside it don't exist. Kept only briefly:
            // a frame can be published before all its tiles are uploaded.
            response.status == HttpStatusCode.NotFound || response.status == HttpStatusCode.Forbidden ->
                MapResourceLoad.NoContent(expires = Clock.System.now() + MISSING_LIFETIME)
            !response.status.isSuccess() -> failed(MapResourceError.Server, "${response.status} for $upstream")
            else -> {
                val body = response.bodyAsBytes()
                val lut = RadarLut.forPalette(palette)
                // Value tiles are recoloured through their palette; anything else is decoded.
                // A cut tile is decoded, so its cut pixels can be cleared before they are coloured.
                // This runs on [fetches]' Dispatchers.Default: the pixel masks are built here, never on the main thread.
                val shape = shapeAt(url, upstream)
                val out = (if (shape is TileCut.Shape.Settled) RadarPng.colour(body, lut) else null) ?: run {
                    val image = PngCodec.decode(body)
                        ?: return failed(MapResourceError.Server, "not a PNG: $upstream")
                    cut(image, url, upstream)
                    RadarLut.paint(image.pixels, lut)
                    PngCodec.encode(image)
                }
                synchronized(lock) { cache.put(url, out) }
                MapResourceLoad.Bytes(out, expires = expires)
            }
        }
    }

    @OptIn(ExperimentalResourceApi::class)
    private suspend fun glyphs(url: String): MapResourceLoad {
        // app://glyphs/Noto%20Sans%20Regular/0-255.pbf -> files/glyphs/NotoSansRegular/0-255.pbf
        val (fontStack, range) = url.removePrefix(GLYPH_PREFIX).split('/', limit = 2)
            .takeIf { it.size == 2 } ?: return failed(MapResourceError.NotFound, url)
        val font = fontStack.replace("%20", "").replace(" ", "").substringBefore("%2C").substringBefore(',')
        return try {
            MapResourceLoad.Bytes(Res.readBytes("files/glyphs/$font/$range"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Only Latin, Greek, Cyrillic and punctuation are bundled.
            MapResourceLoad.NoContent()
        }
    }

    private fun failed(reason: MapResourceError, message: String) = MapResourceLoad.Failed(reason, message)

    /**
     * How the tile at [url] is left by its [TileCut] ([TileUrls.cutOf]), from the polygons alone, without a pixel
     * ([TileCut.shape]); [WHOLE] when it has no cut or its place can't be read. Cheap enough for any thread.
     */
    private fun shapeAt(url: String, upstream: String): TileCut.Shape {
        val cut = TileCut.parse(TileUrls.cutOf(url)) ?: return WHOLE
        val (_, at) = place(upstream) ?: return WHOLE
        return shapeOf(cut, at.first, at.second, at.third)
    }

    private fun blank(cut: TileCut?, z: Int, x: Int, y: Int): Boolean = cut != null && shapeOf(cut, z, x, y) == EMPTY

    /**
     * Clears the pixels of decoded tile [image] that its cut at [url] takes away. A tile that is not square can't
     * take a mask computed for a square and is drawn uncut, which is logged. A pass over every pixel: not for the
     * main thread.
     */
    internal fun cut(image: Pixels, url: String, upstream: String) {
        val shape = shapeAt(url, upstream) as? TileCut.Shape.Crossed ?: return
        if (image.width != image.height) {
            println("MapResources: a ${image.width}x${image.height} tile is not square, so it is drawn uncut: $upstream")
            return
        }
        val (_, at) = place(upstream) ?: return
        when (val mask = maskOf(shape, at.first, at.second, at.third, image.width)) {
            TileMask.Whole -> Unit
            TileMask.Empty -> image.pixels.fill(0)
            is TileMask.Partial -> mask.apply(image.pixels)
        }
    }

    /** [cut]'s shape of tile [z]/[x]/[y], remembered: playback asks for the same tiles again each step. */
    private fun shapeOf(cut: TileCut, z: Int, x: Int, y: Int): TileCut.Shape {
        val key = "${cut.param}/$z/$x/$y"
        synchronized(lock) { shapes[key]?.let { return it } }
        val shape = cut.shape(z, x, y)
        synchronized(lock) {
            shapes[key] = shape
            while (shapes.size > MAX_SHAPES) shapes.remove(shapes.keys.first())
        }
        return shape
    }

    /**
     * The pixel mask [shape] leaves of tile [z]/[x]/[y], [size] square: each crossing piece's mask, remembered per
     * piece and tile, combined. DWD's tile is holed by another set of networks on each step, but by the same pieces,
     * so the steps share them. A piece's mask is a pass over every pixel: call this off the main thread.
     */
    private fun maskOf(shape: TileCut.Shape.Crossed, z: Int, x: Int, y: Int, size: Int): TileMask =
        TileCut.combine(size, shape.pieces.map { piece -> piece to insideOf(piece, z, x, y, size) })

    private fun insideOf(piece: TileCut.Piece, z: Int, x: Int, y: Int, size: Int): TileMask {
        val key = "${piece.key}/$z/$x/$y/$size"
        synchronized(lock) { masks[key]?.let { masks.remove(key); masks[key] = it; return it } }
        val mask = piece.inside(z, x, y, size)
        synchronized(lock) {
            masks[key] = mask
            while (masks.size > MAX_MASKS) masks.remove(masks.keys.first())
        }
        return mask
    }

    /** The tile id and z/x/y of a radar tile's upstream URL, `.../<tileId>/<z>/<x>/<y>.png`. */
    private fun place(upstream: String): Pair<String, Triple<Int, Int, Int>>? {
        val parts = upstream.substringBefore('?').split('/')
        if (parts.size < 4) return null
        val z = parts[parts.size - 3].toIntOrNull() ?: return null
        val x = parts[parts.size - 2].toIntOrNull() ?: return null
        val y = parts[parts.size - 1].substringBefore('.').toIntOrNull() ?: return null
        return parts[parts.size - 4] to Triple(z, x, y)
    }

    private fun rememberPlace(tileId: String, at: Triple<Int, Int, Int>) = synchronized(lock) {
        val places = requested.remove(tileId) ?: LinkedHashSet()
        places.remove(at)
        places.add(at)
        while (places.size > MAX_PLACES) places.remove(places.first())
        requested[tileId] = places
        while (requested.size > MAX_INDEXES) requested.remove(requested.keys.first())
    }

    /**
     * A tile being fetched, with the number of loads and prefetches waiting for it, and whether a prefetch
     * started or joined it (then it is never cancelled). Guarded by [lock].
     */
    private class Fetch(
        val tileId: String,
        val job: Deferred<MapResourceLoad>,
        var prefetched: Boolean,
        var awaiters: Int = 1,
    )

    private val lock = SynchronizedObject()
    private val indexes = LinkedHashMap<String, Known>()

    /** What [register] was told about a tile id. */
    private data class Known(val index: TileIndex?, val keep: NetworkCoverage.Box?)

    /** Where the map asked for each tile id's tiles, most recent last. */
    private val masks = LinkedHashMap<String, TileMask>()
    private val shapes = LinkedHashMap<String, TileCut.Shape>()
    private val requested = LinkedHashMap<String, LinkedHashSet<Triple<Int, Int, Int>>>()
    private val cache = TileCache(CACHE_BYTES)
    private val inFlight = HashMap<String, Fetch>()
    private val fetches = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private companion object {
        /** About two dozen frames of zoomed-out tiles; a coloured tile is as small as it came. */
        const val CACHE_BYTES = 24 * 1024 * 1024
        const val MAX_PLACES = 64
        const val PREFETCH_PARALLEL = 6

        val WHOLE = TileCut.Shape.Settled(TileMask.Whole)
        val EMPTY = TileCut.Shape.Settled(TileMask.Empty)

        /** Shapes are a few bytes each; enough for every cut of a screen's tiles over a long playback. */
        const val MAX_SHAPES = 2048

        /** Up to 6 MB of partial piece masks (32 KB each), shared by every step: a screen's border tiles several times over. */
        const val MAX_MASKS = 192
        const val CONNECTION_RETRIES = 2
        val RETRY_BACKOFF = 300.milliseconds
        val SETTLE_POLL = 50.milliseconds

        const val GLYPH_PREFIX = "app://glyphs/"

        /** Enough for every loaded frame's tile and its networks' several times over. */
        const val MAX_INDEXES = 512

        val TILE_LIFETIME = 1.hours

        /** For a tile the index doesn't rule out but the server hasn't got (yet). */
        val MISSING_LIFETIME = 1.minutes
    }
}
