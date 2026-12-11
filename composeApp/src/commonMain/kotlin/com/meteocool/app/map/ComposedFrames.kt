package com.meteocool.app.map

import com.meteocool.shared.radar.ComposedFrame
import com.meteocool.shared.radar.RadarFrame

/**
 * The composed frame ([ComposedFrame]) of each radar frame, planned once per frame, palette and cap by [plan].
 *
 * A frame is matched by its content, not only its tile id: a network that turns up late comes as a frame with the
 * same tile id and one more network, and that one is planned again, so its signature (and with it the map's source)
 * changes. A frame that is the very same object as last time is matched without comparing its content.
 * Past [max] frames, a long session starts over.
 */
internal class ComposedFrames(
    private val max: Int,
    private val plan: (frame: RadarFrame, palette: String, cap: Boolean) -> ComposedFrame,
) {
    private val frames = HashMap<Triple<String, String, Boolean>, Pair<RadarFrame, ComposedFrame>>()

    fun of(frame: RadarFrame, palette: String, cap: Boolean): ComposedFrame {
        val key = Triple(frame.tileId, palette, cap)
        frames[key]?.let { (planned, composed) -> if (planned == frame) return composed }
        if (frames.size >= max) frames.clear()
        return plan(frame, palette, cap).also { frames[key] = frame to it }
    }
}

/**
 * Adds [frame] to [loaded], the frames whose layers are on the map, or puts it in place of an older copy of it (the
 * same tile id, different content, such as a network that came late). Then drops the oldest frames past [max], never
 * one whose tile id is in [keep]: that would blank or reload a frame being drawn, shown or mounted ahead.
 */
internal fun mountFrame(loaded: MutableList<RadarFrame>, frame: RadarFrame, keep: Set<String>, max: Int) {
    val at = loaded.indexOfFirst { it.tileId == frame.tileId }
    if (at < 0) loaded.add(frame) else if (loaded[at] != frame) loaded[at] = frame
    while (loaded.size > max) loaded.remove(loaded.firstOrNull { it.tileId !in keep } ?: break)
}
