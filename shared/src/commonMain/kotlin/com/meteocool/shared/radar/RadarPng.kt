package com.meteocool.shared.radar

/**
 * Colours a radar value tile by rewriting its palette instead of its pixels.
 *
 * A value tile is a grayscale PNG (or an indexed one with a gray palette), so it has
 * at most 256 distinct pixel values. Colouring it is the same as giving each of those
 * values its [RadarLut] colour: the tile becomes an indexed PNG whose PLTE and tRNS
 * hold the colours, and its compressed pixel data (IDAT) is copied as it is. That
 * skips the decode, the per-pixel loop and the PNG encode, and the tile stays as
 * small as it came, where a re-encoded RGBA tile is about three times bigger.
 *
 * Each pixel ends up the same 0xAARRGGBB as [RadarLut.paint] gives it after a decode.
 * A tile that must be cut goes through [ValuePng] instead.
 */
object RadarPng {
    private const val GRAY = Png.GRAY
    private const val INDEXED = Png.INDEXED

    /**
     * The tile coloured with [lut], or null when it is not a value tile this can colour
     * without decoding it (colour, alpha, 16-bit or malformed). The caller then decodes it.
     */
    fun colour(png: ByteArray, lut: IntArray): ByteArray? {
        val chunks = Png.chunks(png) ?: return null
        val header = header(png, chunks) ?: return null
        val coloured = colouredPalette(png, chunks, header, lut) ?: return null
        val out = start(png, header, coloured)
        chunks.filter { it.type == "IDAT" }.forEach { out.chunk("IDAT", png.copyOfRange(it.start, it.start + it.length)) }
        out.chunk("IEND", ByteArray(0))
        return out.bytes()
    }

    private fun header(png: ByteArray, chunks: List<Png.Chunk>): Png.Chunk? {
        val header = chunks.firstOrNull()?.takeIf { it.type == "IHDR" && it.length == 13 } ?: return null
        val depth = png[header.start + 8].toInt() and 0xFF
        return header.takeIf { depth in setOf(1, 2, 4, 8) }
    }

    /** Each palette entry of a value tile, coloured with [lut]; null for a tile that has no palette to rewrite. */
    private fun colouredPalette(png: ByteArray, chunks: List<Png.Chunk>, header: Png.Chunk, lut: IntArray): IntArray? {
        val depth = png[header.start + 8].toInt() and 0xFF
        val colourType = png[header.start + 9].toInt() and 0xFF
        // The source colour of each palette entry, as 0xAARRGGBB with the value in red.
        val source: IntArray = when (colourType) {
            GRAY -> {
                val count = 1 shl depth
                val transparent = chunks.firstOrNull { it.type == "tRNS" }
                    ?.takeIf { it.length == 2 }
                    ?.let { ((png[it.start].toInt() and 0xFF) shl 8) or (png[it.start + 1].toInt() and 0xFF) }
                IntArray(count) { k ->
                    val gray = k * 255 / (count - 1)
                    val alpha = if (k == transparent) 0 else 255
                    (alpha shl 24) or (gray shl 16) or (gray shl 8) or gray
                }
            }
            INDEXED -> {
                val plte = chunks.firstOrNull { it.type == "PLTE" } ?: return null
                if (plte.length % 3 != 0 || plte.length / 3 > (1 shl depth)) return null
                val alphas = chunks.firstOrNull { it.type == "tRNS" }
                IntArray(plte.length / 3) { k ->
                    val o = plte.start + k * 3
                    val alpha = if (alphas != null && k < alphas.length) png[alphas.start + k].toInt() and 0xFF else 255
                    (alpha shl 24) or ((png[o].toInt() and 0xFF) shl 16) or
                        ((png[o + 1].toInt() and 0xFF) shl 8) or (png[o + 2].toInt() and 0xFF)
                }
            }
            else -> return null
        }
        return IntArray(source.size) { RadarLut.paintPixel(source[it], lut) }
    }

    /** A PNG writer holding the signature, an indexed copy of [header], and [coloured] as PLTE and tRNS. */
    private fun start(png: ByteArray, header: Png.Chunk, coloured: IntArray): Png.Writer {
        val out = Png.Writer()
        out.raw(Png.SIGNATURE)
        out.chunk("IHDR", png.copyOfRange(header.start, header.start + 13).also { it[9] = INDEXED.toByte() })
        out.chunk("PLTE", ByteArray(coloured.size * 3).also { plte ->
            coloured.forEachIndexed { k, c ->
                plte[k * 3] = (c shr 16).toByte()
                plte[k * 3 + 1] = (c shr 8).toByte()
                plte[k * 3 + 2] = c.toByte()
            }
        })
        // tRNS may stop before the last entries; those are opaque.
        val lastTranslucent = coloured.indexOfLast { (it ushr 24) != 255 }
        if (lastTranslucent >= 0) {
            out.chunk("tRNS", ByteArray(lastTranslucent + 1) { (coloured[it] ushr 24).toByte() })
        }
        return out
    }
}
