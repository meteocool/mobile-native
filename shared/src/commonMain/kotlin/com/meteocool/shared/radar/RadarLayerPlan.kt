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
        /**
         * The deepest zoom its tiles are asked for, past which the map overzooms: the index's, or
         * [NetworkCoverage.LIVE_MAX_ZOOM] for a live frame if that is less. Null when neither says.
         */
        val maxZoom: Int? = index?.maxZoom,
        /** Where a network may draw ([NetworkCoverage.keep]); its tiles outside are answered blank. Null draws everywhere. */
        val keep: NetworkCoverage.Box? = null,
        /** A network's rectangle ([NetworkCoverage.extent]): no tile outside it is asked for. */
        val extent: NetworkCoverage.Extent? = null,
        /** The zoom the plan capped it at, part of [id]: a source can't change its zoom range once it exists. */
        val cap: Int? = null,
    ) {
        val id: String get() = layerId(palette, tileId, cap)

        /** Whether the layer has the tile [z]/[x]/[tmsY]: not past [maxZoom], inside [keep] and in its index. */
        fun has(z: Int, x: Int, tmsY: Int): Boolean =
            (maxZoom == null || z <= maxZoom) && NetworkCoverage.keeps(keep, z, x, tmsY) && index?.has(z, x, tmsY) != false
    }

    // The palette is in the id, so a palette change never adds a layer under an id that is still being removed.
    fun layerId(palette: String, tileId: String, cap: Int? = null): String =
        "radar-$palette-$tileId" + (cap?.let { "-z$it" } ?: "")

    /**
     * [held] is the frame drawn before [shown], kept visible under it until [shown]'s tiles
     * have arrived, so a step never shows a blank map in between. It counts only while a
     * frame is shown: without one (an archive loading, or none to show) the map is empty.
     *
     * [cap] limits how deep tiles are asked for ([NetworkCoverage.LIVE_MAX_ZOOM] in the live
     * timeline, as core cuts its networks; null for an archive, which keeps full depth).
     */
    fun layers(
        loaded: List<RadarFrame>,
        shown: RadarFrame?,
        palette: String,
        held: RadarFrame? = null,
        cap: Int? = null,
    ): List<TileLayer> {
        val byId = LinkedHashMap<String, TileLayer>()
        fun add(layer: TileLayer) {
            val earlier = byId[layer.id]
            byId[layer.id] = if (earlier == null) layer else earlier.copy(visible = earlier.visible || layer.visible)
        }
        loaded.forEach { frame ->
            val colours = RadarProducts.paletteFor(frame.encoding, palette)
            val visible = shown != null && (frame.tileId == shown.tileId || frame.tileId == held?.tileId)
            fun layer(tileId: String, bucket: String, code: String?): TileLayer {
                val index = frame.indexes[tileId]
                val maxZoom = listOfNotNull(index?.maxZoom, cap).minOrNull()
                return TileLayer(
                    tileId, colours, bucket, visible, index, maxZoom,
                    keep = NetworkCoverage.keep(code),
                    extent = NetworkCoverage.extent(code),
                    cap = cap,
                )
            }
            frame.networkTileIds.forEach { add(layer(it, TileUrls.RADAR_BUCKET, frame.networkCodes[it])) }
            add(layer(frame.tileId, frame.bucket, null))
        }
        return byId.values.toList()
    }
}
