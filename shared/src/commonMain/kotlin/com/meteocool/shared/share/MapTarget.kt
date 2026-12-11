package com.meteocool.shared.share

import com.meteocool.shared.radar.RadarArchive
import com.meteocool.shared.radar.RadarFrames

/**
 * What a link asks the map to show: the parsed form of the links [MapLink.url]
 * writes, of `meteocool://map?…`, and of an alert's [AlertLink]. Every field is
 * optional; an empty target only brings the map to the front.
 */
data class MapTarget(
    val lat: Double? = null,
    val lon: Double? = null,
    val zoom: Double? = null,
    /** The frame on show, unix seconds; null for the live one. */
    val time: Long? = null,
    /** A past window the link was made in (`from`, `to`), unix seconds. */
    val from: Long? = null,
    val to: Long? = null,
    val product: String? = null,
    /** The overlays the link names, on or off; those it doesn't name stay as they are. */
    val overlays: Map<MapLink.Overlay, Boolean> = emptyMap(),
    val stationParameter: String? = null,
) {
    val hasView: Boolean get() = lat != null && lon != null

    companion object {
        val EMPTY = MapTarget()
    }
}

/**
 * Where a link's moment can be shown, once the live frames and the archive's
 * coverage are known.
 */
sealed interface LinkTime {
    /** On the live timeline: select [step]. */
    data class Live(val step: Long) : LinkTime

    /** In the archive: open [window]. */
    data class Archive(val window: RadarArchive.Window) : LinkTime

    /** Neither has it any more (or yet): stay on the live radar. */
    data object Unavailable : LinkTime

    companion object {
        /**
         * [target]'s moment against the [live] frames and the archive's [coverage].
         * The live timeline wins where it reaches; older moments open the archive,
         * in the link's own window when it names one that still fits.
         */
        fun resolve(target: MapTarget, live: RadarFrames, coverage: RadarArchive.Coverage?): LinkTime? {
            val time = target.time ?: target.to ?: return null
            val onLive = live.snap(time)?.takeIf { live.covers(time) }?.let(::Live)
            // A link made in the archive reopens its window there, as long as the archive still has it.
            if (onLive != null && target.from == null) return onLive
            val step = RadarArchive.STEP_SECONDS
            if (coverage == null || time < coverage.since - step || time > coverage.until + step) return onLive ?: Unavailable
            val anchor = RadarArchive.onGrid(time).coerceIn(coverage.since, coverage.until)
            val from = target.from
            val to = target.to
            if (from != null && to != null && to > from) {
                val start = RadarArchive.onGrid(from).coerceAtLeast(coverage.since)
                val end = RadarArchive.onGrid(to).coerceAtMost(coverage.until)
                if (end > start && anchor in start..end && end - start <= 2 * RadarArchive.REACH_SECONDS) {
                    return Archive(RadarArchive.Window(start, end, anchor))
                }
            }
            return RadarArchive.window(time, coverage)?.let(::Archive) ?: onLive ?: Unavailable
        }
    }
}
