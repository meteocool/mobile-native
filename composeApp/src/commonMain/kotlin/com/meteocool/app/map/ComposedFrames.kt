package com.meteocool.app.map

import com.meteocool.shared.radar.ComposedFrame
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.ZoomPolicy

/**
 * The composed frame ([ComposedFrame]) of each radar frame, planned once per frame, palette, cap and zoom by [plan].
 *
 * A frame is keyed by its whole content, not its tile id: a network that turns up late comes as a frame with the same
 * tile id and one more network, and that is a frame of its own, with its own signature (and with it the map's
 * source). The older copy stays planned too, so both can be on the map while one fades into the other. The same frame
 * at another [maxZoom] (playing, or sharpened on pause; see [com.meteocool.shared.radar.ZoomPolicy]) is planned apart
 * as well. Past [max] frames, a long session starts over.
 */
internal class ComposedFrames(
    private val max: Int,
    private val plan: (frame: RadarFrame, palette: String, cap: Boolean, maxZoom: Int) -> ComposedFrame,
) {
    private data class Key(val frame: RadarFrame, val palette: String, val cap: Boolean, val maxZoom: Int)

    /** The last few frames asked for, found by identity: hashing a whole frame on every recomposition and poll costs. */
    private class Recent(val frame: RadarFrame, val palette: String, val cap: Boolean, val maxZoom: Int, val composed: ComposedFrame)

    private val frames = HashMap<Key, ComposedFrame>()
    private val recent = ArrayDeque<Recent>()

    fun of(frame: RadarFrame, palette: String, cap: Boolean, maxZoom: Int): ComposedFrame {
        val hit = recent.indexOfFirst { it.frame === frame && it.maxZoom == maxZoom && it.cap == cap && it.palette == palette }
        if (hit >= 0) {
            // To the front, so the frames in use stay found while one more passes through.
            val found = recent.removeAt(hit)
            recent.addFirst(found)
            return found.composed
        }
        val key = Key(frame, palette, cap, maxZoom)
        val composed = frames[key] ?: run {
            if (frames.size >= max) {
                frames.clear()
                recent.clear()
            }
            plan(frame, palette, cap, maxZoom).also { frames[key] = it }
        }
        recent.addFirst(Recent(frame, palette, cap, maxZoom, composed))
        if (recent.size > RECENT) recent.removeLast()
        return composed
    }

    private companion object {
        /** Frames found by identity: the drawn, held, shown and next ones, each capped and deep. */
        const val RECENT = 8
    }
}

/**
 * Whether [frame] is [before] again, perhaps with a network that came late: the same step and the same tile id. The tile
 * id alone is not enough, because every DWD forecast step shares one, and each step has network inputs of its own.
 */
internal fun lateCopyOf(before: RadarFrame, frame: RadarFrame): Boolean =
    before.step == frame.step && before.tileId == frame.tileId

/**
 * Adds [frame] to [loaded], the frames whose layers are on the map. Then drops the oldest frames past [max], never one
 * [keep] holds: that would blank or reload a frame being drawn, shown or mounted ahead.
 *
 * A frame already there is matched as [lateCopyOf] it, and a copy with other content (such as a network that came late)
 * takes its place, unless [byContent]: then it is matched by its whole content and the new copy is added beside the
 * old one, so the old one stays drawn while the new one loads and fades in over it (the composed path, where each copy
 * is one source of its own).
 */
internal fun mountFrame(
    loaded: MutableList<RadarFrame>,
    frame: RadarFrame,
    keep: (RadarFrame) -> Boolean,
    max: Int,
    byContent: Boolean = false,
) {
    val at = loaded.indexOfFirst { if (byContent) it == frame else lateCopyOf(it, frame) }
    if (at < 0) loaded.add(frame) else if (loaded[at] != frame) loaded[at] = frame
    while (loaded.size > max) loaded.remove(loaded.firstOrNull { !keep(it) } ?: break)
}

/**
 * The deep variant ([ZoomPolicy]) of the frame resting on screen: [frame] has it mounted, and [phase] says how far it
 * has come. Only one frame has one at a time; every other frame, and this one while it plays, is drawn from its
 * playback variant, capped at [ZoomPolicy.PLAYBACK_MAX_ZOOM].
 */
internal data class Sharpening(val frame: RadarFrame, val phase: Phase) {
    enum class Phase {
        /** Mounted too faintly to see, so the map asks for its tiles; the playback variant is drawn. */
        LOADING,

        /** Its tiles are in: it fades in over the playback variant, which stays drawn under it. */
        FADING,

