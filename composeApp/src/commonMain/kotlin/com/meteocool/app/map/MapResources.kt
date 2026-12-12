package com.meteocool.app.map

import com.meteocool.app.map.tiles.ComposedTileStore
import com.meteocool.app.map.tiles.ValueTileStore
import com.meteocool.app.resources.Res
import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.ComposedFrame
import com.meteocool.shared.radar.FrameReadiness
import com.meteocool.shared.radar.LayerAsks
import com.meteocool.shared.radar.NetworkPolygons
import com.meteocool.shared.radar.IndexedPng
import com.meteocool.shared.radar.PreviewImage
import com.meteocool.shared.radar.PreviewPlan
import com.meteocool.shared.radar.RadarTrace
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import com.meteocool.shared.radar.TileAddress
import com.meteocool.shared.radar.tileZoomOf
import io.ktor.client.HttpClient
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
 * - composed radar tiles ([TileUrls.composed]): one coloured tile per frame and place, made from the frame's parts
 *   (DWD's value tiles and the networks', each cut to its ground) by the [ComposedTileStore], on top of the
 *   [ValueTileStore]'s downloads. The colouring lives in common code, so both platforms draw the same colours from
 *   the same tested table. The frame must be [register]ed first; its signature is what the map mounts and what
 *   [progress] counts. How a value tile is fetched (one fetch per tile, cancelled when nobody waits for it any more
 *   unless a [preload] started or joined it, retried when it fails to connect) is the store's. What is preloaded,
 *   in which order and how many at once is [FramePreloader]'s;
 * - glyphs, from the Noto Sans ranges bundled as Compose resources.
 */
class MapResources(private val client: HttpClient) : MapResourceProvider {

    override fun accepts(request: MapResourceRequest): Boolean =
        request.url.startsWith(GLYPH_PREFIX) || request.url == MapStyle.PREVIEW_BLANK || TileUrls.composedOf(request.url) != null

    override suspend fun load(request: MapResourceLoadRequest): MapResourceLoad = when {
        request.url.startsWith(GLYPH_PREFIX) -> glyphs(request.url)
        request.url == MapStyle.PREVIEW_BLANK -> MapResourceLoad.Bytes(BLANK_PNG.copyOf())
        else -> composed(request.url)
    }

    /** Tells the provider about a composed [frame], so its tiles ([TileUrls.composed]) can be made. Keeps the most recent [MAX_INDEXES]. */
    fun register(frame: ComposedFrame) = synchronized(lock) {
        frames.remove(frame.signature)
        frames[frame.signature] = frame
        while (frames.size > MAX_INDEXES) frames.remove(frames.keys.first())
    }

    /**
     * Makes the composed tile at [url] ahead of the map, as a [FramePreloader] asks: kept in the store, not counted
     * for [progress]. Returns its size in bytes, 0 for a place with no tile. Never throws.
     */
    suspend fun preload(url: String): Long = when (val load = composed(url, remember = false)) {
        is MapResourceLoad.Bytes -> load.bytes.size.toLong()
        else -> 0L
    }

    /**
     * The size in bytes of the composed tile at [url] if the store holds it now, 0 for a place with no tile, null
     * when it has to be made ([FramePreloader.Source.held]). Asking counts as a use, so the tiles planned stay the
     * most recent in the cache. A frame that is not [register]ed has no tile, as [preload] answers it: 0.
     */
    fun held(url: String): Long? {
        val (signature, at) = TileUrls.composedOf(url) ?: return 0L
        val (z, x, y) = at
        val frame = synchronized(lock) { frames[signature] } ?: return 0L
        val recipe = frame.recipe(z, x, y) ?: return 0L
        return when (val kept = composer.cached(recipe)) {
            is ComposedTileStore.Result.Bytes -> kept.bytes.size.toLong()
            null -> null
            else -> 0L
        }
    }

