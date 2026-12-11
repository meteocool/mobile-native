package com.meteocool.app.map

import com.meteocool.app.map.tiles.ComposedTileStore
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.RadarTrace
import com.meteocool.shared.radar.tileZoomOf
import com.meteocool.shared.timeline.PreloadWindow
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
 * Every tile fetched ahead takes one of [parallel] permits, shared by every [run]: a run that is cancelled (a new
 * frame, view, zoom, palette, or a refresh replacing frames) starts no more tiles, and those under way finish
 * holding their permit, as [ComposedTileStore] finishes a preload composition anyway. So the next run never has
 * more than [parallel] tiles under way, however often it replans.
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

        /** The size in bytes of the tile at [url] if the store holds it now (0 for a place with no tile), else null. */
        fun held(url: String): Long?
    }

    /** The timeline as the preloader plans from it: the frames, the one on screen, and how it plays. */
    data class Window(
        val frames: List<RadarFrame>,
        val at: Long,
        val playing: Boolean,
        val playFrom: Long? = null,
    )

    /**
     * Loads the tiles of [window]'s frames in [PreloadWindow]'s order, as far as the budget goes, and returns once
     * they are loaded. Tiles the store still holds are not loaded again. Returns the frames planned.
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
        var spent = held.values.sumOf { it ?: 0L }
        val todo = urls.filter { held[it] == null }
        val start = TimeSource.Monotonic.markNow()
        RadarTrace.line {
            "preload start playing=${window.playing} frames=${plan.frames.size} tiles=${urls.size} todo=${todo.size}"
        }
        var finished = false
        try {
            coroutineScope {
                for (url in todo) {
                    launch {
                        gate.withPermit {
                            // The estimate was short: what has come in is the budget's, not what was guessed.
                            if (synchronized(lock) { spent } >= budgetBytes) return@withPermit
                            val bytes = withContext(NonCancellable) { source.load(url) }
                            synchronized(lock) {
                                spent += bytes
                                measured(url, bytes)
                            }
                        }
                    }
                }
            }
            finished = true
        } finally {
            RadarTrace.line {
                "preload ${if (finished) "done" else "cancelled"} ms=${start.elapsedNow().inWholeMilliseconds}"
            }
        }
        return plan.frames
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

        /** A composed tile's size until one has been measured: a 512 px radar PNG, mostly transparent. */
        const val DEFAULT_TILE_BYTES = 40L * 1024

        /** Sizes remembered: every tile of a loop many times over. */
        const val MAX_SIZES = 4096
    }
}
