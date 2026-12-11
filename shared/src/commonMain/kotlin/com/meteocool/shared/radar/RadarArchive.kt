package com.meteocool.shared.radar

import com.meteocool.shared.asObjectOrNull
import com.meteocool.shared.long
import com.meteocool.shared.parseJsonOrNull

/**
 * The radar archive: the month or so of radar the backend keeps behind the
 * live timeline (core's `lib/archive.ts`, the Android app's `RadarArchive`).
 *
 * `/v3/archive` says what it covers. The reader picks a moment; the map opens
 * a past window around it and the timeline steps through that window's frames,
 * fetched with `/v3/radar/timeseries?start=&end=`.
 *
 * Times are unix seconds on the radar's five-minute grid.
 */
object RadarArchive {
    /** The grid every frame is on. */
    const val STEP_SECONDS = 300L

    /** How far the window reaches on either side of the picked moment: three hours in all, as on Android and the web. */
    const val REACH_SECONDS = 90 * 60L

    /** The oldest and newest step the archive keeps. */
    data class Coverage(val since: Long, val until: Long)

    /** A past window: [start] to [end], both shown, and the [anchor] the reader picked, where the map rests. */
    data class Window(val start: Long, val end: Long, val anchor: Long)

    /** [t] on the grid, at or before it. */
    fun onGrid(t: Long): Long = t - ((t % STEP_SECONDS) + STEP_SECONDS) % STEP_SECONDS

    /** The answer of `/v3/archive`, or null for one that says nothing usable. */
    fun parseCoverage(json: String): Coverage? {
        val root = parseJsonOrNull(json).asObjectOrNull() ?: return null
        val since = root.long("since") ?: return null
        val until = root.long("until") ?: return null
        val coverage = Coverage(onGrid(since), onGrid(until))
        return coverage.takeIf { it.until > it.since }
    }

    /**
     * The window for a reader who picked [picked]: the moment on the grid, kept
     * inside the coverage, and [REACH_SECONDS] either side of it as far as the
     * archive goes. Null when the archive is too short for one.
     */
    fun window(picked: Long, coverage: Coverage): Window? {
        val anchor = onGrid(picked).coerceIn(coverage.since, coverage.until)
        val start = maxOf(anchor - REACH_SECONDS, coverage.since)
        val end = minOf(anchor + REACH_SECONDS, coverage.until)
        return if (end > start) Window(start, end, anchor) else null
    }
}
