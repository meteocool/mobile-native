package com.meteocool.shared.radar

/**
 * Which zoom a radar frame is composed to. While the timeline plays or is scrubbed every frame is capped at
 * [PLAYBACK_MAX_ZOOM], so a past and a forecast step cost the same at every map zoom; paused, the frame on screen
 * sharpens to its full depth. The map does this only with the composer on (`MapScreen`).
 *
 * A source's max zoom is fixed when it is created, so sharpening means mounting a second source for the same frame at
 * full depth. The composed tile key has no max zoom in it ([TileRecipe.key]), so both variants share every tile at
 * [PLAYBACK_MAX_ZOOM] and below; [addedByDeep] names the ones the deep variant adds.
 */
object ZoomPolicy {
    /** The deepest zoom a frame is composed at during playback. One constant, so it can become a setting later. */
    const val PLAYBACK_MAX_ZOOM = 7

    /** A cap that never bites: every frame keeps its own depth. Pass it as `cap` for variant (b) of the plan. */
    const val NO_CAP = Int.MAX_VALUE

    /**
     * The max zoom to request for a frame whose own depth is [frameDepth]: the shallower of the two while [playing]
     * (also while scrubbing), its full depth when paused. A frame shallower than [cap] keeps its own depth.
     */
    fun maxZoom(frameDepth: Int, playing: Boolean, cap: Int = PLAYBACK_MAX_ZOOM): Int =
        if (playing) minOf(frameDepth, cap) else frameDepth

    /**
     * Whether a paused frame needs the deep variant: the frame is deeper than [cap] and the map asks for tiles deeper
     * than it, that is [tileZoomOf] [viewZoom] is past [cap] (from view zoom 7.5 on for a cap of 7). Otherwise the
     * playback source already draws every tile the map would ask for.
     */
    fun needsDeep(frameDepth: Int, viewZoom: Double, cap: Int = PLAYBACK_MAX_ZOOM): Boolean =
        frameDepth > cap && tileZoomOf(viewZoom) > cap

    /**
     * What the deep variant [deep] has to fetch on top of the playback variant [playback] for the visible [tiles],
     * which are the tiles at [tileZoomOf] the view zoom and their ancestors: the recipes whose key the playback
     * variant doesn't have, once per address. Tiles at the cap or shallower are not among them, they share their key.
     * Both must be the same step and palette.
     */
    fun addedByDeep(playback: ComposedFrame, deep: ComposedFrame, tiles: Collection<TileAddress>): List<TileRecipe> {
        require(playback.step == deep.step && playback.palette == deep.palette) { "Not the same frame" }
        val distinct = tiles.distinct()
        val shown = distinct.mapNotNullTo(HashSet()) { playback.recipe(it.z, it.x, it.tmsY)?.key }
        return distinct.mapNotNull { deep.recipe(it.z, it.x, it.tmsY) }.filter { it.key !in shown }
    }
}
