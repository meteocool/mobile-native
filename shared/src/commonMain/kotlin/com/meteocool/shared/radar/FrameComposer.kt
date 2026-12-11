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
     * left out. An ancestor's quadrant is enlarged by repeating its pixels. Each part is cut at the composed tile's
     * zoom, with [mask] giving a piece's pixels (`piece, address, size`, normally from a cache). The parts are laid
     * in order, and a later part replaces the pixels where it has a value: no two parts keep the same pixel
     * (`OverlapAuditTest`), so this is what drawing them over each other shows.
     *
     * Sizes: the composed tile is as large as the largest part that arrived. A smaller part whose size divides it
     * (a 256 px network tile next to DWD's 512 px) is enlarged by repeating its pixels first, as the map would draw
     * it. A part that can't be brought to that size, or an ancestor too small to enlarge, is left out and counted in
     * [Composed.skipped]: this never throws for what a server sends, so the caller can treat the tile as partial.
     *
     * DWD is drawn uncut on a network's ground outside that network's hole, where the network is laid too. The
     * servers send DWD's tile as 0 there, so a later part never hides a DWD value, and the composite shows what the
     * old blend of a translucent network over DWD showed. Checked once on real `hx` tiles (step 1796999700, z7 over
     * central Europe, nine networks): of about 1.5 million pixels where both DWD and a network are laid, DWD had a
     * value on none. Outside those pixels DWD often has a value where a network has one too, but there only one of
     * them is laid.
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
            val kept = when (val shape = part.shape) {
                is TileCut.Shape.Settled -> shape.mask
                is TileCut.Shape.Crossed -> TileCut.combine(size, shape.pieces.map { it to mask(it, recipe.at, size) })
            }
            val bits = when (kept) {
                TileMask.Empty -> return@forEachIndexed
                TileMask.Whole -> null
                is TileMask.Partial -> kept.bits
            }
            if (shift == 0) lay(tile.values, bits, out) else layEnlarged(tile.values, size, shift, recipe.at, part.from, bits, out)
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

    private fun lay(values: ByteArray, bits: LongArray?, out: ByteArray) {
        if (bits == null) {
            for (at in values.indices) {
                val v = values[at]
                if (v.toInt() != 0) out[at] = v
            }
        } else {
            for (at in values.indices) {
                val v = values[at]
                if (v.toInt() != 0 && bits[at ushr 6] and (1L shl (at and 63)) != 0L) out[at] = v
            }
        }
    }

    /**
     * Lays the quadrant of ancestor [from] that covers [at], enlarged by 2^[shift]: each source pixel becomes a
     * square of 2^[shift] pixels, as MapLibre's nearest-neighbour overzoom does.
     */
    private fun layEnlarged(
        values: ByteArray, size: Int, shift: Int, at: TileAddress, from: TileAddress, bits: LongArray?, out: ByteArray,
    ) {
        val scale = 1 shl shift
        val span = size / scale
        val column = (at.x - (from.x shl shift)) * span
        // TMS rows count from the south, pixel rows from the north.
        val row = (scale - 1 - (at.tmsY - (from.tmsY shl shift))) * span
        for (r in 0 until size) {
            val source = (row + (r shr shift)) * size + column
            val target = r * size
            for (c in 0 until size) {
                val v = values[source + (c shr shift)]
                if (v.toInt() == 0) continue
                val o = target + c
                if (bits == null || bits[o ushr 6] and (1L shl (o and 63)) != 0L) out[o] = v
            }
        }
    }
}
