package com.meteocool.shared.radar

import com.meteocool.shared.api.TileUrls

/**
 * The raster layers the map draws for the loaded radar frames, bottom to top: each
 * frame itself (DWD), then its national networks (hx) on top, as core stacks them.
 * Each network is kept to its exclusive ground and DWD has the networks' holes cut
 * out ([TileCut]), so exactly one radar colours any pixel.
 *
 * A layer's id is its palette and tile, and MapLibre refuses a style that declares one
 * id twice. Tiles do repeat: a network that publishes less often than the steps come
 * lists the same composite under two steps, so two loaded hx frames both carry it.
 * Each tile therefore gets one layer, at its first place, visible if any frame that
 * carries it is shown. Its place may then be under the shown frame's own tile, which
 * has that network's hole cut out, so it still shows.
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
         * The deepest zoom its tiles are asked for, past which the map overzooms: the index's, or for a
         * network in the live timeline [NetworkCoverage.liveMaxZoom] if that is less. Null when neither says.
         */
        val maxZoom: Int? = index?.maxZoom,
        /** Where a network may draw ([NetworkCoverage.keep]); its tiles outside are answered blank. Null draws everywhere. */
        val keep: NetworkCoverage.Box? = null,
        /** A network's rectangle ([NetworkCoverage.extent]): no tile outside it is asked for. */
        val extent: NetworkCoverage.Extent? = null,
        /** The zoom the plan capped it at, part of [id]: a source can't change its zoom range once it exists. */
        val cap: Int? = null,
        /** How its tiles are cut ([TileCut]); null when they are drawn whole. Part of [id] and of [url]. */
        val cut: TileCut? = null,
        /**
         * Not [visible] but mounted ahead of its step, drawn too faintly to see so that the map loads its tiles
         * ([FrameReadiness]). Not part of [id]: the layer and its source stay when it turns visible.
         */
        val ahead: Boolean = false,
    ) {
        val id: String get() = layerId(palette, tileId, cap) + (cut?.param?.let { "-$it" } ?: "")

        /** The URL template the map asks for its tiles with ([TileUrls.radar]). */
        val url: String get() = TileUrls.radar(tileId, palette, bucket, cut?.param)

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
     * [capNetworks] limits how deep the networks' tiles are asked for ([NetworkCoverage.liveMaxZoom]), as
     * core cuts them in the live timeline; an archive keeps full depth. The frame's own (DWD) tile is
     * never capped: it goes as deep as its index, z9 for observations, as core's DWD layer does.
     *
     * [networksInView], when given, leaves out the networks whose rectangle is out of view: their sources would
     * ask for nothing there but still cost the map a source each per frame.
     *
     * [ahead] are frames mounted before they are drawn (the next playback step, or a step not loaded yet): their
     * layers are [TileLayer.ahead] unless another frame makes them visible.
     */
    fun layers(
        loaded: List<RadarFrame>,
        shown: RadarFrame?,
        palette: String,
        held: RadarFrame? = null,
        capNetworks: Boolean = false,
        networksInView: Set<String>? = null,
        ahead: Collection<RadarFrame> = emptyList(),
    ): List<TileLayer> {
        val byId = LinkedHashMap<String, TileLayer>()
        fun add(layer: TileLayer) {
            val earlier = byId[layer.id]
            byId[layer.id] = if (earlier == null) layer else {
                val visible = earlier.visible || layer.visible
                earlier.copy(visible = visible, ahead = !visible && (earlier.ahead || layer.ahead))
            }
        }
        val aheadIds = ahead.mapTo(HashSet()) { it.tileId }
        loaded.forEach { frame ->
            val colours = RadarProducts.paletteFor(frame.encoding, palette)
            val visible = shown != null && (frame.tileId == shown.tileId || frame.tileId == held?.tileId)
            val early = !visible && frame.tileId in aheadIds
            fun layer(tileId: String, bucket: String, code: String?, cut: TileCut?): TileLayer {
                val index = frame.indexes[tileId]
                val cap = if (capNetworks && code != null) NetworkCoverage.liveMaxZoom(code) else null
                val maxZoom = listOfNotNull(index?.maxZoom, cap).minOrNull()
                return TileLayer(
                    tileId, colours, bucket, visible, index, maxZoom,
                    keep = NetworkCoverage.keep(code),
                    extent = NetworkCoverage.extent(code),
                    cap = cap,
                    cut = cut?.takeIf { it.param != null },
                    ahead = early,
                )
            }
            // DWD has a hole wherever a network with a frame on this step draws, whether that network is in view
            // or not: the hole is the same tile either way, and dropping it would change DWD's tiles on a pan.
            add(layer(frame.tileId, frame.bucket, null, TileCut.holes(frame.networkCodes.values)))
            frame.networkTileIds.forEach { tileId ->
                val code = frame.networkCodes[tileId]
                if (networksInView != null && code != null && code !in networksInView) return@forEach
                add(layer(tileId, TileUrls.RADAR_BUCKET, code, code?.let { TileCut(keep = it) }))
            }
        }
        return byId.values.toList()
    }
}
