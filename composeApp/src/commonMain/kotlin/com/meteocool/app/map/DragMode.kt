package com.meteocool.app.map

import com.meteocool.shared.radar.RadarFrame

/**
 * How a step is shown while the reader drags the needle: at once, with no wait for the map's tiles and no crossfade,
 * so the picture follows the finger. A frame whose tiles are not all in is drawn as it is, and its tiles come in as
 * they arrive. Gating on [com.meteocool.shared.radar.FrameReadiness] and the fade come back on release, and when play
 * starts.
 */
internal object DragMode {
    /** How many frames either side of the needle stay mounted ahead, so the next step of a drag finds its tiles loaded. */
    const val RADIUS = 2

    /** How many frames may stay loaded while dragging: the needle's window and one more on its way out. */
    const val LOADED_FRAMES = 2 * RADIUS + 2

    /**
     * Whether steps are drawn at once: a finger is down, the timeline is not playing, and the [composer] draws the
     * radar. The per-network layers fade every step, so without the composer a drag steps as it always did.
     */
    fun active(scrubbing: Boolean, playing: Boolean, composer: Boolean): Boolean = composer && scrubbing && !playing

    /** The fade of a frame coming in and going out, in ms: none while [active], [normal] otherwise. */
    fun fadeMs(active: Boolean, normal: Int): Int = if (active) 0 else normal

    /** The frames up to [RADIUS] before and after the one at [step], in timeline order; none if [step] is not among [frames]. */
    fun window(frames: List<RadarFrame>, step: Long): List<RadarFrame> {
        val at = frames.indexOfFirst { it.step == step }
        if (at < 0) return emptyList()
        return frames.subList((at - RADIUS).coerceAtLeast(0), (at + RADIUS + 1).coerceAtMost(frames.size))
    }
}
