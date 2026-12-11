package com.meteocool.shared.radar

/**
 * Each network's exact ground, from core's `spec/coverage.json` ([NetworkPolygonData]), as core cuts its tiles
 * with them (`layers/extents.ts`, `tileMask.ts`):
 *
 * - [exclusive]: where network alone draws. Its tiles are clipped to it, so no two networks colour one pixel.
 * - [dwdHole]: what is cut out of DWD's tile on a step the network has a frame for, so DWD does not draw
 *   under (and, its colours being translucent, through) the network there (`networkHoles.ts`).
 *
 * [NetworkCoverage.keep] is the bounding box of [exclusive], the cheap first test.
 */
object NetworkPolygons {
    /**
     * One polygon in web mercator metres (EPSG:3857). Its [rings] are filled as a canvas fills one path, with the
     * nonzero rule: core winds them to nest, so a hole's ring is wound against its outer ring.
     */
    class Polygon(val rings: List<DoubleArray>) {
        /** Each ring is x0, y0, x1, y1, ...; the last point joins the first. */
        val box: NetworkCoverage.Box = run {
            var minX = Double.POSITIVE_INFINITY
            var minY = Double.POSITIVE_INFINITY
            var maxX = Double.NEGATIVE_INFINITY
            var maxY = Double.NEGATIVE_INFINITY
            rings.forEach { ring ->
                for (i in ring.indices step 2) {
                    minX = minOf(minX, ring[i]); maxX = maxOf(maxX, ring[i])
                    minY = minOf(minY, ring[i + 1]); maxY = maxOf(maxY, ring[i + 1])
                }
            }
            NetworkCoverage.Box(minX, minY, maxX, maxY)
        }

        /** Whether the point is inside, by the nonzero rule. */
        fun contains(x: Double, y: Double): Boolean {
            var winding = 0
            rings.forEach { ring ->
                val n = ring.size / 2
                for (i in 0 until n) {
                    val j = (i + 1) % n
                    val y1 = ring[i * 2 + 1]
                    val y2 = ring[j * 2 + 1]
                    if ((y1 <= y) == (y2 <= y)) continue
                    val x1 = ring[i * 2]
                    val cross = x1 + (y - y1) / (y2 - y1) * (ring[j * 2] - x1)
                    if (cross > x) winding += if (y2 > y1) 1 else -1
                }
            }
            return winding != 0
        }
    }

    /** Where network [code] alone draws; null for a network core doesn't know. */
    fun exclusive(code: String?): Polygon? = code?.let { POLYGONS[it]?.first }

    /** What network [code] cuts out of DWD; null for one that cuts nothing (no DWD radar reaches it) or is unknown. */
    fun dwdHole(code: String?): Polygon? = code?.let { POLYGONS[it]?.second }

    private val POLYGONS: Map<String, Pair<Polygon?, Polygon?>> by lazy {
        NetworkPolygonData.DOMAINS.mapValues { (_, encoded) -> parse(encoded.first) to parse(encoded.second) }
    }

    /** Rings split by `|`, points by spaces, `x,y` each. */
    internal fun parse(encoded: String): Polygon? {
        if (encoded.isEmpty()) return null
        val rings = encoded.split('|').map { ring ->
            val points = ring.split(' ')
            DoubleArray(points.size * 2).also { xy ->
                points.forEachIndexed { k, point ->
                    val comma = point.indexOf(',')
                    xy[k * 2] = point.substring(0, comma).toDouble()
                    xy[k * 2 + 1] = point.substring(comma + 1).toDouble()
                }
            }
        }
        return Polygon(rings)
    }
}
