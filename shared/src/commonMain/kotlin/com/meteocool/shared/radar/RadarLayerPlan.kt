package com.meteocool.shared.radar

import com.meteocool.shared.api.TileUrls

/**
 * The raster layers the map draws for the loaded radar frames, bottom to top: each
 * frame's national networks (hx) under the frame itself.
 *
 * A layer's id is its palette and tile, and MapLibre refuses a style that declares one
 * id twice. Tiles do repeat: a network that publishes less often than the steps come
 * lists the same composite under two steps, so two loaded hx frames both carry it.
 * Each tile therefore gets one layer, at its first place, visible if any frame that
 * carries it is shown. Its place stays under the shown frame's own tile, since every
 * earlier frame's layers are below that one.
 */
object RadarLayerPlan {
    data class TileLayer(
        val tileId: String,
        val palette: String,
        val bucket: String,
        val visible: Boolean,
        /** Which of its tiles exist ([TileIndex]); null when the frame carries no index. */
        val index: TileIndex? = null,
    ) {
        val id: String get() = layerId(palette, tileId)
    }

    // The palette is in the id, so a palette change never adds a layer under an id that is still being removed.
    fun layerId(palette: String, tileId: String): String = "radar-$palette-$tileId"

    /**
     * [held] is the frame drawn before [shown], kept visible under it until [shown]'s tiles
     * have arrived, so a step never shows a blank map in between. It counts only while a
     * frame is shown: without one (an archive loading, or none to show) the map is empty.
     */
    fun layers(loaded: List<RadarFrame>, shown: RadarFrame?, palette: String, held: RadarFrame? = null): List<TileLayer> {
        val byId = LinkedHashMap<String, TileLayer>()
        fun add(layer: TileLayer) {
            val earlier = byId[layer.id]
            byId[layer.id] = if (earlier == null) layer else earlier.copy(visible = earlier.visible || layer.visible)
        }
        loaded.forEach { frame ->
            val colours = RadarProducts.paletteFor(frame.encoding, palette)
            val visible = shown != null && (frame.tileId == shown.tileId || frame.tileId == held?.tileId)
            frame.networkTileIds.forEach { add(TileLayer(it, colours, TileUrls.RADAR_BUCKET, visible, frame.indexes[it])) }
            add(TileLayer(frame.tileId, colours, frame.bucket, visible, frame.indexes[frame.tileId]))
        }
        return byId.values.toList()
    }

    /** How many zoom levels a coarse underlay sits below the map's zoom. */
    const val COARSE_STEPS = 3

    /**
     * The deepest zoom a coarse underlay of a frame with [index] asks for at map zoom [zoom]:
     * [COARSE_STEPS] above it, so a sixty-fourth of the tiles stands in while the sharp ones load.
     * Null when that would be no coarser than the full-resolution layer, or the frame has no index.
     */
    fun coarseZoom(index: TileIndex?, zoom: Int): Int? {
        val minZoom = index?.minZoom ?: return null
        return maxOf(minZoom, zoom - COARSE_STEPS).takeIf { it < zoom && it < (index.maxZoom ?: return null) }
    }
}
