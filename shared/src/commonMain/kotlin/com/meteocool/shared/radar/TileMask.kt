package com.meteocool.shared.radar

/**
 * How a radar tile is cut before it is drawn, as core cuts it (`layers/tileMask.ts`): a network's tile is kept to
 * its exclusive ground ([keep], [NetworkPolygons.exclusive]); DWD's tile has the holes of the networks with a frame
 * on its step erased ([holes], [NetworkPolygons.dwdHole]). So exactly one radar colours any pixel.
 */
data class TileCut(val keep: String? = null, val holes: List<String> = emptyList()) {
    /** The cut as a URL parameter value ([parse] reads it back); null when it cuts nothing. */
    val param: String?
        get() = when {
            keep != null -> "k-$keep"
            holes.isNotEmpty() -> "h-" + holes.joinToString(".")
            else -> null
        }

    private val keepPolygon: NetworkPolygons.Polygon? get() = NetworkPolygons.exclusive(keep)
    private val erasePolygons: List<NetworkPolygons.Polygon> get() = holes.mapNotNull { NetworkPolygons.dwdHole(it) }

    /**
     * What is left of tile [z]/[x]/[tmsY] (TMS rows), [size] pixels square, once cut. Tiles that meet no polygon's
     * box cost nothing; a tile outside [keep]'s polygon altogether is [TileMask.Empty], so it need not be fetched.
     */
    fun mask(z: Int, x: Int, tmsY: Int, size: Int): TileMask {
        val tile = NetworkCoverage.tile(z, x, tmsY)
        val keepPolygon = if (keep == null) null else keepPolygon ?: return TileMask.Whole
        if (keepPolygon != null && !keepPolygon.box.overlaps(tile)) return TileMask.Empty
        val erase = erasePolygons.filter { it.box.overlaps(tile) }
        if (keepPolygon == null && erase.isEmpty()) return TileMask.Whole

        val keepEdges = keepPolygon?.let { Edges(it, tile) }
        val eraseEdges = erase.map { Edges(it, tile) }
        val bits = LongArray((size * size + 63) / 64)
        val pixel = (tile.maxX - tile.minX) / size
        val row = BooleanArray(size)
        val erased = BooleanArray(size)
        var kept = 0
        for (r in 0 until size) {
            val y = tile.maxY - (r + 0.5) * pixel
            if (keepEdges == null) row.fill(true) else keepEdges.fillRow(y, tile.minX, pixel, row)
            eraseEdges.forEach { edges ->
                edges.fillRow(y, tile.minX, pixel, erased)
                for (c in 0 until size) if (erased[c]) row[c] = false
            }
            for (c in 0 until size) if (row[c]) {
                val at = r * size + c
                bits[at ushr 6] = bits[at ushr 6] or (1L shl (at and 63))
                kept++
            }
        }
        return when (kept) {
            0 -> TileMask.Empty
            size * size -> TileMask.Whole
            else -> TileMask.Partial(size, bits)
        }
    }

    /** A polygon's edges that cross the tile's rows, for filling one row of pixels at a time by the nonzero rule. */
    private class Edges(polygon: NetworkPolygons.Polygon, tile: NetworkCoverage.Box) {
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
                    if (ya == yb || maxOf(ya, yb) < tile.minY || minOf(ya, yb) > tile.maxY) continue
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
                if ((y1[e] <= y) == (y2[e] <= y)) continue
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
    }

    companion object {
        /** The cut a [param] describes; null for none or one this doesn't read. */
        fun parse(param: String?): TileCut? = when {
            param == null -> null
            param.startsWith("k-") -> TileCut(keep = param.removePrefix("k-"))
            param.startsWith("h-") -> TileCut(holes = param.removePrefix("h-").split('.').filter { it.isNotEmpty() })
            else -> null
        }

        /** DWD's cut on a step where networks [codes] have a frame: only those that reach DWD's ground cut it. */
        fun holes(codes: Collection<String>): TileCut =
            TileCut(holes = codes.filter { NetworkPolygons.dwdHole(it) != null }.distinct().sorted())
    }
}

/** What is left of a tile once its [TileCut] is made. */
sealed interface TileMask {
    /** Nothing is cut: the tile is drawn as it came. */
    data object Whole : TileMask

    /** Everything is cut: the tile is blank and need not be fetched. */
    data object Empty : TileMask

    /** Part is cut. Pixels are row by row from the north-west corner, as a decoded image's. */
    class Partial(val size: Int, private val bits: LongArray) : TileMask {
        fun keeps(column: Int, row: Int): Boolean {
            val at = row * size + column
            return bits[at ushr 6] and (1L shl (at and 63)) != 0L
        }

        /** Makes the cut pixels of a [size]-square image transparent. */
        fun apply(pixels: IntArray) {
            require(pixels.size == size * size) { "a ${size}px mask on ${pixels.size} pixels" }
            for (at in pixels.indices) if (bits[at ushr 6] and (1L shl (at and 63)) == 0L) pixels[at] = 0
        }
    }
}
