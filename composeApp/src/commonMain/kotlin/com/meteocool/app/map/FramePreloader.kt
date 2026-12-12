package com.meteocool.app.map

import com.meteocool.app.map.tiles.ComposedTileStore
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.RadarTrace
import com.meteocool.shared.radar.tileZoomOf
import com.meteocool.shared.timeline.PreloadWindow
import com.meteocool.shared.timeline.TimelineState
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.time.TimeSource

/**
 * Fetches the composed tiles of the frames around the one on screen before the map asks for them, so a step of
 * playback or of the reader finds them kept instead of waiting for its own downloads.
 *
 * Which frames, and in what order, is [PreloadWindow]'s: the loop after the shown frame while playing, the nearest
 * frames while paused, cut where [budgetBytes] runs out. A frame's size is the sum of its tiles' sizes, measured
 * once a tile has been loaded and estimated from the mean tile until then.
 *
 * What to fetch is asked of the store ([Source.held]) on every run, not remembered here: the composed tile cache
 * evicts on its own (another view, the deep tiles the sharpener loads), and a tile it no longer holds is fetched
 * again and no longer counts against the budget. The budget can overshoot by up to [parallel] tiles: those under
 * way when what came in reaches it still finish.
 *
 * Once the window is in, a second pass keeps a preview of every frame of the timeline, not only the window's: its
 * coarse tiles for the view ([Source.previews]), so the coarse tile MapLibre asks first when a frame far from the
 * needle is mounted is answered from the store, and the frame shows something at once. Nearest the needle first,
 * and each frame's first place before any frame's second, so a pass cut short has the tile the map asks for of as
 * many frames as possible. Previews may fill [PREVIEW_SHARE] of [budgetBytes], and never more than the window left
 * of it: the window's frames come first, and the two together stay within [budgetBytes]. While playing the window
 * is the whole loop, so the previews mostly find their tiles already in it.
 *
 * Every tile fetched ahead takes one of [parallel] permits, shared by every [run] and by both passes: a run that is
 * cancelled (a new frame, view, zoom, palette, or a refresh replacing frames) starts no more tiles, and those under
 * way finish holding their permit, as [ComposedTileStore] finishes a preload composition anyway. So the next run
 * never has more than [parallel] tiles under way, however often it replans. Those may be preview tiles: the new
 * window's first tiles then wait for up to [parallel] of them, the same bound as for window tiles before.
 */
