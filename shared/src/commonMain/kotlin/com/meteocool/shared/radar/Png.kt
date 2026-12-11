package com.meteocool.shared.radar

import kotlin.math.abs

/** The parts of the PNG format that [RadarPng] and [ValuePng] share: chunks, filters, the writer. */
internal object Png {
    val SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

    const val GRAY = 0
    const val INDEXED = 3

    class Chunk(val type: String, val start: Int, val length: Int)

    /** The chunks of [png] up to IEND; null when it is no PNG or a chunk runs past its end. */
    fun chunks(png: ByteArray): List<Chunk>? {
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

    /** The IDAT chunks of [png] joined: the zlib stream of its rows. */
    fun idat(png: ByteArray, chunks: List<Chunk>): ByteArray {
        val idat = chunks.filter { it.type == "IDAT" }
        val compressed = ByteArray(idat.sumOf { it.length })
        var at = 0
        for (chunk in idat) {
            png.copyInto(compressed, at, chunk.start, chunk.start + chunk.length)
            at += chunk.length
        }
        return compressed
    }

    fun int(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)

    /**
     * Undoes the PNG filters in place for rows of [rowBytes] bytes, each after its filter byte, with pixels of at
     * most one byte (as every sub-byte depth is: the filters then work on whole bytes). False for a bad filter type.
     */
    fun unfilter(rows: ByteArray, rowBytes: Int, height: Int): Boolean {
        val stride = rowBytes + 1
        for (row in 0 until height) {
            val line = row * stride
            val above = line - stride
            for (i in 1..rowBytes) {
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
     * absolute differences: the usual heuristic, and cheap, since a radar tile is mostly runs of one value.
     */
    fun filter(rows: ByteArray, width: Int, height: Int) {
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
                none += abs(value)
                sub += abs((value - left).toByte().toInt())
                up += abs((value - upper).toByte().toInt())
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
        val pa = abs(p - a)
        val pb = abs(p - b)
        val pc = abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
    }

    class Writer {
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
