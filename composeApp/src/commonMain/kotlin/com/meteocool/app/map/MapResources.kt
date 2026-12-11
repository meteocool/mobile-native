package com.meteocool.app.map

import com.meteocool.app.map.tiles.ComposedTileStore
import com.meteocool.app.map.tiles.ValueTileStore
import com.meteocool.app.resources.Res
import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.ComposedFrame
import com.meteocool.shared.radar.FrameReadiness
import com.meteocool.shared.radar.LayerAsks
import com.meteocool.shared.radar.NetworkCoverage
import com.meteocool.shared.radar.NetworkPolygons
import com.meteocool.shared.radar.RadarLayerPlan
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.RadarPng
import com.meteocool.shared.radar.RadarTrace
import com.meteocool.shared.radar.ValuePng
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import com.meteocool.shared.radar.TileCache
import com.meteocool.shared.radar.TileAddress
import com.meteocool.shared.radar.TileIndex
import com.meteocool.shared.radar.tileZoomOf
import io.ktor.client.HttpClient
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.maplibre.compose.resource.MapResourceError
import org.maplibre.compose.resource.MapResourceLoad
import org.maplibre.compose.resource.MapResourceLoadRequest
import org.maplibre.compose.resource.MapResourceProvider
import org.maplibre.compose.resource.MapResourceRequest
import org.jetbrains.compose.resources.ExperimentalResourceApi
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.tan
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.TimeSource

/**
 * Answers the two kinds of request the map must not send to the network as they are:
 *
 * - radar tiles, marked with a palette by [TileUrls.radar]. They are served as grayscale
 *   bytes (`rvp6-u8`); this gets one from the [ValueTileStore], cuts it to its [TileCut],
 *   colours it with [RadarLut] (through [RadarPng], which rewrites only the palette) and hands
 *   MapLibre the coloured PNG. Coloured tiles are kept in a [TileCache] by their URL, palette
 *   and cut included, so playback and [prefetch] colour each tile once; the store keeps the
 *   downloads. The colouring lives here, in common code, so both platforms draw the same
 *   colours from the same tested table. How a tile is fetched (one fetch per tile, cancelled
 *   when nobody waits for it any more unless a [prefetch] started or joined it, retried when
 *   it fails to connect) is the store's; at most [PREFETCH_PARALLEL] are open per prefetch;
 * - composed radar tiles ([TileUrls.composed]): one tile per frame and place, made from the
 *   frame's parts by the [ComposedTileStore] on top of the same value tiles. The frame must be
 *   [register]ed first; its signature is what the map mounts and what [progress] counts;
 * - glyphs, from the Noto Sans ranges bundled as Compose resources.
 */
class MapResources(private val client: HttpClient) : MapResourceProvider {

    override fun accepts(request: MapResourceRequest): Boolean =
        request.url.startsWith(GLYPH_PREFIX) || TileUrls.paletteOf(request.url) != null || TileUrls.composedOf(request.url) != null

    override suspend fun load(request: MapResourceLoadRequest): MapResourceLoad = when {
        request.url.startsWith(GLYPH_PREFIX) -> glyphs(request.url)
        request.url.startsWith(TileUrls.COMPOSED_PREFIX) -> composed(request.url)
        else -> radar(request.url)
    }

    /** Tells the provider about a composed [frame], so its tiles ([TileUrls.composed]) can be made. Keeps the most recent [MAX_INDEXES]. */
    fun register(frame: ComposedFrame) = synchronized(lock) {
        frames.remove(frame.signature)
        frames[frame.signature] = frame
        while (frames.size > MAX_INDEXES) frames.remove(frames.keys.first())
    }

    /**
     * [prefetch] for a composed [frame]: composes its tiles at the places the map asked for [likeSignatures]' tiles,
     * so the next playback step finds them kept.
     */
    suspend fun prefetch(frame: ComposedFrame, likeSignatures: Collection<String>) {
        register(frame)
        val places = composedPlaces(frame, likeSignatures)
        val gate = Semaphore(PREFETCH_PARALLEL)
        coroutineScope {
            places.forEach { place -> launch { gate.withPermit { composed(place.url, remember = false) } } }
        }
        RadarTrace.line { "prefetch-end composed=${places.size}" }
    }

