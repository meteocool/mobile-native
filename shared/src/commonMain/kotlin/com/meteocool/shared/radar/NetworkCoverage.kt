package com.meteocool.shared.radar

import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

/**
 * Where each national network (hx) may draw, copied from core so both clients ask for the same tiles.
 *
 * - [keep]: the bounding box of the ground the network alone draws (`domains.<code>.exclusive` in
 *   core's `spec/coverage.json`, EPSG:3857). Where two networks overlap, `extents.ts` gives the
 *   ground to one of them, so a tile outside a network's box would be drawn over or thrown away:
 *   it is answered blank without a request. The exact polygon then cuts the tile's pixels
 *   ([NetworkPolygons], [TileCut]).
 * - [extent]: the network's rectangle (`extents.ts`, degrees). Core prefetches only the part of
 *   the view inside it, and no layer asks for tiles outside it.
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

    /** West, south, east, north in degrees. */
    data class Extent(val west: Double, val south: Double, val east: Double, val north: Double)

    /**
     * The deepest zoom network [code]'s composite is asked for in the live timeline, as core cuts its networks
     * (`NETWORK_MAX_ZOOM` is 8, the United States' 7, in `layers/network.ts`); deeper, the map overzooms it.
     */
    fun liveMaxZoom(code: String): Int = if (code == "us") 7 else 8

    private const val HALF_WORLD = 20037508.342789244

    /** The tilt, in degrees, past which [inView] counts every network in view. */
    const val MAX_TILT = 20.0

    /** Where network [code] may draw; null for a network core doesn't know, which then draws everywhere. */
    fun keep(code: String?): Box? = KEEP[code]

    /** Network [code]'s rectangle; null for one core doesn't know. */
    fun extent(code: String?): Extent? = EXTENTS[code]

    /** The ground tile [z]/[x]/[tmsY] (TMS rows, counted from the south) covers. */
    fun tile(z: Int, x: Int, tmsY: Int): Box {
        val size = 2 * HALF_WORLD / (1 shl z)
        val minX = -HALF_WORLD + x * size
        val minY = -HALF_WORLD + tmsY * size
        return Box(minX, minY, minX + size, minY + size)
    }

    /**
     * The networks whose ground meets the view: [widthDp] by [heightDp] around ([lon], [lat]) at [zoom], grown
     * by [margin] of its size each way so a pan or a rotation does not uncover a missing network at once.
     * MapLibre draws the world 512 dp wide at zoom 0.
     *
     * A tilted view reaches towards the horizon, far past that square. Past [MAX_TILT] degrees of [tilt] the answer
     * is null, every network: DWD keeps every network's hole, so a network left out there would blank its rain.
     * Up to it, the far edge reaches less than 1.3 times as far as an untilted one, which [margin] covers.
     */
    fun inView(
        lon: Double,
        lat: Double,
        zoom: Double,
        widthDp: Double,
        heightDp: Double,
        tilt: Double = 0.0,
        margin: Double = 0.5,
    ): Set<String>? {
        if (tilt > MAX_TILT) return null
        val metresPerDp = 2 * HALF_WORLD / (512.0 * 2.0.pow(zoom))
        val x = lon / 180.0 * HALF_WORLD
        val clamped = lat.coerceIn(-85.05, 85.05) * PI / 180.0
        val y = ln(tan(PI / 4 + clamped / 2)) / PI * HALF_WORLD
        // The longer side both ways: the view may be turned.
        val half = maxOf(widthDp, heightDp) * (0.5 + margin) * metresPerDp
        val view = Box(x - half, y - half, x + half, y + half)
        return KEEP.filterValues { it.overlaps(view) }.keys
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

    private val EXTENTS = mapOf(
        "ch" to Extent(2.8, 43.7, 13.1, 49.6),
        "fr" to Extent(-8.1, 39.6, 12.7, 52.5),
        "cz" to Extent(10.1, 47.1, 20.5, 52.1),
        "pl" to Extent(12.0, 47.8, 25.6, 56.8),
        "be" to Extent(-0.6, 47.6, 9.1, 53.5),
        "sk" to Extent(13.8, 46.0, 24.3, 51.5),
        "lt" to Extent(18.2, 52.3, 29.1, 57.9),
        "ee" to Extent(20.1, 56.2, 29.9, 61.7),
        "ie" to Extent(-12.7, 50.4, -2.4, 55.7),
        "hr" to Extent(10.9, 40.6, 21.9, 48.2),
        "dk" to Extent(4.8, 52.9, 18.7, 59.7),
        "nl" to Extent(1.0, 49.5, 8.8, 55.3),
        "fi" to Extent(17.0, 57.8, 34.7, 70.8),
        "se" to Extent(8.8, 54.0, 27.2, 70.0),
        "no" to Extent(0.4, 56.2, 35.5, 72.8),
        "us" to Extent(-130.0, 20.0, -60.0, 55.0),
    )
}
