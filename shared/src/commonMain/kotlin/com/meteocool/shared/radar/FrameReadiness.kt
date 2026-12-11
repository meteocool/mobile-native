package com.meteocool.shared.radar

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Whether the map holds a mounted radar frame's tiles, so switching to it shows it whole instead of tile by tile.
 *
 * A frame is mounted ahead of its step at an opacity too low to see, and MapLibre asks for its tiles as for any
 * visible layer. What it asked for and what it was answered is all that can be seen of that from outside, so
 * this decides from those, in order:
 *
 * 1. Not while the map waits for an answer, nor for [DRAW] after the last one, which MapLibre still decodes.
 * 2. Ready once every tile [Progress.expected] (the places the map asks for in the frames it draws now) has been
 *    answered.
 * 3. Otherwise ready once the map has asked for something and then gone [QUIET]: the expected places can
 *    include some it no longer asks for, after a pan.
 * 4. Otherwise, the map asked for nothing (the frame has no tile in view), ready once it has been mounted for
 *    [SILENT].
 *
 * The caller caps the wait, so a frame whose tiles don't come is switched to all the same.
 */
object FrameReadiness {
    /** For MapLibre to decode and upload a tile it was just answered. */
    val DRAW = 50.milliseconds

    /** How long the map must ask for nothing more before the frame counts as answered. */
    val QUIET = 150.milliseconds

    /** How long a mounted frame the map asks nothing of waits before it counts as ready. */
    val SILENT = 300.milliseconds

    /**
     * What the map did with a mounted frame's tiles. Times are since the event; null when it has not happened
     * ([sinceMount] null: not mounted yet). It covers each layer's counted zoom only: the lower ones the map asks
     * for along with it (prefetch, parents of a tile with no content) are late and not what the frame shows
     * (see [LayerAsks]).
     */
    data class Progress(
        val expected: Set<String>,
        val delivered: Set<String>,
        val waiting: Int,
        val sinceAsk: Duration?,
        val sinceDelivery: Duration?,
        val sinceMount: Duration?,
    )

    fun ready(progress: Progress): Boolean = with(progress) {
        when {
            sinceMount == null || waiting > 0 -> false
            sinceDelivery != null && sinceDelivery < DRAW -> false
            expected.isNotEmpty() && delivered.containsAll(expected) -> true
            sinceAsk != null -> sinceAsk >= QUIET
            else -> sinceMount >= SILENT
        }
    }
}