    /**
     * [prefetch] for every frame of [frames], nearest first: their composed tiles at the places the map asked for
     * [likeSignatures]' tiles, [PREFETCH_PARALLEL] at a time in all, in frame order. A tile is composed from its parts'
     * downloads, kept in the stores, so the loop's steps find them. When cancelled (a pause, a stop, or a new view)
     * it starts no more tiles and cancels those under way ([LoopPrefetch.run]). Returns how many tiles it covered.
     */
    suspend fun prefetchLoop(frames: List<ComposedFrame>, likeSignatures: Collection<String>): Int {
        val urls = frames.flatMap { frame ->
            register(frame)
            composedPlaces(frame, likeSignatures).map { it.url }
        }.distinct()
        val start = TimeSource.Monotonic.markNow()
        RadarTrace.line { "loop-prefetch start frames=${frames.size} tiles=${urls.size}" }
        var finished = false
        try {
            LoopPrefetch.run(urls, PREFETCH_PARALLEL) { url -> composed(url, remember = false) }
            finished = true
        } finally {
            RadarTrace.line { "loop-prefetch ${if (finished) "done" else "cancelled"} ms=${start.elapsedNow().inWholeMilliseconds}" }
        }
        return urls.size
    }

    /** [progress] for a composed [frame], mounted under its signature, at the places the map asked for [likeSignatures]' tiles. */
    fun progress(frame: ComposedFrame, likeSignatures: Collection<String>): FrameReadiness.Progress {
        val expected = composedPlaces(frame, likeSignatures)
        return synchronized(lock) { LayerAsks.progress(listOf(LayerAsks.Layer(progress[frame.signature], expected))) }
    }

    /** Suspends until no composed tile is being made any more. */
    suspend fun awaitComposed() = composer.awaitSettled()

