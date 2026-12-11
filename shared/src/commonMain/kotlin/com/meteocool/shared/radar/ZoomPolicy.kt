package com.meteocool.shared.radar

/**
 * Which zoom a radar frame is composed to. While the timeline plays or is scrubbed every frame is capped at
 * [PLAYBACK_MAX_ZOOM], so a past and a forecast step cost the same at every map zoom; paused, the frame on screen
 * sharpens to its full depth. Not wired into the map yet: L2.1 does that.
 *
 * A source's max zoom is fixed when it is created, so sharpening means mounting a second source for the same frame at
 * full depth. The composed tile key has no max zoom in it ([TileRecipe.key]), so both variants share every tile at
 * [PLAYBACK_MAX_ZOOM] and below; [addedByDeep] names the ones the deep variant adds.
 */
object ZoomPolicy {
    /** The deepest zoom a frame is composed at during playback. One constant, so it can become a setting later. */
    const val PLAYBACK_MAX_ZOOM = FramePlan.PLAYBACK_MAX_ZOOM

    /** A cap that never bites: every frame keeps its own depth. Pass it as `cap` for variant (b) of the plan. */
    const val NO_CAP = Int.MAX_VALUE

    /**
     * The max zoom to request for a frame whose own depth is [frameDepth]: the shallower of the two while [playing]
     * (also while scrubbing), its full depth when paused. A frame shallower than [cap] keeps its own depth.
     */
    fun maxZoom(frameDepth: Int, playing: Boolean, cap: Int = PLAYBACK_MAX_ZOOM): Int =
        if (playing) minOf(frameDepth, cap) else frameDepth

    /**
     * Whether a paused frame needs the deep variant: the map is zoomed past [cap] and the frame is deeper than it.
     * At [cap] and below, and for a frame no deeper than [cap], the playback source already shows everything.
     * The strict comparison is the rule to check against the zoom MapLibre switches tile levels at (L2.1).
     */
    fun needsDeep(frameDepth: Int, viewZoom: Double, cap: Int = PLAYBACK_MAX_ZOOM): Boolean =
        frameDepth > cap && viewZoom > cap

    /**
     * What the deep variant [deep] has to fetch on top of the playback variant [playback] for the visible [tiles]:
     * the recipes whose key the playback variant doesn't have. Tiles at or above the cap are not among them, they
     * share their key.
     */
    fun addedByDeep(playback: ComposedFrame, deep: ComposedFrame, tiles: Collection<TileAddress>): List<TileRecipe> {
        val shown = tiles.mapNotNullTo(HashSet()) { playback.recipe(it.z, it.x, it.tmsY)?.key }
        return tiles.mapNotNull { deep.recipe(it.z, it.x, it.tmsY) }.filter { it.key !in shown }
    }
}
