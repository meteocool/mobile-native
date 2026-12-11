package com.meteocool.app.map

import com.meteocool.app.resources.Res
import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.FrameReadiness
import com.meteocool.shared.radar.NetworkCoverage
import com.meteocool.shared.radar.NetworkPolygons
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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.time.Clock
import kotlin.time.TimeMark
import kotlin.time.TimeSource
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

    /**
     * Works out, off the main thread, what cutting the tiles of [layers] around [lat]/[lon] at map [zoom] takes: the
     * network polygons, each tile's cut shape and its pieces' pixel masks. Called at start-up with the first frame
     * and the saved camera, so the first tiles the map asks for are not held up by that work, which on a cold start
     * costs more than the tiles themselves.
     */
    fun warm(layers: List<RadarLayerPlan.TileLayer>, lat: Double, lon: Double, zoom: Double) {
        fetches.launch {
            NetworkPolygons.warm()
            val z = floor(zoom).toInt().coerceIn(0, MAX_WARM_ZOOM)
            val n = 1 shl z
            val rad = lat.coerceIn(-85.0, 85.0) * PI / 180
            val cx = ((lon + 180) / 360 * n).toInt().coerceIn(0, n - 1)
            // The radar tiles are TMS: y counts from the south.
            val cy = n - 1 - ((1 - ln(tan(rad) + 1 / cos(rad)) / PI) / 2 * n).toInt().coerceIn(0, n - 1)
            val places = (cy - WARM_REACH..cy + WARM_REACH).filter { it in 0 until n }.flatMap { y ->
                (cx - WARM_REACH..cx + WARM_REACH).map { x -> Triple(z, (x % n + n) % n, y) }
            }
            for (layer in layers) {
                val cut = layer.cut ?: continue
                val deepest = layer.maxZoom
                for ((pz, px, py) in places) {
                    val up = if (deepest == null) 0 else (pz - deepest).coerceAtLeast(0)
                    val (tz, tx, ty) = Triple(pz - up, px shr up, py shr up)
                    if (!layer.has(tz, tx, ty)) continue
                    val shape = shapeOf(cut, tz, tx, ty) as? TileCut.Shape.Crossed ?: continue
                    maskOf(shape, tz, tx, ty, WARM_TILE_SIZE)
                }
            }
        }
    }

    /** Suspends until none of [tileIds]' tiles is being fetched any more. */
    suspend fun awaitSettled(tileIds: Collection<String>) {
        val ids = tileIds.toSet()
        while (synchronized(lock) { inFlight.values.any { it.tileId in ids } }) delay(SETTLE_POLL)
    }

    /**
     * Notes that the map has just mounted a layer of [tileId]: what it asks for from now on is what [progress]
     * reports. What it got before, for a source since removed, does not count: the new source asks again.
     */
    fun mounted(tileId: String) = synchronized(lock) {
        progress[tileId] = Progress(TimeSource.Monotonic.markNow())
        while (progress.size > MAX_INDEXES) progress.remove(progress.keys.first())
    }

    /**
     * What the map did with [layers]' tiles since they were mounted ([mounted]), for [FrameReadiness]: the tiles
     * expected are those at the places it asked for [likeIds]' tiles, as [prefetch] fetches them.
     */
    fun progress(layers: List<RadarLayerPlan.TileLayer>, likeIds: Collection<String>): FrameReadiness.Progress {
        val expected = layers.flatMapTo(HashSet()) { urlsAt(it, likeIds) }
        return synchronized(lock) {
            val each = layers.map { progress[it.tileId] }
            val known = each.filterNotNull()
            FrameReadiness.Progress(
                expected = expected,
                delivered = known.flatMapTo(HashSet()) { it.delivered },
                waiting = known.sumOf { it.waiting },
                sinceAsk = known.mapNotNull { it.lastAsk?.elapsedNow() }.minOrNull(),
                sinceDelivery = known.mapNotNull { it.lastDelivery?.elapsedNow() }.minOrNull(),
                // The youngest layer's, and none while a layer is not mounted yet.
                sinceMount = if (null in each) null else known.minOfOrNull { it.mount.elapsedNow() },
            )
        }
    }

    /** Stops what is still being fetched. */
    fun close() = fetches.cancel()

    internal suspend fun radar(url: String, remember: Boolean = true): MapResourceLoad {
        val (upstream, palette) = TileUrls.paletteOf(url) ?: return failed(MapResourceError.NotFound, url)
        if (!remember) return answer(url, upstream, palette, remember = false)
        // The map asks: recorded for [progress] if the tile's layer is mounted.
        val asked = place(upstream)?.first?.let { tileId ->
            synchronized(lock) {
                progress[tileId]?.apply {
                    waiting++
                    lastAsk = TimeSource.Monotonic.markNow()
                }
            }
        }
        var answered = false
        try {
            return answer(url, upstream, palette, remember = true).also { answered = true }
        } finally {
            if (asked != null) synchronized(lock) {
                asked.waiting--
                if (answered) {
                    asked.delivered += url
                    asked.lastDelivery = TimeSource.Monotonic.markNow()
                }
            }
        }
    }

    private suspend fun answer(url: String, upstream: String, palette: String, remember: Boolean): MapResourceLoad {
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
                // Value tiles are recoloured through their palette, and a cut one has its cut pixels pointed at a
                // transparent entry, without decoding it to colours; anything else is decoded.
                // This runs on [fetches]' Dispatchers.Default: the pixel masks are built here, never on the main thread.
                val out = when (val shape = shapeAt(url, upstream)) {
                    is TileCut.Shape.Settled -> RadarPng.colour(body, lut)
                    is TileCut.Shape.Crossed -> cutIndexed(body, lut, shape, upstream)
                } ?: run {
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

    /** Tile [png] coloured with [lut] and cut to [shape] by [RadarPng.cut]; null when it needs decoding instead. */
    private fun cutIndexed(png: ByteArray, lut: IntArray, shape: TileCut.Shape.Crossed, upstream: String): ByteArray? {
        val size = RadarPng.squareSize(png) ?: return null
        val (_, at) = place(upstream) ?: return null
        return when (val mask = maskOf(shape, at.first, at.second, at.third, size)) {
            TileMask.Whole -> RadarPng.colour(png, lut)
            TileMask.Empty -> null
            is TileMask.Partial -> RadarPng.cut(png, lut, mask)
        }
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

    /** What the map asked of a mounted layer's tiles and was answered ([mounted], [progress]). */
    private class Progress(val mount: TimeMark) {
        val delivered = HashSet<String>()
        var waiting = 0
        var lastAsk: TimeMark? = null
        var lastDelivery: TimeMark? = null
    }

    private val progress = LinkedHashMap<String, Progress>()
    private val cache = TileCache(CACHE_BYTES)
    private val inFlight = HashMap<String, Fetch>()
    private val fetches = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private companion object {
        /** About two dozen frames of zoomed-out tiles; a coloured tile is as small as it came. */
        const val CACHE_BYTES = 24 * 1024 * 1024
        const val MAX_PLACES = 64
        const val PREFETCH_PARALLEL = 6
        /** [warm] works out the tiles up to two places around the camera's, a phone screen's worth and its border. */
        const val WARM_REACH = 2
        /** Deeper than any radar layer goes; past it, [warm]'s tiles are their overzoomed parents anyway. */
        const val MAX_WARM_ZOOM = 14
        /** The radar tiles' size, which the masks are computed for. */
        const val WARM_TILE_SIZE = 512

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
