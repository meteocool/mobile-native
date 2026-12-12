package com.meteocool.shared.radar

import kotlin.math.hypot

/**
 * Each network's exact ground, from core's `spec/coverage.json` ([NetworkPolygonData]), as core cuts its tiles
 * with them (`layers/extents.ts`, `tileMask.ts`):
 *
 * - [exclusive]: where network alone draws. Its tiles are laid over what is below there, and within a band of it
 *   under what is below ([TileCut]), so no two networks claim one pixel as theirs.
 *
 * Core also cuts holes out of DWD's tile (`networkHoles.ts`); the app doesn't, it lays a network over or under DWD
 * instead ([TileCut]), so [NetworkPolygonData] holds the holes but they are not read.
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

        /**
         * How the polygon meets [tile], without testing any pixel: [Cover.CROSSES] when an edge passes through it,
         * otherwise wholly inside or outside, which its centre decides.
         */
        fun cover(tile: NetworkCoverage.Box): Cover {
            if (!box.overlaps(tile)) return Cover.OUTSIDE
            rings.forEach { ring ->
                val n = ring.size / 2
                for (i in 0 until n) {
                    val j = (i + 1) % n
                    if (segmentMeets(ring[i * 2], ring[i * 2 + 1], ring[j * 2], ring[j * 2 + 1], tile)) return Cover.CROSSES
                }
            }
            return if (contains((tile.minX + tile.maxX) / 2, (tile.minY + tile.maxY) / 2)) Cover.INSIDE else Cover.OUTSIDE
        }

        /**
         * How the polygon meets [tile] and its surroundings within the reach of each pixel, without testing any pixel.
         * [onTile] is [cover] of [tile], which the caller has at hand. A pixel's reach is [reach] (web mercator metres)
         * at most, and [minReach] at least, across the tile.
         *
         * - [Cover.INSIDE]: every pixel is inside the polygon or within reach of it. That holds when the polygon covers
         *   the tile, and when the tile's centre is so near an edge that even its far corner is within [minReach].
         * - [Cover.OUTSIDE]: no pixel is inside the polygon or within reach of it.
         * - [Cover.CROSSES]: some may be: an edge meets the tile grown by [reach] on every side, a square, which is
         *   more than the disc a pixel's reach is, so the pixels decide.
         */
        fun near(tile: NetworkCoverage.Box, reach: Double, minReach: Double, onTile: Cover): Cover {
            if (onTile == Cover.INSIDE) return Cover.INSIDE
            val grown = NetworkCoverage.Box(tile.minX - reach, tile.minY - reach, tile.maxX + reach, tile.maxY + reach)
            if (!box.overlaps(grown)) return Cover.OUTSIDE
            // Every pixel is within half the tile's diagonal of its centre, so within that plus the centre's
            // distance to the nearest edge of that edge.
            val centreX = (tile.minX + tile.maxX) / 2
            val centreY = (tile.minY + tile.maxY) / 2
            val halfDiagonal = hypot(tile.maxX - tile.minX, tile.maxY - tile.minY) / 2
            if (distanceTo(centreX, centreY) + halfDiagonal <= minReach) return Cover.INSIDE
            if (onTile == Cover.CROSSES) return Cover.CROSSES
            rings.forEach { ring ->
                val n = ring.size / 2
                for (i in 0 until n) {
                    val j = (i + 1) % n
                    if (segmentMeets(ring[i * 2], ring[i * 2 + 1], ring[j * 2], ring[j * 2 + 1], grown)) return Cover.CROSSES
                }
            }
            return Cover.OUTSIDE
        }

        /** The distance from a point to the nearest edge, in web mercator metres. */
        private fun distanceTo(x: Double, y: Double): Double {
            var best = Double.POSITIVE_INFINITY
            rings.forEach { ring ->
                val n = ring.size / 2
                for (i in 0 until n) {
                    val j = (i + 1) % n
                    val ax = ring[i * 2]
                    val ay = ring[i * 2 + 1]
                    val dx = ring[j * 2] - ax
                    val dy = ring[j * 2 + 1] - ay
                    val length = dx * dx + dy * dy
                    val t = if (length == 0.0) 0.0 else (((x - ax) * dx + (y - ay) * dy) / length).coerceIn(0.0, 1.0)
                    best = minOf(best, hypot(ax + t * dx - x, ay + t * dy - y))
                }
            }
            return best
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

    enum class Cover { INSIDE, OUTSIDE, CROSSES }

    /** Whether segment ([x1], [y1])-([x2], [y2]) meets [box] (Liang-Barsky clipping). */
    private fun segmentMeets(x1: Double, y1: Double, x2: Double, y2: Double, box: NetworkCoverage.Box): Boolean {
        val dx = x2 - x1
        val dy = y2 - y1
        var t0 = 0.0
        var t1 = 1.0
        fun clip(p: Double, q: Double): Boolean {
            if (p == 0.0) return q >= 0
            val r = q / p
            if (p < 0) {
                if (r > t1) return false
                if (r > t0) t0 = r
            } else {
                if (r < t0) return false
                if (r < t1) t1 = r
            }
            return true
        }
        return clip(-dx, x1 - box.minX) && clip(dx, box.maxX - x1) && clip(-dy, y1 - box.minY) && clip(dy, box.maxY - y1)
    }

    /** Where network [code] alone draws; null for a network core doesn't know. */
    fun exclusive(code: String?): Polygon? = code?.let { POLYGONS[it] }

    /** Parses the polygons now, so the first tile cut later finds them ready. A pass over every network: off the main thread. */
    fun warm() {
        POLYGONS.size
    }

    private val POLYGONS: Map<String, Polygon?> by lazy {
        NetworkPolygonData.DOMAINS.mapValues { (_, encoded) -> parse(encoded.first) }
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
