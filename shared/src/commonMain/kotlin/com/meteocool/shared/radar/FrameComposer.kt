package com.meteocool.shared.radar

/**
 * Makes one composed tile from its parts' value tiles: pure value bytes in, value bytes out. Painting and writing
 * the PNG are the caller's ([ValuePng.write]), and so is the pass-through case ([TileRecipe.passThrough]), which
 * needs no decoding at all.
 */
object FrameComposer {
    /** The size of a tile when none of its parts arrived. */
    const val TILE_SIZE = 512

    /** A composed tile, and how many of the parts that arrived had to be left out of it ([composeAll]). */
    class Composed(val tile: ValueTile, val skipped: Int)

    /**
     * Composes [recipe] from [tiles], one per part in the same order; null for a part that didn't arrive, which is
     * left out (DWD, laid whole, then shows there). An ancestor's quadrant is enlarged by repeating its pixels. Each
     * part is shaped at the composed tile's zoom, with [mask] giving a piece's pixels (`piece, address, size`,
     * normally from a cache).
     *
     * The parts are laid in order, each by its [TileCut.Shape.Settled]: a pixel in `over` replaces what is below
     * where the part has a value, a pixel only in `under` is set only where nothing below has one. So DWD (laid
     * whole, first) shows wherever it has a value, a network shows over it on its own ground, and fills in
     * where DWD has nothing within the band past its ground ([TileCut.BAND_METRES]). Where two networks'
     * bands meet over ground DWD leaves empty, the one laid first fills it. Values 0 ("nothing") and 255 ("no
     * data") are never laid: every palette paints both transparent, and a 255 must not hide a value below.
     *
     * Sizes: the composed tile is as large as the largest part that arrived. A smaller part whose size divides it
     * (a 256 px network tile next to DWD's 512 px) is enlarged by repeating its pixels first, as the map would draw
     * it. A part that can't be brought to that size, or an ancestor too small to enlarge, is left out and counted in
     * [Composed.skipped]: this never throws for what a server sends, so the caller can treat the tile as partial.
     */
    fun composeAll(recipe: TileRecipe, tiles: List<ValueTile?>, mask: (TileCut.Piece, TileAddress, Int) -> TileMask): Composed {
        require(tiles.size == recipe.parts.size) { "${tiles.size} tiles for ${recipe.parts.size} parts" }
        val size = tiles.maxOfOrNull { it?.size ?: 0 }?.takeIf { it > 0 } ?: TILE_SIZE
        val out = ByteArray(size * size)
        var skipped = 0
        recipe.parts.forEachIndexed { i, part ->
            val arrived = tiles[i] ?: return@forEachIndexed
            val shift = recipe.at.z - part.from.z
            val tile = sized(arrived, size)
            if (tile == null || shift < 0 || shift >= 31 || size % (1 shl shift) != 0) {
                skipped++
                return@forEachIndexed
            }
            val settled = when (val shape = part.shape) {
                is TileCut.Shape.Settled -> shape
                is TileCut.Shape.Crossed -> TileCut.combine(size, shape.pieces.map { it to mask(it, recipe.at, size) })
            }
            if (settled.over == TileMask.Empty && settled.under == TileMask.Empty) return@forEachIndexed
            val laying = Laying(settled)
            if (shift == 0) lay(tile.values, laying, out) else layEnlarged(tile.values, size, shift, recipe.at, part.from, laying, out)
        }
        return Composed(ValueTile(size, out), skipped)
    }

    /** [composeAll]'s tile, for a caller that doesn't need to know whether a part was left out. */
    fun compose(recipe: TileRecipe, tiles: List<ValueTile?>, mask: (TileCut.Piece, TileAddress, Int) -> TileMask): ValueTile =
        composeAll(recipe, tiles, mask).tile

    /** [tile] at [size], enlarged by repeating its pixels; null when its size doesn't divide [size]. */
    private fun sized(tile: ValueTile, size: Int): ValueTile? {
        if (tile.size == size) return tile
        if (size % tile.size != 0) return null
        val scale = size / tile.size
        val values = tile.values
        val out = ByteArray(size * size)
        for (r in 0 until size) {
            val source = (r / scale) * tile.size
            val target = r * size
            for (c in 0 until size) out[target + c] = values[source + c / scale]
        }
        return ValueTile(size, out)
    }

    /** "No data": like 0, painted transparent by every palette, and never laid. */
    private const val NO_DATA: Byte = -1

    /** A part's two masks, as the bits [put] tests. */
    private class Laying(shape: TileCut.Shape.Settled) {
        private val overAll = shape.over == TileMask.Whole
        private val overBits = (shape.over as? TileMask.Partial)?.bits
        private val underAll = shape.under == TileMask.Whole
        private val underBits = (shape.under as? TileMask.Partial)?.bits

        /** Lays [v] at pixel [at] of [out]: over what is there if the part's over mask has the pixel, else onto nothing. */
        fun put(out: ByteArray, at: Int, v: Byte) {
            if (v == 0.toByte() || v == NO_DATA) return
            if (overAll || has(overBits, at)) {
                out[at] = v
            } else if (out[at] == 0.toByte() && (underAll || has(underBits, at))) {
                out[at] = v
            }
        }

        private fun has(bits: LongArray?, at: Int) = bits != null && bits[at ushr 6] and (1L shl (at and 63)) != 0L
    }

    private fun lay(values: ByteArray, laying: Laying, out: ByteArray) {
        for (at in values.indices) laying.put(out, at, values[at])
    }

    /**
     * Lays the quadrant of ancestor [from] that covers [at], enlarged by 2^[shift]: each source pixel becomes a
     * square of 2^[shift] pixels, as MapLibre's nearest-neighbour overzoom does.
     */
    private fun layEnlarged(
        values: ByteArray, size: Int, shift: Int, at: TileAddress, from: TileAddress, laying: Laying, out: ByteArray,
    ) {
        val scale = 1 shl shift
        val span = size / scale
        val column = (at.x - (from.x shl shift)) * span
        // TMS rows count from the south, pixel rows from the north.
        val row = (scale - 1 - (at.tmsY - (from.tmsY shl shift))) * span
        for (r in 0 until size) {
            val source = (row + (r shr shift)) * size + column
            val target = r * size
            for (c in 0 until size) laying.put(out, target + c, values[source + (c shr shift)])
        }
    }
}