    /**
     * The URLs of [frame]'s tiles at the places the map asked for [likeSignatures]' tiles at camera tile zoom
     * [tileZoom] ([tileZoomOf]) or coarser, each capped at the frame's own zoom. The coarser ones are the placeholders
     * the map asks with every frame. Places asked deeper are left out, so after a zoom-out the preloader loads the
     * tiles the map draws now, not those it drew before.
     */
    fun places(frame: ComposedFrame, likeSignatures: Collection<String>, tileZoom: Int): List<String> {
        register(frame)
        val z = tileZoom.coerceIn(0, frame.maxZoom)
        return composedPlaces(frame, likeSignatures).filter { it.z <= z }.map { it.url }
    }

    /**
     * The URLs of [frame]'s coarse tiles for [view] ([FramePreloader.Source.previews]), most wanted first: the places
     * coarser than camera tile zoom [tileZoom] where the map asked for [likeSignatures]' tiles, which MapLibre asks
     * with every frame it mounts (its prefetch zoom, z3 at the views measured) and so finds kept; then the places
     * [PreviewPlan] keeps for a scrub, nearest the view's centre first. At Germany z6 both are the same z3 tile.
     *
     * The places asked are remembered across views, so only those that meet [view] (grown as [PreviewPlan] grows
     * it) are kept, the most recently asked first: a place from a view left behind is no preview of this one.
     */
    fun previews(frame: ComposedFrame, likeSignatures: Collection<String>, tileZoom: Int, view: PreviewPlan.View): List<String> {
        register(frame)
        val z = tileZoom.coerceIn(0, frame.maxZoom)
        // A place coarser than the preview zoom is no preview: it would only be kept ahead of the planned ones.
        val previewZoom = PreviewPlan.zoomFor(view, frame) ?: -1
        val template = TileUrls.composed(frame.signature)
        val asked = composedPlaces(frame, likeSignatures).asReversed().filter { it.z < z && it.z <= previewZoom }.map { it.url }.filter { url ->
            val (pz, px, py) = TileUrls.composedOf(url)?.second ?: return@filter false
            PreviewPlan.reaches(view, pz, px, py)
        }
        val planned = PreviewPlan.places(view, frame).map { (at, _) ->
            template.replace("{z}", "${at.z}").replace("{x}", "${at.x}").replace("{y}", "${at.tmsY}")
        }
        return (asked + planned).distinct()
    }

    /**
     * [frame]'s preview image for [view] ([PreviewImage]), made from its preview tiles ([PreviewPlan.places]) as the
     * store holds them; null while one of them isn't made yet, or the server lacks part of it, so a scrub then falls
     * back to drawing the frame. Decodes and samples them: call it off the main thread.
     */
    fun previewImage(frame: ComposedFrame, view: PreviewPlan.View): PreviewImage? {
        val z = PreviewPlan.zoomFor(view, frame) ?: return null
        val tiles = HashMap<TileAddress, IndexedPng.Image?>()
        for ((at, recipe) in PreviewPlan.places(view, frame)) {
            tiles[at] = when (val kept = composer.cached(recipe)) {
                is ComposedTileStore.Result.Bytes -> IndexedPng.read(kept.bytes) ?: return null
                is ComposedTileStore.Result.Empty -> null
                else -> return null
            }
        }
        return PreviewImage.build(frame.signature, view, z, tiles)
    }

    /**
     * How many of [frame]'s tiles the map draws in [view]: those at the places it asked for [likeSignatures]' tiles at
     * camera tile zoom [tileZoom] (capped at the frame's own zoom) that lie in the view. Not the coarser placeholders,
     * nor the places remembered from other views: those take no texture while the frame is drawn here.
     */
    fun tilesInView(frame: ComposedFrame, likeSignatures: Collection<String>, tileZoom: Int, view: PreviewPlan.View): Int {
        register(frame)
        val z = tileZoom.coerceIn(0, frame.maxZoom)
        return composedPlaces(frame, likeSignatures, view).count { it.z == z }
    }

    /**
     * What the map did with [frame]'s tiles since its source was [mounted] under its signature, for [FrameReadiness]:
     * the tiles expected are those at the places it asked for [likeSignatures]' tiles, as [preload] composes them, and
     * with a [view] only those in it, so places remembered from before a pan are not waited for.
     */
    fun progress(
        frame: ComposedFrame,
        likeSignatures: Collection<String>,
        view: PreviewPlan.View? = null,
    ): FrameReadiness.Progress {
        val expected = composedPlaces(frame, likeSignatures, view)
        return synchronized(lock) { LayerAsks.progress(listOf(LayerAsks.Layer(progress[frame.signature], expected))) }
    }

