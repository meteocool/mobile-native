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

    /** How [shape] leaves a tile: decided from the polygons alone, or crossed by [Piece]s whose pixels need testing. */
    sealed interface Shape {
        /** Nothing ([TileMask.Whole]) or everything ([TileMask.Empty]) is cut. */
        data class Settled(val mask: TileMask) : Shape

        /** The polygons whose edges pass through the tile. */
        data class Crossed(val pieces: List<Piece>) : Shape
    }

    /**
     * One polygon of a cut: network [code]'s exclusive ground when [keep], otherwise its hole in DWD. A piece's mask
     * of a tile ([inside]) is the same whichever cut it belongs to, so it can be kept and shared: DWD's tiles on
     * different steps are holed by different sets of networks, but by the same pieces.
     */
    data class Piece(val code: String, val keep: Boolean) {
        /** Names the piece in a cache key. */
        val key: String get() = (if (keep) "k-" else "h-") + code

        private val polygon: NetworkPolygons.Polygon?
            get() = if (keep) NetworkPolygons.exclusive(code) else NetworkPolygons.dwdHole(code)

        /**
         * Which pixels of tile [z]/[x]/[tmsY], [size] square, have their centre inside the polygon: a pass over every
         * pixel, so not for the main thread.
         */
        fun inside(z: Int, x: Int, tmsY: Int, size: Int): TileMask {
            val polygon = polygon ?: return TileMask.Empty
            val tile = NetworkCoverage.tile(z, x, tmsY)
            val edges = Edges(polygon, tile)
            val bits = LongArray(words(size))
            val pixel = (tile.maxX - tile.minX) / size
            val row = BooleanArray(size)
            var inside = 0
            for (r in 0 until size) {
                edges.fillRow(tile.maxY - (r + 0.5) * pixel, tile.minX, pixel, row)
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
     * not its pixels. A tile outside [keep]'s polygon, or inside one of the [holes], is [TileMask.Empty] and need
     * not be fetched; one no polygon edge crosses and nothing cuts away is [TileMask.Whole].
     */
    fun shape(z: Int, x: Int, tmsY: Int): Shape {
        val tile = NetworkCoverage.tile(z, x, tmsY)
        val pieces = ArrayList<Piece>(1)
        // A network core doesn't know has no polygon and is drawn whole, as before.
        NetworkPolygons.exclusive(keep)?.let { polygon ->
            when (polygon.cover(tile)) {
                NetworkPolygons.Cover.OUTSIDE -> return Shape.Settled(TileMask.Empty)
                NetworkPolygons.Cover.CROSSES -> pieces += Piece(keep!!, keep = true)
                NetworkPolygons.Cover.INSIDE -> Unit
            }
        }
        holes.forEach { code ->
            val polygon = NetworkPolygons.dwdHole(code) ?: return@forEach
            when (polygon.cover(tile)) {
                NetworkPolygons.Cover.INSIDE -> return Shape.Settled(TileMask.Empty)
                NetworkPolygons.Cover.CROSSES -> pieces += Piece(code, keep = false)
                NetworkPolygons.Cover.OUTSIDE -> Unit
            }
        }
        return if (pieces.isEmpty()) Shape.Settled(TileMask.Whole) else Shape.Crossed(pieces)
    }

    /** What is left of tile [z]/[x]/[tmsY] (TMS rows), [size] pixels square, once cut: [shape], then its pieces' pixels. */
    fun mask(z: Int, x: Int, tmsY: Int, size: Int): TileMask = when (val shape = shape(z, x, tmsY)) {
        is Shape.Settled -> shape.mask
        is Shape.Crossed -> combine(size, shape.pieces.map { it to it.inside(z, x, tmsY, size) })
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

        /**
         * The mask a cut leaves of a [size]-square tile, from each crossing piece's [Piece.inside]: a pixel is kept
         * when it is inside every kept polygon and in no hole.
         */
        fun combine(size: Int, insides: List<Pair<Piece, TileMask>>): TileMask {
            val bits = LongArray(words(size)) { -1L }
            val spare = bits.size * 64 - size * size
            if (spare > 0) bits[bits.size - 1] = -1L ushr spare
            insides.forEach { (piece, inside) ->
                when (inside) {
                    TileMask.Whole -> if (!piece.keep) return TileMask.Empty
                    TileMask.Empty -> if (piece.keep) return TileMask.Empty
                    is TileMask.Partial -> {
                        require(inside.size == size) { "a ${inside.size}px piece on a ${size}px tile" }
                        for (i in bits.indices) bits[i] = bits[i] and (if (piece.keep) inside.bits[i] else inside.bits[i].inv())
                    }
                }
            }
            return TileMask.of(size, bits, bits.sumOf { it.countOneBits() })
        }

        private fun words(size: Int) = (size * size + 63) / 64

        /** DWD's cut on a step where networks [codes] have a frame: only those that reach DWD's ground cut it. */
        fun holes(codes: Collection<String>): TileCut =
            TileCut(holes = codes.filter { NetworkPolygons.dwdHole(it) != null }.distinct().sorted())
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

        /** Makes the cut pixels of a [size]-square image transparent. */
        fun apply(pixels: IntArray) {
            require(pixels.size == size * size) { "a ${size}px mask on ${pixels.size} pixels" }
            for (at in pixels.indices) if (bits[at ushr 6] and (1L shl (at and 63)) == 0L) pixels[at] = 0
        }
    }
}
