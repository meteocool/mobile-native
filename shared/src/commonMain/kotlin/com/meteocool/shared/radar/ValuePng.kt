package com.meteocool.shared.radar

/**
 * Reads the server's value tiles into a [ValueTile] and writes one back as a coloured PNG, in common code: the only
 * platform code on the way is [Zlib].
 *
 * The output is an 8-bit indexed PNG whose index is the value and whose palette is [RadarLut]'s colour of each value,
 * so a pixel comes out the same 0xAARRGGBB as [RadarLut.paint] gives the decoded tile, and as [RadarPng.colour] gives
 * the tile it came from. A cut tile is mostly long runs of one index, which the fastest zlib level ([DEFLATE_LEVEL])
 * packs nearly as small as the default one, in about a third of the time.
 */
object ValuePng {
    /**
     * The values of [png], or null when it is not a value tile: a square gray or indexed PNG of up to 8 bits, not
     * interlaced, whose pixels are each opaque or fully transparent. For an indexed tile the value is its palette
     * entry's red, as [RadarLut.paint] reads it; a fully transparent pixel is 0.
     */
    fun read(png: ByteArray): ValueTile? = read(png, PlatformZlib)

    internal fun read(png: ByteArray, zlib: Zlib): ValueTile? {
        val chunks = Png.chunks(png) ?: return null
        val header = chunks.firstOrNull()?.takeIf { it.type == "IHDR" && it.length == 13 } ?: return null
        val at = header.start
        val width = Png.int(png, at)
        val height = Png.int(png, at + 4)
        val depth = png[at + 8].toInt() and 0xFF
        val colourType = png[at + 9].toInt() and 0xFF
        val methods = png[at + 10].toInt() or png[at + 11].toInt() or png[at + 12].toInt()
        if (width <= 0 || width != height || width > MAX_SIZE || depth !in DEPTHS || methods != 0) return null
        val table = valuesOf(png, chunks, colourType, depth) ?: return null

        val rowBytes = (width * depth + 7) / 8
        val rows = zlib.inflate(Png.idat(png, chunks), (rowBytes + 1) * height) ?: return null
        if (!Png.unfilter(rows, rowBytes, height)) return null

        val values = ByteArray(width * height)
        // An 8-bit tile whose 256 values are its samples (gray with nothing transparent, or indexed with an identity
        // palette) is its values already: each row is copied as it is. A shorter palette takes the loop below, which
        // rejects a sample past its end.
        if (depth == 8 && table.size == 256 && table.indices.all { table[it] == it.toByte() }) {
            for (row in 0 until height) rows.copyInto(values, row * width, row * (rowBytes + 1) + 1, (row + 1) * (rowBytes + 1))
            return ValueTile(width, values)
        }
        val perByte = 8 / depth
        val sampleMask = (1 shl depth) - 1
        for (row in 0 until height) {
            val line = row * (rowBytes + 1) + 1
            val out = row * width
            for (column in 0 until width) {
                val sample = if (depth == 8) {
                    rows[line + column].toInt() and 0xFF
                } else {
                    val byte = rows[line + column / perByte].toInt() and 0xFF
                    (byte shr (8 - depth * (column % perByte + 1))) and sampleMask
                }
                if (sample >= table.size) return null
                values[out + column] = table[sample]
            }
        }
        return ValueTile(width, values)
    }

    /** [tile] as an 8-bit indexed PNG coloured with [lut] (see [ValuePng]). */
    fun write(tile: ValueTile, lut: IntArray): ByteArray = write(tile, lut, PlatformZlib)

    internal fun write(tile: ValueTile, lut: IntArray, zlib: Zlib): ByteArray {
        val size = tile.size
        val values = tile.values
        var highest = 0
        for (v in values) highest = maxOf(highest, v.toInt() and 0xFF)
        // Only the values the tile holds need an entry: the palette stops at the highest.
        val colours = IntArray(highest + 1) { RadarLut.paintPixel(OPAQUE or (it shl 16), lut) }

        val stride = size + 1
        val rows = ByteArray(stride * size)
        for (row in 0 until size) values.copyInto(rows, row * stride + 1, row * size, row * size + size)
        Png.filter(rows, size, size)

        val out = Png.Writer()
        out.raw(Png.SIGNATURE)
        out.chunk("IHDR", ByteArray(13).also { ihdr ->
            for (k in 0 until 4) {
                ihdr[k] = (size ushr (24 - 8 * k)).toByte()
                ihdr[4 + k] = (size ushr (24 - 8 * k)).toByte()
            }
            ihdr[8] = 8
            ihdr[9] = Png.INDEXED.toByte()
        })
        out.chunk("PLTE", ByteArray(colours.size * 3).also { plte ->
            colours.forEachIndexed { k, c ->
                plte[k * 3] = (c shr 16).toByte()
                plte[k * 3 + 1] = (c shr 8).toByte()
                plte[k * 3 + 2] = c.toByte()
            }
        })
        // tRNS may stop before the last entries; those are opaque.
        val lastTranslucent = colours.indexOfLast { (it ushr 24) != 255 }
        if (lastTranslucent >= 0) out.chunk("tRNS", ByteArray(lastTranslucent + 1) { (colours[it] ushr 24).toByte() })
        out.chunk("IDAT", zlib.deflate(rows, DEFLATE_LEVEL))
        out.chunk("IEND", ByteArray(0))
        return out.bytes()
    }

    /** The value of each sample of a gray or indexed tile; null for any other kind, or a translucent pixel. */
    private fun valuesOf(png: ByteArray, chunks: List<Png.Chunk>, colourType: Int, depth: Int): ByteArray? {
        val trns = chunks.firstOrNull { it.type == "tRNS" }
        return when (colourType) {
            Png.GRAY -> {
                val count = 1 shl depth
                val transparent = trns?.takeIf { it.length == 2 }?.let { Png.int(byteArrayOf(0, 0, png[it.start], png[it.start + 1]), 0) }
                ByteArray(count) { k -> if (k == transparent) 0 else (k * 255 / (count - 1)).toByte() }
            }
            Png.INDEXED -> {
                if (depth > 8) return null
                val plte = chunks.firstOrNull { it.type == "PLTE" } ?: return null
                if (plte.length % 3 != 0 || plte.length / 3 > (1 shl depth)) return null
                ByteArray(plte.length / 3) { k ->
                    val alpha = if (trns != null && k < trns.length) png[trns.start + k].toInt() and 0xFF else 255
                    when (alpha) {
                        0 -> 0
                        255 -> png[plte.start + k * 3]
                        else -> return null
                    }
                }
            }
            else -> null
        }
    }

    private const val OPAQUE = 0xFF shl 24
    private const val DEFLATE_LEVEL = 1
    private val DEPTHS = setOf(1, 2, 4, 8)

    /** The largest tile read: far beyond any radar tile (512), and keeps a hostile header from asking for gigabytes. */
    const val MAX_SIZE = 4096
}
