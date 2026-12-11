package com.meteocool.shared.radar

/**
 * Makes one composed tile from its parts' value tiles: pure value bytes in, value bytes out. Painting and writing
 * the PNG are the caller's ([ValuePng.write]), and so is the pass-through case ([TileRecipe.passThrough]), which
 * needs no decoding at all.
 */
object FrameComposer {
    /** The size of a tile when none of its parts arrived. */
    const val TILE_SIZE = 512

    /**
     * Composes [recipe] from [tiles], one per part in the same order; null for a part that didn't arrive, which is
     * left out. An ancestor's quadrant is enlarged by repeating its pixels. Each part is cut at the composed tile's
     * zoom, with [mask] giving a piece's pixels (`piece, address, size`, normally from a cache). The parts are laid
     * in order, and a later part replaces the pixels where it has a value: no two parts keep the same pixel
     * (`OverlapAuditTest`), so this is what drawing them over each other shows.
     *
     * Notes for L1.3:
     * - It throws when the parts' sizes differ (a 256 px network tile next to DWD's 512 px), or when an enlarged
     *   ancestor's size isn't divisible by its scale. The map path needs a size policy (scale to one size, or treat
     *   the tile as failed) before it calls this.
     * - "What drawing them over each other shows" assumes DWD's tile is 0 on a network's ground outside that
     *   network's hole, as the servers send it. DWD isn't cut there, so where both have a value the composed tile
     *   shows the network's alone, while today's layers would blend a translucent network colour over DWD's.
     */
    fun compose(recipe: TileRecipe, tiles: List<ValueTile?>, mask: (TileCut.Piece, TileAddress, Int) -> TileMask): ValueTile {
        require(tiles.size == recipe.parts.size) { "${tiles.size} tiles for ${recipe.parts.size} parts" }
        val size = tiles.firstOrNull { it != null }?.size ?: TILE_SIZE
        val out = ByteArray(size * size)
        recipe.parts.forEachIndexed { i, part ->
            val tile = tiles[i] ?: return@forEachIndexed
            require(tile.size == size) { "a ${tile.size}px part in a ${size}px tile" }
            val kept = when (val shape = part.shape) {
                is TileCut.Shape.Settled -> shape.mask
                is TileCut.Shape.Crossed -> TileCut.combine(size, shape.pieces.map { it to mask(it, recipe.at, size) })
            }
            val bits = when (kept) {
                TileMask.Empty -> return@forEachIndexed
                TileMask.Whole -> null
                is TileMask.Partial -> kept.bits
            }
            val shift = recipe.at.z - part.from.z
            if (shift == 0) lay(tile.values, bits, out) else layEnlarged(tile.values, size, shift, recipe.at, part.from, bits, out)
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
        require(size % scale == 0) { "a ${size}px tile can't be enlarged ${scale}x" }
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