    /** Suspends until no composed tile is being made any more. */
    suspend fun awaitComposed() = composer.awaitSettled()

    /**
     * [frame]'s tiles at the places the map asked for [likeSignatures]' tiles, a place deeper than the frame goes
     * becoming its tile there; only places the frame has a tile at, and with a [view] only those that meet it.
     */
    private fun composedPlaces(
        frame: ComposedFrame,
        likeSignatures: Collection<String>,
        view: PreviewPlan.View? = null,
    ): List<LayerAsks.Place> {
        val asked = synchronized(lock) { likeSignatures.flatMap { requested[it].orEmpty() } }
        val template = TileUrls.composed(frame.signature)
        return asked.map { (z, x, y) ->
            val up = (z - frame.maxZoom).coerceAtLeast(0)
            Triple(z - up, x shr up, y shr up)
        }.toSet().filter { (z, x, y) -> frame.recipe(z, x, y) != null }
            .filter { (z, x, y) -> view == null || PreviewPlan.reaches(view, z, x, y, margin = 0.0) }
            .map { (z, x, y) -> LayerAsks.Place(template.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y"), z) }
    }

    /** A composed tile: recorded for [progress] when the map asks for it, then [ComposedTileStore.get]. Never throws. */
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
     * Works out, off the main thread, what composing [frame]'s tiles around [lat]/[lon] at map [zoom] takes: the
     * network polygons, each tile's cut shapes and their pieces' pixel masks, at the tiles the map will ask for
     * (no deeper than the frame goes). Called at start-up with the first frame and the saved camera, so the first
     * tiles the map asks for are not held up by that work, which on a cold start costs more than the tiles themselves.
     */
    fun warm(frame: ComposedFrame, lat: Double, lon: Double, zoom: Double): Job =
        fetches.launch {
            NetworkPolygons.warm()
            val z = tileZoomOf(zoom).coerceIn(0, minOf(frame.maxZoom, MAX_WARM_ZOOM))
            val n = 1 shl z
            val rad = lat.coerceIn(-85.0, 85.0) * PI / 180
            val cx = ((lon + 180) / 360 * n).toInt().coerceIn(0, n - 1)
            // The radar tiles are TMS: y counts from the south.
            val cy = n - 1 - ((1 - ln(tan(rad) + 1 / cos(rad)) / PI) / 2 * n).toInt().coerceIn(0, n - 1)
            val places = (cy - WARM_REACH..cy + WARM_REACH).filter { it in 0 until n }.flatMap { y ->
                (cx - WARM_REACH..cx + WARM_REACH).map { x -> Triple(z, (x % n + n) % n, y) }
            }
            // The masks the composer asks for ([ComposedTileStore]'s mask): per crossing piece, at the composed tile.
            for ((pz, px, py) in places) {
                val recipe = frame.recipe(pz, px, py) ?: continue
                for (part in recipe.parts) {
                    val shape = part.shape as? TileCut.Shape.Crossed ?: continue
                    shape.pieces.forEach { insideOf(it, pz, px, py, WARM_TILE_SIZE) }
                }
            }
        }

    /** The tests only: the tiles (z, x, TMS y) the remembered piece masks are for. */
    internal fun maskedTiles(): Set<Triple<Int, Int, Int>> = synchronized(lock) {
        masks.keys.mapTo(HashSet()) { key ->
            val (z, x, y) = key.split('/').takeLast(4).take(3).map(String::toInt)
            Triple(z, x, y)
        }
    }

    /** Suspends until none of [tileIds]' value tiles is being downloaded any more. */
    suspend fun awaitSettled(tileIds: Collection<String>) = values.awaitSettled(tileIds)

    /**
     * Notes that the map has just mounted the source of the frame with [signature]: what it asks for from now on is
     * what [progress] reports. What it got before, for a source since removed, does not count: the new source asks again.
     */
    fun mounted(signature: String): LayerAsks = synchronized(lock) {
        val asks = LayerAsks()
        progress[signature] = asks
        while (progress.size > MAX_INDEXES) progress.remove(progress.keys.first())
        asks
    }

    /**
     * Notes that the source of [signature] that [mounted] returned [asks] for has left the map. Its record goes, so a
     * frame mounted again is not ready until its new source has been answered; a record a later mount replaced stays.
     */
    fun unmounted(signature: String, asks: LayerAsks) = synchronized(lock) {
        if (progress[signature] === asks) progress.remove(signature)
    }

    /**
     * The camera moved to another tile zoom ([tileZoomOf]): every mounted layer counts the zoom of its next asks, as when it was
     * mounted ([LayerAsks.rezoom]), so a zoom out is not read from the tiles of the zoom before.
     */
    fun rezoomed() = synchronized(lock) { progress.values.forEach { it.rezoom() } }

    /** Stops what is still being fetched. */
    fun close() = fetches.cancel()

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
     * The pixel mask of [piece] in tile [z]/[x]/[y], [size] square, remembered per piece and tile: a piece depends on
     * nothing else, so every step and every frame that crosses the tile shares it. A pass over every
     * pixel: call this off the main thread.
     */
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

    private fun rememberPlace(signature: String, at: Triple<Int, Int, Int>) = synchronized(lock) {
        val places = requested.remove(signature) ?: LinkedHashSet()
        places.remove(at)
        places.add(at)
        while (places.size > MAX_PLACES) places.remove(places.first())
        requested[signature] = places
        while (requested.size > MAX_INDEXES) requested.remove(requested.keys.first())
    }

    private val lock = SynchronizedObject()
    private val masks = LinkedHashMap<String, TileMask>()

    /** Where the map asked for each composed frame's tiles, by signature, most recent last. */
    private val requested = LinkedHashMap<String, LinkedHashSet<Triple<Int, Int, Int>>>()

    /** What the map asked of a mounted frame's tiles and was answered, by signature ([mounted], [progress]). */
    private val progress = LinkedHashMap<String, LayerAsks>()
    private val fetches = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val values = ValueTileStore(client, fetches)
    private val composer = ComposedTileStore(values, fetches, { piece, at: TileAddress, size -> insideOf(piece, at.z, at.x, at.tmsY, size) })

    /** The composed frames [register]ed, by signature. */
    private val frames = LinkedHashMap<String, ComposedFrame>()

    private companion object {
        const val MAX_PLACES = 64
        /** [warm] works out the tiles up to two places around the camera's, a phone screen's worth and its border. */
        const val WARM_REACH = 2
        /** Deeper than any radar layer goes; past it, [warm]'s tiles are their overzoomed parents anyway. */
        const val MAX_WARM_ZOOM = 14
        /** The radar tiles' size, which the masks are computed for. */
        const val WARM_TILE_SIZE = 512

        /**
         * Up to 12 MB of partial piece masks (a 512 square mask is 32 KB), shared by every step. A crossed tile needs a
         * ground and a reach mask per network, so a Germany-wide view ([WARM_REACH]'s 25 places at z6 or z7) holds
         * about 60 to 70 of them: some 15 border tiles, one or two networks each, two pieces each. A zoom to the next
         * level, or a pan, brings a second such view, and the LRU needs headroom for both, so 384 rather than the 192
         * that suited one piece per network.
         */
        const val MAX_MASKS = 384

        const val GLYPH_PREFIX = "app://glyphs/"

        /** One transparent pixel: the scrub preview's picture until it has one ([MapStyle.PREVIEW_BLANK]). */
        private val BLANK_PNG = byteArrayOf(
            -119, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82, 0, 0, 0, 1, 0, 0, 0, 1, 8, 6, 0, 0, 0, 31,
            21, -60, -119, 0, 0, 0, 11, 73, 68, 65, 84, 120, -100, 99, 96, 0, 2, 0, 0, 5, 0, 1, 122, 94, -85, 63, 0, 0,
            0, 0, 73, 69, 78, 68, -82, 66, 96, -126,
        )

        /** Enough for every loaded frame several times over: composed frames, their asks and the places asked. */
        const val MAX_INDEXES = 512

        val TILE_LIFETIME = 1.hours
    }
}
