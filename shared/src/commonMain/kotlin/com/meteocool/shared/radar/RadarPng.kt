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
 */
object RadarPng {
    private val SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

    private const val GRAY = 0
    private const val INDEXED = 3

    /**
     * The tile coloured with [lut], or null when it is not a value tile this can colour
     * without decoding it (colour, alpha, 16-bit or malformed). The caller then decodes it.
     */
    fun colour(png: ByteArray, lut: IntArray): ByteArray? {
        val chunks = chunks(png) ?: return null
        val header = chunks.firstOrNull()?.takeIf { it.type == "IHDR" && it.length == 13 } ?: return null
        val depth = png[header.start + 8].toInt() and 0xFF
        val colourType = png[header.start + 9].toInt() and 0xFF
        if (depth !in setOf(1, 2, 4, 8)) return null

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
        val coloured = IntArray(source.size) { RadarLut.paintPixel(source[it], lut) }

        val out = PngWriter()
        out.raw(SIGNATURE)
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
        chunks.filter { it.type == "IDAT" }.forEach { out.chunk("IDAT", png.copyOfRange(it.start, it.start + it.length)) }
        out.chunk("IEND", ByteArray(0))
        return out.bytes()
    }

    private class Chunk(val type: String, val start: Int, val length: Int)

    private fun chunks(png: ByteArray): List<Chunk>? {
        if (png.size < SIGNATURE.size || !png.copyOfRange(0, SIGNATURE.size).contentEquals(SIGNATURE)) return null
        val chunks = ArrayList<Chunk>()
        var at = SIGNATURE.size
        while (at + 12 <= png.size) {
            val length = int(png, at)
            // Compared without adding to it: a length near Int.MAX_VALUE would overflow the sum.
            if (length < 0 || length > png.size - at - 12) return null
            val type = (0 until 4).map { png[at + 4 + it].toInt().toChar() }.joinToString("")
            chunks += Chunk(type, at + 8, length)
            at += 12 + length
            if (type == "IEND") return chunks
        }
        return null
    }

    private fun int(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)

    private class PngWriter {
        private var buffer = ByteArray(4096)
        private var size = 0

        fun raw(bytes: ByteArray) {
            if (size + bytes.size > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + bytes.size))
            bytes.copyInto(buffer, size)
            size += bytes.size
        }

        fun chunk(type: String, data: ByteArray) {
            val typeBytes = ByteArray(4) { type[it].code.toByte() }
            raw(intBytes(data.size))
            raw(typeBytes)
            raw(data)
            raw(intBytes(Crc32.of(typeBytes, data)))
        }

        fun bytes(): ByteArray = buffer.copyOf(size)

        private fun intBytes(value: Int) =
            byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())
    }
}

/** The CRC-32 that PNG chunks carry (ISO 3309, as zlib computes it). */
internal object Crc32 {
    private val table = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

    fun of(vararg parts: ByteArray): Int {
        var crc = -1
        for (part in parts) for (b in part) crc = table[(crc xor b.toInt()) and 0xFF] xor (crc ushr 8)
        return crc.inv()
    }
}
