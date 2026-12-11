package com.meteocool.shared.radar

import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * What the map asked of one mounted layer's tiles, and what it was answered, for [FrameReadiness].
 *
 * MapLibre asks a layer not only for the tiles at the zoom it draws, but also for lower ones: the prefetch zoom
 * delta's, and the parents of a tile that was answered with no content. Those asks come late and are slow, and
 * they are not what the frame shows, so only the asks at the deepest zoom the layer has asked since it was mounted
 * are counted. Should the map then ask deeper, counting moves there. When the camera moves to another whole zoom,
 * [rezoom] makes the next asks set the counted zoom again, so a zoom out is followed.
 *
 * Not thread-safe: the caller calls every method under one lock. Create it when the layer is mounted; [mount] is
 * the time of that.
 */
class LayerAsks(private val timeSource: TimeSource = TimeSource.Monotonic) {
    /** A tile place: the [url] a layer's tile at zoom [z] is asked for with. */
    data class Place(val url: String, val z: Int)

    /** What happened at one zoom. */
    private class Level {
        val delivered = HashSet<String>()
        var waiting = 0
        var lastAsk: TimeMark? = null
        var lastDelivery: TimeMark? = null

        /** Asked since the mount or the last [rezoom]. */
        var counting = false
    }

    /** When the layer was mounted, or last had its counted zoom forgotten ([rezoom]). */
    var mount: TimeMark = timeSource.markNow()
        private set

    private val levels = HashMap<Int, Level>()

    /** The zoom of each url asked and not answered or dropped yet, one entry per ask. */
    private val waitingZooms = HashMap<String, MutableList<Int>>()

    /** Urls whose last ask was cancelled before it was answered. */
    private val droppedUrls = HashSet<String>()

    /**
     * The deepest zoom asked since the mount or the last [rezoom]; null when nothing was.
     */
    val counted: Int? get() = levels.filterValues { it.counting }.keys.maxOrNull()

    /**
     * The camera moved to another whole zoom: forgets the zoom counted, so the next asks set it again, as at the
     * mount (which is when [mount] counts from again, and what [FrameReadiness.SILENT] waits for if the map asks
     * nothing). What is waiting, delivered or dropped stays; asks that come late, after the new zoom's, are below it
     * and stay left out.
     */
    fun rezoom() {
        mount = timeSource.markNow()
        levels.values.forEach { it.counting = false }
    }

    /** The map asked for [url], a tile at zoom [z]. */
    fun asked(url: String, z: Int) {
        val level = levels.getOrPut(z) { Level() }
        level.waiting++
        level.counting = true
        level.lastAsk = timeSource.markNow()
        waitingZooms.getOrPut(url) { ArrayList() }.add(z)
        droppedUrls.remove(url)
    }

    /** One ask for [url] was answered, with a tile or with the reason there is none. */
    fun answered(url: String) {
        val level = leave(url) ?: return
        level.delivered += url
        level.lastDelivery = timeSource.markNow()
    }

    /**
     * One ask for [url] ended without an answer: the load was cancelled or failed. It is no longer waited for, nor
     * expected, until the map asks again.
     */
    fun dropped(url: String) {
        leave(url) ?: return
        droppedUrls += url
    }

    private fun leave(url: String): Level? {
        val zooms = waitingZooms[url] ?: return null
        val z = zooms.removeAt(zooms.lastIndex)
        if (zooms.isEmpty()) waitingZooms.remove(url)
        return levels[z]?.also { it.waiting-- }
    }

    /** One layer for [progress]: its asks (null: not mounted yet) and the places expected of it. */
    class Layer(val asks: LayerAsks?, val expected: List<Place>)

    companion object {
        /**
         * Combines [layers]' asks into [FrameReadiness.Progress]. Each layer counts at its [counted] zoom; one
         * that asked nothing yet, at the deepest zoom among its expected places. [FrameReadiness.Progress.sinceMount]
         * is the youngest layer's, and null while a layer is not mounted.
         */
        fun progress(layers: List<Layer>): FrameReadiness.Progress {
            val expected = HashSet<String>()
            val delivered = HashSet<String>()
            var waiting = 0
            val sinceAsk = ArrayList<Duration>()
            val sinceDelivery = ArrayList<Duration>()
            for ((asks, places) in layers.map { it.asks to it.expected }) {
                val counted = asks?.counted
                val z = counted ?: places.maxOfOrNull { it.z }
                val skipped = asks?.droppedUrls.orEmpty()
                places.filter { it.z == z && it.url !in skipped }.mapTo(expected) { it.url }
                // Nothing counted (not asked, or not since a rezoom): what was asked before says nothing of the frame now.
                val level = counted?.let { asks?.levels?.get(it) } ?: continue
                delivered += level.delivered
                waiting += level.waiting
                level.lastAsk?.let { sinceAsk += it.elapsedNow() }
                level.lastDelivery?.let { sinceDelivery += it.elapsedNow() }
            }
            val mounted = layers.mapNotNull { it.asks }
            return FrameReadiness.Progress(
                expected = expected,
                delivered = delivered,
                waiting = waiting,
                sinceAsk = sinceAsk.minOrNull(),
                sinceDelivery = sinceDelivery.minOrNull(),
                sinceMount = if (mounted.size < layers.size) null else mounted.minOfOrNull { it.mount.elapsedNow() },
            )
        }
    }
}
