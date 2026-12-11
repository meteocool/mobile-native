package com.meteocool.shared.radar

/**
 * A radar tile as values: one byte per pixel, row by row from the top, [size] pixels square. A byte is what the
 * server's value tiles store (for reflectivity, [RadarLut.dbzOf]); [RadarLut] turns it into a colour.
 *
 * 0 means "nothing here". Every palette paints 0 (and 255) transparent, so a pixel the source PNG leaves transparent
 * and a pixel a cut takes away are both stored as 0, and painting the values gives the same picture as painting the
 * decoded tile and clearing those pixels. That is why a value tile needs no transparency of its own.
 */
class ValueTile(val size: Int, val values: ByteArray) {
    init {
        require(size > 0 && values.size == size * size) { "a ${size}px tile with ${values.size} values" }
    }

    /** Clears, to 0, every pixel [mask] takes away; [mask] must be for a tile of this [size]. */
    fun cut(mask: TileMask) {
        when (mask) {
            TileMask.Whole -> Unit
            TileMask.Empty -> values.fill(0)
            is TileMask.Partial -> {
                require(mask.size == size) { "a ${mask.size}px mask on a ${size}px tile" }
                val bits = mask.bits
                for (at in values.indices) if (bits[at ushr 6] and (1L shl (at and 63)) == 0L) values[at] = 0
            }
        }
    }
}
