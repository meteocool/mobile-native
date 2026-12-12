package com.meteocool.shared.radar

import kotlin.math.abs
import kotlin.math.cosh

/**
 * Where each national network (hx) may draw, copied from core so both clients ask for the same tiles.
 *
 * - [keep]: the bounding box of the ground the network alone draws (`domains.<code>.exclusive` in
 *   core's `spec/coverage.json`, EPSG:3857). Where two networks overlap, `extents.ts` gives the
 *   ground to one of them. The exact polygon then decides the tile's pixels ([NetworkPolygons], [TileCut]).
 * - [reach]: [keep] grown by the band a network also fills past its ground ([TileCut.BAND_METRES]). A tile
 *   outside it gets nothing from the network and is answered without a request.
 *
 * DWD (the frame's own tile) has no entry: it is drawn everywhere it has data.
 */
object NetworkCoverage {
    /** A rectangle in web mercator metres (EPSG:3857). */
    data class Box(val minX: Double, val minY: Double, val maxX: Double, val maxY: Double) {
        /** Whether the two touch or overlap, as core's `overlaps` decides it. */
        fun overlaps(other: Box): Boolean =
            minX <= other.maxX && maxX >= other.minX && minY <= other.maxY && maxY >= other.minY
    }

    /**
     * The deepest zoom network [code]'s composite is asked for in the live timeline, as core cuts its networks
     * (`NETWORK_MAX_ZOOM` is 8, the United States' 7, in `layers/network.ts`); deeper, the map overzooms it.
     */
    fun liveMaxZoom(code: String): Int = if (code == "us") 7 else 8

    private const val HALF_WORLD = 20037508.342789244
    private const val EARTH_RADIUS = 6378137.0

    /** Where network [code] may draw; null for a network core doesn't know, which then draws everywhere. */
    fun keep(code: String?): Box? = KEEP[code]

    /** [keep] of network [code] grown to cover [TileCut.BAND_METRES] past it; null for a network core doesn't know. */
    fun reach(code: String?): Box? = REACH[code]

    /**
     * [box] grown by the band on every side. A ground metre is sec(latitude) = cosh(y / R) mercator metres, and grows
     * with |y|: the band is taken at the box's edge nearest a pole, plus 200 km of y for the box's own growth.
     */
    private fun grown(box: Box): Box {
        val margin = TileCut.BAND_METRES * cosh((maxOf(abs(box.minY), abs(box.maxY)) + 2e5) / EARTH_RADIUS)
        return Box(box.minX - margin, box.minY - margin, box.maxX + margin, box.maxY + margin)
    }

    /** The ground tile [z]/[x]/[tmsY] (TMS rows, counted from the south) covers. */
    fun tile(z: Int, x: Int, tmsY: Int): Box {
        val size = 2 * HALF_WORLD / (1 shl z)
        val minX = -HALF_WORLD + x * size
        val minY = -HALF_WORLD + tmsY * size
        return Box(minX, minY, minX + size, minY + size)
    }

    /** Whether a layer kept to [keep] draws anything in tile [z]/[x]/[tmsY]. Always true without a box. */
    fun keeps(keep: Box?, z: Int, x: Int, tmsY: Int): Boolean = keep == null || tile(z, x, tmsY).overlaps(keep)

    private val KEEP = mapOf(
        "ch" to Box(662886.3, 5474309.7, 1431787.7, 6073839.5),
        "fr" to Box(-879053.1, 4814534.4, 1402305.8, 6801561.5),
        "cz" to Box(1344309.9, 5994490.9, 2096973.6, 6628374.4),
        "pl" to Box(1547412.0, 6166167.6, 2842275.1, 7632412.7),
        "be" to Box(-39348.1, 6350079.3, 709608.9, 6996741.7),
        "sk" to Box(1573771.2, 5860318.3, 2695646.4, 6377594.7),
        "lt" to Box(2123880.9, 6870325.6, 3224722.1, 7927046.9),
        "ee" to Box(2383617.9, 7652115.7, 3317890.4, 8400675.0),
        "ie" to Box(-1402283.6, 6526252.3, -276225.1, 7494140.4),
        "hr" to Box(1231122.3, 4960217.0, 2435792.3, 5985897.1),
        "dk" to Box(536006.3, 7190591.8, 1880991.3, 8095910.3),
        "nl" to Box(119186.6, 6576759.1, 801334.0, 7400528.8),
        "fi" to Box(2129214.4, 7943667.0, 3847047.3, 11093271.7),
        "se" to Box(1248108.0, 7428659.0, 2750774.0, 10762089.1),
        "no" to Box(57326.3, 7640817.7, 3948875.0, 12031243.1),
        "us" to Box(-14471533.8, 2325662.5, -6679169.4, 7361866.1),
    )

    private val REACH = KEEP.mapValues { (_, box) -> grown(box) }
}
