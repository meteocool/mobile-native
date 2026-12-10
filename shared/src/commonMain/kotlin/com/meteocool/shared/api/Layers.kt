package com.meteocool.shared.api

import com.meteocool.shared.asObjectOrNull
import com.meteocool.shared.long
import com.meteocool.shared.parseJsonOrNull
import com.meteocool.shared.string

/**
 * The newest lightning tiles, from `/v3/lightning/layer`. Each tile set is
 * its own MVT source; the layer inside the tiles is named after [tileId]
 * without its dashes ([sourceLayer]), and each strike carries `time_wall`,
 * unix seconds.
 */
data class LightningLayer(val tileId: String, val processedTime: Long, val mostRecentStrike: Long?) {
    val sourceLayer: String get() = tileId.replace("-", "")

    companion object {
        fun parse(json: String): LightningLayer? {
            val root = parseJsonOrNull(json).asObjectOrNull() ?: return null
            val tileId = root.string("tile_id") ?: return null
            return LightningLayer(tileId, root.long("processed_time") ?: 0, root.long("most_recent_strike"))
        }
    }
}

/**
 * The newest rain motion field, from `/v3/motion/layer`: MVT points in the
 * layer `motion`, each with its eastward and northward speed `e` and `n` in
 * km/h, and the `level` (10 - zoom) it belongs to.
 */
data class MotionLayer(val tileId: String, val validAt: Long) {
    companion object {
        const val SOURCE_LAYER = "motion"

        fun parse(json: String): MotionLayer? {
            val root = parseJsonOrNull(json).asObjectOrNull() ?: return null
            val tileId = root.string("tile_id") ?: return null
            return MotionLayer(tileId, root.long("valid_at") ?: 0)
        }
    }
}

/** Where the map's tiles are, as MapLibre URL templates. */
object TileUrls {
    /** The current environment's asset host ([Backend.current]); radar, lightning and motion tiles live there. */
    val assets: String get() = Backend.current.assets

    /** The asset bucket of observed radar frames. */
    const val RADAR_BUCKET = "meteoradar"

    /** The asset bucket of nowcast frames, which are not in [RADAR_BUCKET]. */
    const val NOWCAST_BUCKET = "meteonowcast"

    /** Base map vector tiles, Protomaps schema, up to zoom 15. Production in every [BackendEnvironment]. */
    const val BASEMAP = "https://map.meteocool.com/20260104/{z}/{x}/{y}.mvt"

    /**
     * Query parameter that marks a radar value tile for the app's colouring
     * resource provider, with the palette to colour it in. The provider takes
     * it off again before the request leaves the app.
     */
    const val PALETTE_PARAM = "mc_palette"

    /**
     * A radar frame's value tiles, in TMS rows (`scheme: tms`), 512 px, zoom 3
     * to 9. [bucket] is the frame's [com.meteocool.shared.radar.RadarFrame.bucket].
     */
    fun radar(tileId: String, palette: String, bucket: String = RADAR_BUCKET, coarse: Boolean = false): String =
        "$assets/$bucket/$tileId/{z}/{x}/{y}.png?$PALETTE_PARAM=$palette" + if (coarse) "&$COARSE_MARK" else ""

    /**
     * Marks a tile asked for by a coarse underlay ([radar] with `coarse`): the app's provider
     * takes it off again ([coarseOf]), so the tile is the same one the full-resolution layer gets.
     */
    private const val COARSE_MARK = "mc_coarse=1"

    /** [url] without the coarse mark, and whether it had one. */
    fun coarseOf(url: String): Pair<String, Boolean> {
        val marked = url.contains("&$COARSE_MARK")
        return (if (marked) url.replace("&$COARSE_MARK", "") else url) to marked
    }

    fun lightning(tileId: String): String = "$assets/$RADAR_BUCKET/$tileId/{z}/{x}/{y}.pbf"

    fun motion(tileId: String): String = "$assets/$RADAR_BUCKET/$tileId/{z}/{x}/{y}.pbf"

    /**
     * Splits a marked radar tile URL into the URL to fetch and the palette,
     * or returns null when [url] is not one.
     */
    fun paletteOf(url: String): Pair<String, String>? {
        val marker = "$PALETTE_PARAM="
        val query = url.indexOf('?').takeIf { it >= 0 } ?: return null
        val params = url.substring(query + 1).split('&')
        val palette = params.firstOrNull { it.startsWith(marker) }?.removePrefix(marker) ?: return null
        val rest = params.filterNot { it.startsWith(marker) }
        val base = url.substring(0, query)
        return (if (rest.isEmpty()) base else base + "?" + rest.joinToString("&")) to palette
    }
}
