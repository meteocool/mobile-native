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
        val header = header(png, chunks) ?: return null
        val coloured = colouredPalette(png, chunks, header, lut) ?: return null
        val out = start(png, header, coloured)
        chunks.filter { it.type == "IDAT" }.forEach { out.chunk("IDAT", png.copyOfRange(it.start, it.start + it.length)) }
        out.chunk("IEND", ByteArray(0))
        return out.bytes()
    }

    /**
     * The tile coloured with [lut] and cut to [mask]: each pixel the mask clears is transparent, the rest the
     * same 0xAARRGGBB as [colour] gives it. So it equals a decode, [TileMask.Partial.apply] and [RadarLut.paint].
     *
     * The pixels are inflated as the one-byte palette indices they are, never decoded to colours: the cut ones
     * are pointed at a transparent entry, and the indices deflated again ([DEFLATE_LEVEL], fast). Null when the
     * tile is not an 8-bit, non-interlaced value tile of the mask's size, or its palette has no room for a
     * transparent entry; the caller then decodes it.
     */
    fun cut(png: ByteArray, lut: IntArray, mask: TileMask.Partial): ByteArray? {
        val chunks = chunks(png) ?: return null
        val header = header(png, chunks) ?: return null
        val width = int(png, header.start)
        val height = int(png, header.start + 4)
        val depth = png[header.start + 8].toInt() and 0xFF
        val interlace = png[header.start + 12].toInt() and 0xFF
        if (depth != 8 || interlace != 0 || width != mask.size || height != mask.size) return null
        var coloured = colouredPalette(png, chunks, header, lut) ?: return null

        // The entry cut pixels point at: one that is coloured transparent, or a new one at the end.
        var clear = coloured.indexOfFirst { it == 0 }
        if (clear < 0) {
            if (coloured.size == 256) return null
            clear = coloured.size
            coloured = coloured.copyOf(coloured.size + 1)
        }

        val idat = chunks.filter { it.type == "IDAT" }
        val compressed = ByteArray(idat.sumOf { it.length })
        var at = 0
        for (chunk in idat) {
            png.copyInto(compressed, at, chunk.start, chunk.start + chunk.length)
            at += chunk.length
        }
        val stride = width + 1
        val rows = Zlib.inflate(compressed, stride * height) ?: return null
        if (!unfilter(rows, width, height)) return null

        val bits = mask.bits
        val index = clear.toByte()
        for (row in 0 until height) {
            val line = row * stride + 1
            for (column in 0 until width) {
                val pixel = row * width + column
                if (bits[pixel ushr 6] and (1L shl (pixel and 63)) == 0L) rows[line + column] = index
            }
        }
        filter(rows, width, height)

        val out = start(png, header, coloured)
        out.chunk("IDAT", Zlib.deflate(rows, DEFLATE_LEVEL))
        out.chunk("IEND", ByteArray(0))
        return out.bytes()
    }

    /** The width of [png] when it is a square PNG, as a mask for it must be; null otherwise. */
    fun squareSize(png: ByteArray): Int? {
        if (png.size < 24 || !png.copyOfRange(0, SIGNATURE.size).contentEquals(SIGNATURE)) return null
        val width = int(png, 16)
        return width.takeIf { it > 0 && it == int(png, 20) }
    }

    /**
     * zlib's fastest level. A cut tile's indices are mostly long runs, which it packs nearly as small as the
     * default level does, in about a third of the time.
     */
    private const val DEFLATE_LEVEL = 1

    private fun header(png: ByteArray, chunks: List<Chunk>): Chunk? {
        val header = chunks.firstOrNull()?.takeIf { it.type == "IHDR" && it.length == 13 } ?: return null
        val depth = png[header.start + 8].toInt() and 0xFF
        return header.takeIf { depth in setOf(1, 2, 4, 8) }
    }

    /** Each palette entry of a value tile, coloured with [lut]; null for a tile that has no palette to rewrite. */
    private fun colouredPalette(png: ByteArray, chunks: List<Chunk>, header: Chunk, lut: IntArray): IntArray? {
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
    private fun start(png: ByteArray, header: Chunk, coloured: IntArray): PngWriter {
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
        return out
    }

    /** Undoes the PNG filters of one-byte pixels in place, leaving each row's filter byte; false for a bad one. */
    private fun unfilter(rows: ByteArray, width: Int, height: Int): Boolean {
        val stride = width + 1
        for (row in 0 until height) {
            val line = row * stride
            val above = line - stride
            for (i in 1..width) {
                val left = if (i > 1) rows[line + i - 1].toInt() and 0xFF else 0
                val up = if (row > 0) rows[above + i].toInt() and 0xFF else 0
                val upLeft = if (row > 0 && i > 1) rows[above + i - 1].toInt() and 0xFF else 0
                val predicted = when (rows[line].toInt()) {
                    0 -> 0
                    1 -> left
                    2 -> up
                    3 -> (left + up) ushr 1
                    4 -> paeth(left, up, upLeft)
                    else -> return false
                }
                rows[line + i] = (rows[line + i] + predicted).toByte()
            }
        }
        return true
    }

    /**
     * Filters each row of one-byte pixels in place with None, Sub or Up, whichever leaves the smallest sum of
     * absolute differences: the usual heuristic, and cheap, since a cut tile is mostly runs of one index.
     */
    private fun filter(rows: ByteArray, width: Int, height: Int) {
        val stride = width + 1
        // Bottom row first, so each row's Up filter still reads the unfiltered row above it.
        for (row in height - 1 downTo 0) {
            val line = row * stride
            val above = line - stride
            var none = 0L
            var sub = 0L
            var up = 0L
            for (i in 1..width) {
                val value = rows[line + i].toInt()
                val left = if (i > 1) rows[line + i - 1].toInt() else 0
                val upper = if (row > 0) rows[above + i].toInt() else 0
                none += kotlin.math.abs(value)
                sub += kotlin.math.abs((value - left).toByte().toInt())
                up += kotlin.math.abs((value - upper).toByte().toInt())
            }
            val type = when {
                none <= sub && none <= up -> 0
                sub <= up -> 1
                else -> 2
            }
            rows[line] = type.toByte()
            when (type) {
                1 -> for (i in width downTo 2) rows[line + i] = (rows[line + i] - rows[line + i - 1]).toByte()
                2 -> if (row > 0) for (i in 1..width) rows[line + i] = (rows[line + i] - rows[above + i]).toByte()
            }
        }
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = kotlin.math.abs(p - a)
        val pb = kotlin.math.abs(p - b)
        val pc = kotlin.math.abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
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
