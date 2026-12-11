package com.meteocool.app.map

import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.tileZoomOf
import com.meteocool.shared.timeline.TimelineState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Fetching the whole playback loop ahead when play starts, so a step finds its tiles in the cache instead of waiting
 * for its own downloads: with only the next frame fetched, a cold loop steps as fast as the network answers.
 */
internal object LoopPrefetch {
    /** How many tiles are fetched at once, as in one [MapResources.prefetch]. */
    const val PARALLEL = 6

    /**
     * The frames playback will show after the one at [current], in the order it shows them: on to the last frame, then
     * round again from [playFrom] ([TimelineState.nextIndex]), up to but not including [current]'s frame. So the
     * frame needed soonest comes first, and frames playback never reaches (before [playFrom]) are left out.
     */
    fun order(frames: List<RadarFrame>, current: Long?, playFrom: Long?): List<RadarFrame> {
        val order = LinkedHashMap<Long, RadarFrame>()
        var at = current
        while (true) {
            val frame = frames.getOrNull(TimelineState.nextIndex(frames, at, playFrom)) ?: break
            if (frame.step == current || order.put(frame.step, frame) != null) break
            at = frame.step
        }
        return order.values.toList()
    }

    /**
     * Runs [load] for each of [items], started in order, at most [parallel] at a time. Returns when all are done. When
     * the caller is cancelled, the items not started are never started; those running are cancelled with it.
     */
    suspend fun <T> run(items: List<T>, parallel: Int = PARALLEL, load: suspend (T) -> Unit) {
        val gate = Semaphore(parallel)
        coroutineScope {
            items.forEach { item -> launch { gate.withPermit { load(item) } } }
        }
    }

    /**
     * The place the camera rests at, for telling a new view from the same one: the tile under its centre, in a grid
     * twice as fine as the tiles the playback loop fetches (at most [maxZoom], as [tileZoomOf] picks them), and that
     * zoom. The camera moving within a cell leaves the tiles playback shows the same.
     */
    data class View(val zoom: Int, val x: Int, val y: Int)

    fun view(lat: Double, lon: Double, cameraZoom: Double, maxZoom: Int): View {
        val zoom = tileZoomOf(cameraZoom).coerceAtMost(maxZoom)
        val n = 1 shl (zoom + 1)
        val rad = lat.coerceIn(-85.0, 85.0) * PI / 180
        val x = floor((lon + 180) / 360 * n).toInt().coerceIn(0, n - 1)
        val y = floor((1 - ln(tan(rad) + 1 / cos(rad)) / PI) / 2 * n).toInt().coerceIn(0, n - 1)
        return View(zoom, x, y)
    }
}
