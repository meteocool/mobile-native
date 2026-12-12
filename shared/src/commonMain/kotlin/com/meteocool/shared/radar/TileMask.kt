package com.meteocool.shared.radar

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cosh
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * How a radar tile is laid into a composed tile. DWD's tile is laid whole ([TileCut] with no [keep]). A network's tile
 * ([keep] its code) is laid two ways:
 *
 * - **over** what is below on its exclusive ground ([NetworkPolygons.exclusive]), where it has a value;
 * - **under** what is below within [BAND_METRES] of that ground ([Piece.Kind.REACH]): only where nothing below has
 *   a value.
 *
 * So inside a network's ground a pixel shows the network, and DWD where the network has nothing; near the border,
 * outside it, a pixel shows DWD (or the neighbour network whose ground it is), and this network where those have
 * nothing. Two radars disagree near a border, and cutting each to its side made rain end dead at the line; with the
 * fallback it stops where neither radar has it. The band applies wherever no other radar has data too (sea, outside
 * DWD's reach, `pl` into Belarus, `us` into Canada): the network's own echo up to [BAND_METRES] past its ground is
 * intended there. Core cuts instead (`layers/tileMask.ts`), so at borders the app no longer matches the web app
 * pixel for pixel.
 */
data class TileCut(val keep: String? = null) {
    /** The cut as short text, for a frame's signature ([ComposedFrame.signature]); null when it cuts nothing. */
    val param: String?
        get() = keep?.let { "f-$it" }

    /** How [shape] leaves a tile: decided from the polygons alone, or crossed by [Piece]s whose pixels need testing. */
    sealed interface Shape {
        /** The tile is laid [over] the parts below where [over] keeps a pixel, and [under] them where [under] does. */
        data class Settled(val over: TileMask, val under: TileMask) : Shape

        /**
         * The polygons whose edges pass through the tile, or whose reach does. Without a [Piece.Kind.GROUND] piece
         * nothing is laid over; without a [Piece.Kind.REACH] piece the whole tile is laid under (a tile wholly within
         * the band, and not crossed by the ground, is the settled [BAND] shape instead).
         */
        data class Crossed(val pieces: List<Piece>) : Shape
    }

    /**
     * One polygon of a cut, for network [code]: its exclusive ground ([Kind.GROUND]) or that ground grown by
     * [BAND_METRES] ([Kind.REACH]). A piece's mask of a tile ([inside]) depends only on the piece and the tile, so
     * it can be kept and shared between steps.
     */
    data class Piece(val code: String, val kind: Kind) {
        enum class Kind(val prefix: String) { GROUND("k-"), REACH("r-") }

        /** Names the piece in a cache key. */
        val key: String get() = kind.prefix + code

        /**
         * Which pixels of tile [z]/[x]/[tmsY], [size] square, have their centre inside the piece: a pass over every
         * pixel, so not for the main thread.
         */
        fun inside(z: Int, x: Int, tmsY: Int, size: Int): TileMask {
            val polygon = NetworkPolygons.exclusive(code) ?: return TileMask.Empty
            val tile = NetworkCoverage.tile(z, x, tmsY)
            val pixel = (tile.maxX - tile.minX) / size
            val reach = if (kind == Kind.REACH) reachOf(tile) else 0.0
            val edges = Edges(polygon, tile, reach)
            val bits = LongArray(words(size))
            val row = BooleanArray(size)
            var inside = 0
            for (r in 0 until size) {
                val y = tile.maxY - (r + 0.5) * pixel
                edges.fillRow(y, tile.minX, pixel, row)
                if (kind == Kind.REACH) edges.fillNear(y, reachAt(y), tile.minX, pixel, row)
                for (c in 0 until size) if (row[c]) {
                    val at = r * size + c
                    bits[at ushr 6] = bits[at ushr 6] or (1L shl (at and 63))
                    inside++
                }
            }
            return TileMask.of(size, bits, inside)
        }
    }

    /**
     * How the cut leaves tile [z]/[x]/[tmsY] (TMS rows), cheaply: each polygon is tested against the tile's square,
     * not its pixels. A tile beyond the network's reach is [Shape.Settled] empty and need not be fetched.
     */
    fun shape(z: Int, x: Int, tmsY: Int): Shape {
        // DWD, and a network core doesn't know (it has no polygon), are laid whole, as before.
        val code = keep ?: return WHOLE
        val polygon = NetworkPolygons.exclusive(code) ?: return WHOLE
        val tile = NetworkCoverage.tile(z, x, tmsY)
        val onTile = polygon.cover(tile)
        if (onTile == NetworkPolygons.Cover.INSIDE) return WHOLE
        val pieces = ArrayList<Piece>(2)
        if (onTile == NetworkPolygons.Cover.CROSSES) pieces += Piece(code, Piece.Kind.GROUND)
        when (polygon.near(tile, reachOf(tile), minReachOf(tile), onTile)) {
            NetworkPolygons.Cover.INSIDE -> Unit
            NetworkPolygons.Cover.CROSSES -> pieces += Piece(code, Piece.Kind.REACH)
            NetworkPolygons.Cover.OUTSIDE -> return EMPTY
        }
        return if (pieces.isEmpty()) BAND else Shape.Crossed(pieces)
    }

    /** How tile [z]/[x]/[tmsY] (TMS rows), [size] pixels square, is laid: [shape], then its pieces' pixels. */
    fun mask(z: Int, x: Int, tmsY: Int, size: Int): Shape.Settled = when (val shape = shape(z, x, tmsY)) {
        is Shape.Settled -> shape
        is Shape.Crossed -> combine(size, shape.pieces.map { it to it.inside(z, x, tmsY, size) })
    }

    /**
     * A polygon's edges that cross the tile's rows, or come within [margin] of them, for filling one row of pixels at
     * a time by the nonzero rule. Edges left or right of the tile stay: a row's winding counts the crossings to its left.
     */
    private class Edges(polygon: NetworkPolygons.Polygon, tile: NetworkCoverage.Box, margin: Double = 0.0) {
        private val x1: DoubleArray
        private val y1: DoubleArray
        private val x2: DoubleArray
        private val y2: DoubleArray

        init {
            val kept = ArrayList<DoubleArray>()
            polygon.rings.forEach { ring ->
                val n = ring.size / 2
                for (i in 0 until n) {
                    val j = (i + 1) % n
                    val ya = ring[i * 2 + 1]
                    val yb = ring[j * 2 + 1]
                    if (maxOf(ya, yb) < tile.minY - margin || minOf(ya, yb) > tile.maxY + margin) continue
                    kept += doubleArrayOf(ring[i * 2], ya, ring[j * 2], yb)
                }
            }
            x1 = DoubleArray(kept.size) { kept[it][0] }
            y1 = DoubleArray(kept.size) { kept[it][1] }
            x2 = DoubleArray(kept.size) { kept[it][2] }
            y2 = DoubleArray(kept.size) { kept[it][3] }
        }

        private val crossX = DoubleArray(x1.size)
        private val crossDir = IntArray(x1.size)

        /** Marks the pixels of a row at [y] whose centres are inside; pixel c's centre is at [left] + (c + 0.5) [pixel]. */
        fun fillRow(y: Double, left: Double, pixel: Double, out: BooleanArray) {
            var count = 0
            for (e in x1.indices) {
                if (y1[e] == y2[e] || (y1[e] <= y) == (y2[e] <= y)) continue
                crossX[count] = x1[e] + (y - y1[e]) / (y2[e] - y1[e]) * (x2[e] - x1[e])
                crossDir[count] = if (y2[e] > y1[e]) 1 else -1
                count++
            }
            // Sorted by x (insertion sort: a row crosses few edges).
            for (i in 1 until count) {
                val cx = crossX[i]
                val cd = crossDir[i]
                var k = i - 1
                while (k >= 0 && crossX[k] > cx) {
                    crossX[k + 1] = crossX[k]; crossDir[k + 1] = crossDir[k]; k--
                }
                crossX[k + 1] = cx; crossDir[k + 1] = cd
            }
            // A point is inside when the crossings to its right wind nonzero, the same as those to its left.
            var next = 0
            var winding = 0
            for (c in out.indices) {
                val cx = left + (c + 0.5) * pixel
                while (next < count && crossX[next] < cx) winding += crossDir[next++]
                out[c] = winding != 0
            }
        }

        private val lows = DoubleArray(x1.size)
        private val highs = DoubleArray(x1.size)

        /**
         * Also marks the pixels of the row at [y] whose centres are within [radius] of an edge: each edge's band of
         * that radius (a stadium, which is convex) meets the row in one interval; the intervals are merged, then
         * marked.
         */
        fun fillNear(y: Double, radius: Double, left: Double, pixel: Double, out: BooleanArray) {
            var count = 0
            for (e in x1.indices) {
                val ax = x1[e]; val ay = y1[e]; val bx = x2[e]; val by = y2[e]
                if (minOf(ay, by) - radius > y || maxOf(ay, by) + radius < y) continue
                var lo = Double.POSITIVE_INFINITY
                var hi = Double.NEGATIVE_INFINITY
                // The discs at both ends.
                val da = radius * radius - (y - ay) * (y - ay)
                if (da >= 0) { val h = sqrt(da); lo = minOf(lo, ax - h); hi = maxOf(hi, ax + h) }
                val db = radius * radius - (y - by) * (y - by)
                if (db >= 0) { val h = sqrt(db); lo = minOf(lo, bx - h); hi = maxOf(hi, bx + h) }
                // The rectangle between them: 0 <= along <= length and |across| <= radius, each linear in x.
                val dx = bx - ax
                val dy = by - ay
                val length = sqrt(dx * dx + dy * dy)
                if (length > 0) {
                    val ux = dx / length
                    val uy = dy / length
                    var from = Double.NEGATIVE_INFINITY
                    var to = Double.POSITIVE_INFINITY
                    // along(x) = (x - ax) ux + (y - ay) uy, across(x) = (x - ax) (-uy) + (y - ay) ux.
                    fun clip(slope: Double, offset: Double, min: Double, max: Double) {
                        if (slope == 0.0) {
                            if (offset < min || offset > max) { from = 1.0; to = 0.0 }
                            return
                        }
                        val p = ax + (min - offset) / slope
                        val q = ax + (max - offset) / slope
                        from = maxOf(from, minOf(p, q)); to = minOf(to, maxOf(p, q))
                    }
                    clip(ux, (y - ay) * uy, 0.0, length)
                    clip(-uy, (y - ay) * ux, -radius, radius)
                    if (from <= to) { lo = minOf(lo, from); hi = maxOf(hi, to) }
                }
                if (lo > hi) continue
                lows[count] = lo; highs[count] = hi; count++
            }
            // Sorted by start, then each merged run is marked once.
            for (i in 1 until count) {
                val l = lows[i]; val h = highs[i]
                var k = i - 1
                while (k >= 0 && lows[k] > l) { lows[k + 1] = lows[k]; highs[k + 1] = highs[k]; k-- }
                lows[k + 1] = l; highs[k + 1] = h
            }
            var i = 0
            while (i < count) {
                val start = lows[i]
                var end = highs[i]
                i++
                while (i < count && lows[i] <= end) { end = maxOf(end, highs[i]); i++ }
                // Pixel c's centre is at left + (c + 0.5) pixel.
                val first = maxOf(0, ceil((start - left) / pixel - 0.5).toInt())
                val last = minOf(out.size - 1, floor((end - left) / pixel - 0.5).toInt())
                for (c in first..last) out[c] = true
            }
        }
    }

    companion object {
        /**
         * How far past its ground a network still fills pixels nothing else has a value for, in metres on the ground.
         * Measured on real tiles at the German borders with Poland, Denmark and the Netherlands (z6, three steps on
         * 12 December 2026): of the pixels where the neighbour network has rain and DWD has none, about 97% lie
         * within 40 km of the border (Poland: 3,578 of 3,681), and none past 60 km. Past 40 km those pixels are well
         * inside DWD's own coverage, where a far radar's echo is more likely clutter or overshoot than rain DWD missed.
         */
        const val BAND_METRES = 40_000.0

        private const val EARTH_RADIUS = 6378137.0

        /** [BAND_METRES] in web mercator metres at mercator y [y]: a ground metre is sec(latitude) = cosh(y / R) of them. */
        internal fun reachAt(y: Double): Double = BAND_METRES * cosh(y / EARTH_RADIUS)

        /** [reachAt] at the tile's edge nearest a pole, the most it reaches anywhere in [tile]. */
        internal fun reachOf(tile: NetworkCoverage.Box): Double = reachAt(maxOf(abs(tile.minY), abs(tile.maxY)))

        /** [reachAt] at the tile's edge nearest the equator, the least it reaches anywhere in [tile]. */
        internal fun minReachOf(tile: NetworkCoverage.Box): Double =
            if (tile.minY <= 0.0 && tile.maxY >= 0.0) BAND_METRES else reachAt(minOf(abs(tile.minY), abs(tile.maxY)))

        private val WHOLE = Shape.Settled(TileMask.Whole, TileMask.Whole)
        private val EMPTY = Shape.Settled(TileMask.Empty, TileMask.Empty)
        private val BAND = Shape.Settled(TileMask.Empty, TileMask.Whole)

        /**
         * How a [size]-square tile is laid, from each crossing piece's [Piece.inside]: [Shape.Crossed]'s rules,
         * with the masks of its pieces.
         */
        fun combine(size: Int, insides: List<Pair<Piece, TileMask>>): Shape.Settled {
            insides.forEach { (_, inside) ->
                if (inside is TileMask.Partial) require(inside.size == size) { "a ${inside.size}px piece on a ${size}px tile" }
            }
            val over = insides.firstOrNull { it.first.kind == Piece.Kind.GROUND }?.second ?: TileMask.Empty
            val under = insides.firstOrNull { it.first.kind == Piece.Kind.REACH }?.second ?: TileMask.Whole
            return Shape.Settled(over, under)
        }

        private fun words(size: Int) = (size * size + 63) / 64
    }
}

/** What is left of a tile once its [TileCut] is made. */
sealed interface TileMask {
    companion object {
        /** [bits] of a [size]-square tile, [kept] of them set, as the simplest mask that says it. */
        internal fun of(size: Int, bits: LongArray, kept: Int): TileMask = when (kept) {
            0 -> Empty
            size * size -> Whole
            else -> Partial(size, bits)
        }
    }

    /** Nothing is cut: the tile is drawn as it came. */
    data object Whole : TileMask

    /** Everything is cut: the tile is blank and need not be fetched. */
    data object Empty : TileMask

    /** Part is cut. Pixels are row by row from the north-west corner, as a decoded image's. */
    class Partial(val size: Int, internal val bits: LongArray) : TileMask {
        fun keeps(column: Int, row: Int): Boolean {
            val at = row * size + column
            return bits[at ushr 6] and (1L shl (at and 63)) != 0L
        }
    }
}