internal class FramePreloader(
    private val source: Source,
    parallel: Int = PARALLEL,
    private val budgetBytes: Long = BUDGET_BYTES,
) {
    /** Where a frame's tiles are, and how one is loaded. */
    interface Source {
        /** The URLs of [frame]'s composed tiles where the map draws now, at the playback zoom. */
        fun places(frame: RadarFrame): List<String>

        /** Makes the tile at [url] and keeps it; its size in bytes, 0 for none. */
        suspend fun load(url: String): Long

        /**
         * For each of [frames], the URLs of its coarse tiles for the view where the map draws now, most wanted first:
         * those the map asks for first when it mounts the frame, then those a scrub would show. All frames in one
         * call, so what they share (the view, the frames the map has asked for) is worked out once.
         */
        fun previews(frames: List<RadarFrame>): List<List<String>>

        /** The size in bytes of the tile at [url] if the store holds it now (0 for a place with no tile), else null. */
        fun held(url: String): Long?

        /**
         * Makes [frame]'s preview image for the view where the map draws now from its preview tiles, if they are all
         * in and it has none that fits yet ([PreviewImage]); what it costs kept in bytes, 0 for none made.
         */
        suspend fun prepare(frame: RadarFrame): Long = 0
    }

    /** The timeline as the preloader plans from it: the frames, the one on screen, and how it plays. */
    data class Window(
        val frames: List<RadarFrame>,
        val at: Long,
        val playing: Boolean,
        val playFrom: Long? = null,
    )

    /**
     * Loads the tiles of [window]'s frames in [PreloadWindow]'s order, as far as the budget goes, then the previews
     * of every frame, and returns once both are loaded. Tiles the store still holds are not loaded again. Returns
     * the frames planned for the window.
     */
    suspend fun run(window: Window): List<RadarFrame> {
        forgetIfReplaced(window.frames)
        val places = window.frames.associateWith { source.places(it) }
        val shownTiles = window.frames.firstOrNull { it.step == window.at }?.let { places[it]?.size } ?: 0
        val plan = PreloadWindow.plan(
            frames = window.frames,
            at = window.at,
            playing = window.playing,
            playFrom = window.playFrom,
            budgetBytes = budgetBytes,
            tilesInView = shownTiles,
            sizeOf = { frame -> places.getValue(frame).sumOf(::sizeOf) },
        )
        val urls = plan.frames.flatMap { places.getValue(it) }.distinct()
        val held = urls.associateWith { source.held(it) }
        val todo = urls.filter { held[it] == null }
        RadarTrace.line {
            "preload start playing=${window.playing} frames=${plan.frames.size} tiles=${urls.size} todo=${todo.size}"
        }
        val spent = fetch("preload", todo, held.values.sumOf { it ?: 0L }, budgetBytes)
        previews(window, urls.toSet(), spent)
        images(window)
        return plan.frames
    }

    /**
     * The image pass: each frame's preview image ([Source.prepare]), in the order a scrub reaches them, one at a time
     * under a permit, so making them never holds up more than one tile load and runs after the tiles it is made of.
     */
    private suspend fun images(window: Window) {
        val start = TimeSource.Monotonic.markNow()
        var made = 0
        var bytes = 0L
        for (frame in TimelineState.preloadOrder(window.frames, window.at)) {
            val size = gate.withPermit { source.prepare(frame) }
            if (size > 0) {
                made++
                bytes += size
            }
        }
        RadarTrace.line { "images done ms=${start.elapsedNow().inWholeMilliseconds} n=$made bytes=$bytes" }
    }

    /**
     * The preview pass: the coarse tiles of every frame of [window], those already in the window's [windowUrls] left
     * out, within [PREVIEW_SHARE] of the budget and what the window's [windowBytes] left of it.
     *
     * The store is asked about a tile ([Source.held]) only while the pass can still reach it: asking counts as a use
     * of a held tile, and a preview past the budget must not be kept ahead of the window's tiles.
     */
    private suspend fun previews(window: Window, windowUrls: Set<String>, windowBytes: Long) {
        val limit = minOf((PREVIEW_SHARE * budgetBytes).toLong(), budgetBytes - windowBytes)
        if (limit <= 0) {
            RadarTrace.line { "previews skipped limit=$limit" }
            return
        }
        val frames = TimelineState.preloadOrder(window.frames, window.at)
        val byFrame = source.previews(frames).map { urls -> urls.filter { it !in windowUrls } }
        // Rank by rank: every frame's first place before any frame's second.
        val urls = (0 until (byFrame.maxOfOrNull { it.size } ?: 0))
            .flatMap { rank -> byFrame.mapNotNull { it.getOrNull(rank) } }
            .distinct()
        // Held tiles count as they are, the others as estimated, until the limit is reached.
        var heldBytes = 0L
        var planned = 0L
        val todo = mutableListOf<String>()
        for (url in urls) {
            if (planned >= limit) break
            val held = source.held(url)
            if (held == null) {
                todo += url
                planned += sizeOf(url)
            } else {
                heldBytes += held
                planned += held
            }
        }
        RadarTrace.line {
            "previews start frames=${byFrame.count { it.isNotEmpty() }} tiles=${urls.size} todo=${todo.size} limit=$limit"
        }
        fetch("previews", todo, heldBytes, limit)
    }

    /**
     * Loads [todo] in order under the shared permits until what is in, starting from [spent], reaches [limit].
     * Returns what is in once every tile started has finished.
     */
    private suspend fun fetch(pass: String, todo: List<String>, spent: Long, limit: Long): Long {
        var inBytes = spent
        val start = TimeSource.Monotonic.markNow()
        var finished = false
        try {
            coroutineScope {
                for (url in todo) {
                    launch {
                        gate.withPermit {
                            // The estimate was short: what has come in is the budget's, not what was guessed.
                            if (synchronized(lock) { inBytes } >= limit) return@withPermit
                            val bytes = withContext(NonCancellable) { source.load(url) }
                            synchronized(lock) {
                                inBytes += bytes
                                measured(url, bytes)
                            }
                        }
                    }
                }
            }
            finished = true
        } finally {
            RadarTrace.line {
                val ms = start.elapsedNow().inWholeMilliseconds
                "$pass ${if (finished) "done" else "cancelled"} ms=$ms bytes=${synchronized(lock) { inBytes }}"
            }
        }
        return inBytes
    }

    /** A tile's size: measured, or the mean of the tiles measured so far. */
    private fun sizeOf(url: String): Long = synchronized(lock) {
        sizes[url] ?: if (tiles == 0L) DEFAULT_TILE_BYTES else bytes / tiles
    }

    private fun measured(url: String, size: Long) {
        sizes.remove(url)
        sizes[url] = size
        while (sizes.size > MAX_SIZES) sizes.remove(sizes.keys.first())
        bytes += size
        tiles++
    }

    /** New frames (a refresh, another product): their tiles have other sizes. The mean tile size stays: it is the same radar. */
    private fun forgetIfReplaced(frames: List<RadarFrame>) = synchronized(lock) {
        if (frames != lastFrames) sizes.clear()
        lastFrames = frames
    }

    private val gate = Semaphore(parallel)
    private val lock = SynchronizedObject()

    /** The sizes of the tiles loaded since the frames last changed, by URL, for estimates only; most recent last. */
    private val sizes = LinkedHashMap<String, Long>()
    private var bytes = 0L
    private var tiles = 0L
    private var lastFrames: List<RadarFrame>? = null

    /**
     * The place the camera rests at, for telling a new view from the same one: the tile under its centre, in a grid
     * twice as fine as the tiles preloaded (at most [maxZoom], as [tileZoomOf] picks them), and that zoom. The camera
     * moving within a cell leaves the tiles the frames are drawn with the same.
     */
    data class View(val zoom: Int, val x: Int, val y: Int)

    companion object {
        fun view(lat: Double, lon: Double, cameraZoom: Double, maxZoom: Int): View {
            val zoom = tileZoomOf(cameraZoom).coerceAtMost(maxZoom)
            val n = 1 shl (zoom + 1)
            val rad = lat.coerceIn(-85.0, 85.0) * PI / 180
            val x = floor((lon + 180) / 360 * n).toInt().coerceIn(0, n - 1)
            val y = floor((1 - ln(tan(rad) + 1 / cos(rad)) / PI) / 2 * n).toInt().coerceIn(0, n - 1)
            return View(zoom, x, y)
        }

        /** Tiles fetched ahead at once, across every run. */
        const val PARALLEL = 6

        /** What preloading may fill: [PreloadWindow.PRELOAD_SHARE] of the composed tile cache. */
        val BUDGET_BYTES = (PreloadWindow.PRELOAD_SHARE * ComposedTileStore.CACHE_BYTES).toLong()

        /**
         * The most of [budgetBytes] the previews may fill: a third, 5 MB of the 15 MB budget. At Germany z6 a frame's
         * z3 preview is one or two composed tiles, so 49 frames take 2-5 MB; core measured 5-7 MB of previews. The rest
         * stays the window's, which the frames next to the needle need first.
         */
        const val PREVIEW_SHARE = 1.0 / 3

        /** A composed tile's size until one has been measured: a 512 px radar PNG, mostly transparent. */
        const val DEFAULT_TILE_BYTES = 40L * 1024

        /** Sizes remembered: every tile of a loop many times over. */
        const val MAX_SIZES = 4096
    }
}