        /**
         * Drawn alone: the playback variant under it is mounted ahead, too faintly to see, so the map keeps asking for
         * its tiles as it pans and playing again draws it at once.
         */
        SHARP,

        /** Going: the playback variant is drawn again under it, and it is dropped once that has faded in. */
        LEAVING,
    }

    companion object {
        /**
         * Whether [frame], drawn at [viewZoom], should have its deep variant, [depth] deep: only while the timeline
         * rests, and only where the map asks for tiles deeper than the playback cap ([ZoomPolicy.needsDeep]).
         */
        fun wanted(frame: RadarFrame?, depth: Int, playing: Boolean, viewZoom: Double): Boolean =
            frame != null && !playing && ZoomPolicy.needsDeep(depth, viewZoom)
    }
}

/** How a composed layer is drawn: at the radar's opacity, faintly so its tiles load ahead, or not at all. */
internal enum class Look { VISIBLE, AHEAD, HIDDEN }

/** One composed source on the map, [frame], drawn as [look] says. */
internal data class ComposedLayer(val frame: ComposedFrame, val look: Look)

/**
 * The frames to mount ahead: [next], the frame after the one playing; [shown], the timeline's frame; [selected], the frame
 * of the selected step; and [around], the frames near a needle being dragged ([DragMode.window]).
 *
 * [shown] comes through a flow of its own and can still name the step before when [next] has moved on, so a frame
 * the timeline just stepped to would be in none of the sets and be hidden for a recomposition. Its mounted layer then
 * counts as new when it comes back, and the map is not seen to have answered it. [selected] is set first, so it covers
 * that gap; it is looked up from the frames and the selected step (see [com.meteocool.shared.timeline.TimelineState.shownFrame]).
 */
internal fun aheadFrames(next: RadarFrame?, shown: RadarFrame?, selected: RadarFrame?, around: List<RadarFrame> = emptyList()): List<RadarFrame> =
    (listOfNotNull(next, shown, selected) + around).distinct()

/**
 * The composed layers for [loaded], bottom to top, each frame by its playback variant ([composedOf]): [shown] and
 * [held] are visible, a frame in [ahead] is drawn faintly, the rest is hidden. Frames are matched by their whole
 * content, so two copies of one tile id (a network that came late) are two layers, one fading into the other.
 * The frame [sharp] names also gets its deep variant ([deepOf]) right above its playback one, drawn as its phase says,
 * and [deepAhead] (a late network's copy of the frame at rest, loading to take over) gets its own mounted ahead.
 * [releasing], the frame such a copy took over from, is drawn as its phase says while it is held under the copy.
 * Two frames with one signature are one layer, drawn as the more visible of them.
 *
 * [shown] and its deep variant go on top, whatever its place in [loaded]: it fades in over [held], which stays fully
 * drawn under it until it is in (MapScreen). A frame that comes round again in a loop is still mounted at its old
 * place, which can be under the frame it follows.
 */
internal fun composedLayers(
    loaded: List<RadarFrame>,
    shown: RadarFrame?,
    held: RadarFrame?,
    ahead: List<RadarFrame>,
    sharp: Sharpening?,
    composedOf: (RadarFrame) -> ComposedFrame,
    deepOf: (RadarFrame) -> ComposedFrame,
    deepAhead: RadarFrame? = null,
    releasing: Sharpening? = null,
): List<ComposedLayer> {
    val layers = LinkedHashMap<String, ComposedLayer>()
    fun add(frame: ComposedFrame, look: Look) {
        val earlier = layers[frame.signature]
        layers[frame.signature] = ComposedLayer(frame, if (earlier == null || look < earlier.look) look else earlier.look)
    }
    (loaded.filter { it != shown } + loaded.filter { it == shown }).forEach { frame ->
        val visible = shown != null && (frame == shown || frame == held)
        val look = if (visible) Look.VISIBLE else if (frame in ahead) Look.AHEAD else Look.HIDDEN
        val playback = composedOf(frame)
        val phase = (sharp?.takeIf { it.frame == frame } ?: releasing?.takeIf { it.frame == frame })?.phase
        val deep = if (phase != null || frame == deepAhead) deepOf(frame).takeIf { it.signature != playback.signature } else null
        if (deep == null) {
            add(playback, look)
            return@forEach
        }
        if (phase == null) {
            add(playback, look)
            add(deep, Look.AHEAD)
            return@forEach
        }
        add(playback, if (visible && phase == Sharpening.Phase.SHARP) Look.AHEAD else look)
        add(deep, when {
            !visible -> Look.HIDDEN
            phase == Sharpening.Phase.LOADING -> Look.AHEAD
            else -> Look.VISIBLE
        })
    }
    return layers.values.toList()
}