    /**
     * [frame]'s tiles at the places the map asked for [likeSignatures]' tiles, a place deeper than the frame goes
     * becoming its tile there; only places the frame has a tile at.
     */
    private fun composedPlaces(frame: ComposedFrame, likeSignatures: Collection<String>): List<LayerAsks.Place> {
        val asked = synchronized(lock) { likeSignatures.flatMap { requested[it].orEmpty() } }
        val template = TileUrls.composed(frame.signature)
        return asked.map { (z, x, y) ->
            val up = (z - frame.maxZoom).coerceAtLeast(0)
            Triple(z - up, x shr up, y shr up)
        }.toSet().filter { (z, x, y) -> frame.recipe(z, x, y) != null }
            .map { (z, x, y) -> LayerAsks.Place(template.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y"), z) }
    }

    /** A composed tile: recorded for [progress] like [radar]'s, then [ComposedTileStore.get]. Never throws. */
    internal suspend fun composed(url: String, remember: Boolean = true): MapResourceLoad {
        val (signature, at) = TileUrls.composedOf(url) ?: return failed(MapResourceError.NotFound, url)
        val (z, x, y) = at
        val frame = synchronized(lock) { frames[signature] }
            ?: return MapResourceLoad.NoContent(expires = Clock.System.now() + ValueTileStore.MISSING_LIFETIME)
        if (!remember) return composedAnswer(frame, z, x, y, preload = true)
        rememberPlace(signature, at)
        val asks = synchronized(lock) { progress[signature]?.also { it.asked(url, z) } }
        var answered = false
        try {
            return composedAnswer(frame, z, x, y, preload = false).also { answered = true }
        } finally {
            if (asks != null) synchronized(lock) { if (answered) asks.answered(url) else asks.dropped(url) }
        }
    }

    /**
     * [composedLoad], with whatever it throws turned into a failed load: this answers MapLibre's native callback,
     * which on iOS can't take an exception.
     */
    private suspend fun composedAnswer(frame: ComposedFrame, z: Int, x: Int, y: Int, preload: Boolean): MapResourceLoad =
        try {
            composedLoad(frame, z, x, y, preload)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(MapResourceError.Server, e.message ?: "composed/$z/$x/$y")
        }

    /** The tracing only: the zoom of the tiles the map last asked for itself, to log where MapLibre switches. */
    private var askedZoom = -1

    private suspend fun composedLoad(frame: ComposedFrame, z: Int, x: Int, y: Int, preload: Boolean): MapResourceLoad {
        val lasting = Clock.System.now() + TILE_LIFETIME
        // No part has a tile here: the frame's indexes and cuts rule it out, with no request.
        val r = !preload
        if (r && RadarTrace.enabled) {
            val was = synchronized(lock) { askedZoom.also { askedZoom = z } }
            if (was != z) RadarTrace.line { "ask-zoom z=$z was=$was" }
        }
        val recipe = frame.recipe(z, x, y) ?: run {
            RadarTrace.line { "local r=$r composed/$z/$x/$y" }
            return MapResourceLoad.NoContent(expires = lasting)
        }
        // The same ask/hit/got lines as the old path's, so one trace analysis reads both.
        val asked = if (RadarTrace.enabled) {
            if (composer.cached(recipe) != null) RadarTrace.line { "hit r=$r ${recipe.key}" } else RadarTrace.line { "ask r=$r ${recipe.key}" }
            TimeSource.Monotonic.markNow()
        } else {
            null
        }
        val load = when (val got = composer.get(recipe, preload)) {
            is ComposedTileStore.Result.Bytes -> MapResourceLoad.Bytes(got.bytes, expires = got.expires ?: lasting)
            is ComposedTileStore.Result.Empty -> MapResourceLoad.NoContent(expires = got.expires ?: lasting)
            is ComposedTileStore.Result.Missing -> MapResourceLoad.NoContent(expires = got.expires)
            is ComposedTileStore.Result.Failed -> failed(got.reason, got.message)
        }
        if (asked != null) {
            RadarTrace.line { "got r=$r ms=${asked.elapsedNow().inWholeMilliseconds} ${load::class.simpleName} ${recipe.key}" }
        }
        return load
    }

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
        RadarTrace.line { "prefetch-end tiles=${urls.size}" }
    }

    /**
     * [layer]'s tiles at the places the map asked for [likeIds]' tiles: a place deeper than the layer goes
     * (its [RadarLayerPlan.TileLayer.maxZoom]) becomes the tile covering it there, as the map overzooms it.
     */
    private fun urlsAt(layer: RadarLayerPlan.TileLayer, likeIds: Collection<String>): List<String> =
        placesAt(layer, likeIds).map { it.url }

    /** [urlsAt] with the zoom of each tile. */
    private fun placesAt(layer: RadarLayerPlan.TileLayer, likeIds: Collection<String>): List<LayerAsks.Place> {
        val requestedPlaces = synchronized(lock) { likeIds.flatMap { requested[it].orEmpty() } }
        val deepest = layer.maxZoom
        val places = requestedPlaces.map { (z, x, y) ->
            val up = if (deepest == null) 0 else (z - deepest).coerceAtLeast(0)
            Triple(z - up, x shr up, y shr up)
        }.toSet()
        return places.filter { (z, x, y) -> layer.has(z, x, y) && !blank(layer.cut, z, x, y) }
            .map { (z, x, y) -> LayerAsks.Place(layer.url.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y"), z) }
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
            val z = tileZoomOf(zoom).coerceIn(0, MAX_WARM_ZOOM)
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

    /** Suspends until none of [tileIds]' tiles is being downloaded any more; colouring them is not waited for. */
    suspend fun awaitSettled(tileIds: Collection<String>) = values.awaitSettled(tileIds)

    /**
     * Notes that the map has just mounted a layer of [tileId]: what it asks for from now on is what [progress]
     * reports. What it got before, for a source since removed, does not count: the new source asks again.
     */
    fun mounted(tileId: String): LayerAsks = synchronized(lock) {
        val asks = LayerAsks()
        progress[tileId] = asks
        while (progress.size > MAX_INDEXES) progress.remove(progress.keys.first())
        asks
    }

    /**
     * Notes that the layer of [tileId] that [mounted] returned [asks] for has left the map. Its record goes, so a
     * layer mounted again is not ready until its new source has been answered; a record a later mount replaced stays.
     */
    fun unmounted(tileId: String, asks: LayerAsks) = synchronized(lock) {
        if (progress[tileId] === asks) progress.remove(tileId)
    }

    /**
     * The camera moved to another tile zoom ([tileZoomOf]): every mounted layer counts the zoom of its next asks, as when it was
     * mounted ([LayerAsks.rezoom]), so a zoom out is not read from the tiles of the zoom before.
     */
    fun rezoomed() = synchronized(lock) { progress.values.forEach { it.rezoom() } }

    /**
     * What the map did with [layers]' tiles since they were mounted ([mounted]), for [FrameReadiness]: the tiles
     * expected are those at the places it asked for [likeIds]' tiles, as [prefetch] fetches them.
     */
    fun progress(layers: List<RadarLayerPlan.TileLayer>, likeIds: Collection<String>): FrameReadiness.Progress {
        val expected = layers.map { placesAt(it, likeIds) }
        return synchronized(lock) {
            LayerAsks.progress(layers.mapIndexed { i, layer -> LayerAsks.Layer(progress[layer.tileId], expected[i]) })
        }
    }

    /** Stops what is still being fetched. */
    fun close() = fetches.cancel()

    internal suspend fun radar(url: String, remember: Boolean = true): MapResourceLoad {
        val (upstream, palette) = TileUrls.paletteOf(url) ?: return failed(MapResourceError.NotFound, url)
        if (!remember) return answer(url, upstream, palette, remember = false)
        // The map asks: recorded for [progress] if the tile's layer is mounted.
        val (tileId, at) = place(upstream) ?: return answer(url, upstream, palette, remember = true)
        val asks = synchronized(lock) { progress[tileId]?.also { it.asked(url, at.first) } }
        var answered = false
        try {
            return answer(url, upstream, palette, remember = true).also { answered = true }
        } finally {
            if (asks != null) synchronized(lock) { if (answered) asks.answered(url) else asks.dropped(url) }
        }
    }

    private suspend fun answer(url: String, upstream: String, palette: String, remember: Boolean): MapResourceLoad {
        if (remember) place(upstream)?.let { (tileId, at) -> rememberPlace(tileId, at) }
        // A tile id's tiles never change, so MapLibre may keep what it gets for as long as the timeline does.
        val expires = Clock.System.now() + TILE_LIFETIME
        // A tile the frame's index rules out is answered here: no round trip, and no 404 for MapLibre to retry.
        // So is one its cut leaves nothing of: a network's tile outside its own ground, DWD's inside the holes.
        if (!exists(upstream) || shapeAt(url, upstream) == EMPTY) {
            RadarTrace.line { "local r=$remember $upstream" }
            return MapResourceLoad.NoContent(expires = expires)
        }
        synchronized(lock) { cache.hit(url) }?.let {
            RadarTrace.line { "hit r=$remember $upstream" }
            return MapResourceLoad.Bytes(it, expires = expires)
        }
        RadarTrace.line { "ask r=$remember $upstream" }
        val asked = if (RadarTrace.enabled) TimeSource.Monotonic.markNow() else null
        // One fetch per tile, shared by the map and a prefetch, and by every palette and cut of the tile: the store's.
        val load = when (val got = values.get(upstream, preload = !remember)) {
            is ValueTileStore.Result.Missing -> MapResourceLoad.NoContent(expires = got.expires)
            is ValueTileStore.Result.Failed -> failed(got.reason, got.message)
            is ValueTileStore.Result.Bytes -> colouring(url, upstream, palette, got).await()
        }
        if (asked != null) {
            RadarTrace.line { "got r=$remember ms=${asked.elapsedNow().inWholeMilliseconds} ${load::class.simpleName} $upstream" }
        }
        return load
    }

    /**
     * The one colouring of [url], shared by the map and a prefetch that ask for it at once. It runs in [fetches], off
     * the main thread (the pixel masks are built there too), and to the end even when its callers leave: it is short,
     * and its tile is kept.
     */
    private fun colouring(url: String, upstream: String, palette: String, got: ValueTileStore.Result.Bytes): Deferred<MapResourceLoad> =
        synchronized(lock) {
            colourings[url] ?: fetches.async { colourSafely(url, upstream, palette, got) }.also { job ->
                colourings[url] = job
                job.invokeOnCompletion { synchronized(lock) { if (colourings[url] === job) colourings.remove(url) } }
            }
        }

    /**
     * [colour], with a tile that can't be coloured (a corrupt body, an unexpected size, a codec error) failed rather than
     * thrown: an exception must not reach MapLibre's native callback.
     */
    private fun colourSafely(url: String, upstream: String, palette: String, got: ValueTileStore.Result.Bytes): MapResourceLoad =
        try {
            colour(url, upstream, palette, got)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(MapResourceError.Server, e.message ?: upstream)
        }

    /**
     * Cuts and colours one downloaded tile and keeps the result. A tile left whole is only recoloured, through its
     * palette. A crossed one is read into its values in common code ([ValuePng]), cut and written again, unless its
     * mask leaves it whole after all. Only a tile that holds no values is decoded.
     */
    private fun colour(url: String, upstream: String, palette: String, got: ValueTileStore.Result.Bytes): MapResourceLoad {
        val expires = Clock.System.now() + TILE_LIFETIME
        val body = got.bytes
        val lut = RadarLut.forPalette(palette)
        val time = if (RadarTrace.enabled) Timings() else Timings.OFF
        val shape = shapeAt(url, upstream)
        val out = when (shape) {
            is TileCut.Shape.Settled -> time.paint { RadarPng.colour(body, lut) }
            is TileCut.Shape.Crossed -> cutValues(body, lut, shape, upstream, time)
        } ?: run {
            val image = time.decode { PngCodec.decode(body) }
                ?: return failed(MapResourceError.Server, "not a PNG: $upstream")
            time.cut { cut(image, url, upstream) }
            time.paint { RadarLut.paint(image.pixels, lut) }
            time.encode { PngCodec.encode(image) }
        }
        synchronized(lock) { cache.put(url, out) }
        got.download?.let { download ->
            RadarTrace.line {
                "net status=${download.status} head=${download.headMs} " +
                    "body=${download.bodyMs} in=${body.size} out=${out.size} slow=false " +
                    "procUs=${time.total} decUs=${time.decode} cutUs=${time.cut} paintUs=${time.paint} " +
                    "encUs=${time.encode} cut=${shape is TileCut.Shape.Crossed} $upstream"
            }
        }
        return MapResourceLoad.Bytes(out, expires = expires)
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
     * ([TileCut.shape]); [WHOLE] when it has no cut, or its place or its shape can't be read: drawn uncut rather than
     * throwing into MapLibre's callback. Cheap enough for any thread.
     */
    private fun shapeAt(url: String, upstream: String): TileCut.Shape = try {
        val cut = TileCut.parse(TileUrls.cutOf(url))
        val at = place(upstream)?.second
        if (cut == null || at == null) WHOLE else shapeOf(cut, at.first, at.second, at.third)
    } catch (e: Exception) {
        WHOLE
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
     * Tile [png] cut to [shape] and coloured with [lut] ([cutValues] with its mask). Null when it is not a square PNG
     * (or its place can't be read), so it is decoded instead.
     */
    private fun cutValues(png: ByteArray, lut: IntArray, shape: TileCut.Shape.Crossed, upstream: String, time: Timings): ByteArray? {
        val (_, at) = place(upstream) ?: return null
        val size = squareSizeOf(png) ?: return null
        val mask = time.cut { maskOf(shape, at.first, at.second, at.third, size) }
        return cutValues(png, lut, mask, time)
    }

    /**
     * Tile [png] cut by [mask] and coloured with [lut]. A mask that leaves it whole (the polygons cross the tile, its
     * pixels not) needs no cut: the tile is only recoloured, through its palette ([RadarPng.colour]). Otherwise it is
     * read into its values ([ValuePng.read]), cut, and written again ([ValuePng.write]). Null when it holds no
     * values, so it is decoded instead.
     */
    internal fun cutValues(png: ByteArray, lut: IntArray, mask: TileMask): ByteArray? = cutValues(png, lut, mask, Timings.OFF)

    private fun cutValues(png: ByteArray, lut: IntArray, mask: TileMask, time: Timings): ByteArray? {
        if (mask == TileMask.Whole) time.paint { RadarPng.colour(png, lut) }?.let { return it }
        val tile = time.decode { ValuePng.read(png) } ?: return null
        time.cut { tile.cut(mask) }
        return time.encode { ValuePng.write(tile, lut) }
    }

    /** The width of [png] from its IHDR, when it is a PNG as wide as high and at most [ValuePng.MAX_SIZE]; null otherwise. */
    private fun squareSizeOf(png: ByteArray): Int? {
        // 8 bytes signature, then the IHDR chunk: 4 bytes length, 4 bytes type, width and height.
        if (png.size < 24 || png[12] != 'I'.code.toByte() || png[13] != 'H'.code.toByte() ||
            png[14] != 'D'.code.toByte() || png[15] != 'R'.code.toByte()
        ) {
            return null
        }
        fun int(at: Int) = ((png[at].toInt() and 0xFF) shl 24) or ((png[at + 1].toInt() and 0xFF) shl 16) or
            ((png[at + 2].toInt() and 0xFF) shl 8) or (png[at + 3].toInt() and 0xFF)
        val width = int(16)
        return width.takeIf { it in 1..ValuePng.MAX_SIZE && it == int(20) }
    }

    /**
     * What one tile's steps took, in microseconds, for [RadarTrace]. [OFF] measures nothing: with tracing off no tile
     * allocates one or reads the clock.
     */
    private class Timings private constructor(private val on: Boolean) {
        constructor() : this(true)

        var decode = 0L
        var cut = 0L
        var paint = 0L
        var encode = 0L
        val total get() = decode + cut + paint + encode

        inline fun <T> decode(block: () -> T): T = timed(block) { decode += it }
        inline fun <T> cut(block: () -> T): T = timed(block) { cut += it }
        inline fun <T> paint(block: () -> T): T = timed(block) { paint += it }
        inline fun <T> encode(block: () -> T): T = timed(block) { encode += it }

        private inline fun <T> timed(block: () -> T, add: (Long) -> Unit): T {
            if (!on) return block()
            val mark = TimeSource.Monotonic.markNow()
            return block().also { add(mark.elapsedNow().inWholeMicroseconds) }
        }

        companion object {
            val OFF = Timings(false)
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
    private fun place(upstream: String) = ValueTileStore.placeOf(upstream)

    private fun rememberPlace(tileId: String, at: Triple<Int, Int, Int>) = synchronized(lock) {
        val places = requested.remove(tileId) ?: LinkedHashSet()
        places.remove(at)
        places.add(at)
        while (places.size > MAX_PLACES) places.remove(places.first())
        requested[tileId] = places
        while (requested.size > MAX_INDEXES) requested.remove(requested.keys.first())
    }

    private val lock = SynchronizedObject()
    private val indexes = LinkedHashMap<String, Known>()

    /** What [register] was told about a tile id. */
    private data class Known(val index: TileIndex?, val keep: NetworkCoverage.Box?)

    /** Where the map asked for each tile id's tiles, most recent last. */
    private val masks = LinkedHashMap<String, TileMask>()
    private val shapes = LinkedHashMap<String, TileCut.Shape>()
    private val requested = LinkedHashMap<String, LinkedHashSet<Triple<Int, Int, Int>>>()

    /** What the map asked of a mounted layer's tiles and was answered ([mounted], [progress]). */
    private val progress = LinkedHashMap<String, LayerAsks>()
    private val cache = TileCache(CACHE_BYTES)
    private val fetches = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val values = ValueTileStore(client, fetches)
    private val composer = ComposedTileStore(values, fetches, { piece, at: TileAddress, size -> insideOf(piece, at.z, at.x, at.tmsY, size) })

    /** The composed frames [register]ed, by signature. */
    private val frames = LinkedHashMap<String, ComposedFrame>()

    /** The colourings running ([colouring]), by coloured URL. */
    private val colourings = HashMap<String, Deferred<MapResourceLoad>>()

    private companion object {
        /**
         * About a dozen and a half frames of zoomed-out tiles; a coloured tile is as small as it came. With the
         * store's downloads ([ValueTileStore.CACHE_BYTES]) the 24 MB the coloured tiles had alone.
         */
        const val CACHE_BYTES = 16 * 1024 * 1024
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

        const val GLYPH_PREFIX = "app://glyphs/"

        /** Enough for every loaded frame's tile and its networks' several times over. */
        const val MAX_INDEXES = 512

        val TILE_LIFETIME = 1.hours
    }
}
