package com.meteocool.shared.radar

/**
 * Reads a composed tile back as its colours: an indexed PNG (colour type 3, depth 1-8, not interlaced), as both
 * [RadarPng.colour] and [ValuePng.write] make them. [ValuePng.read] can't do this: it reads a palette's red as the
 * value, not the colour.
 */
object IndexedPng {
    /** A square or oblong picture of [width] x [height] palette [indices], row by row, and its [palette] as ARGB. */
    class Image(val width: Int, val height: Int, val indices: ByteArray, val palette: IntArray)

    fun read(png: ByteArray): Image? = read(png, PlatformZlib)

    internal fun read(png: ByteArray, zlib: Zlib): Image? {
        val chunks = Png.chunks(png) ?: return null
        val header = chunks.firstOrNull()?.takeIf { it.type == "IHDR" && it.length == 13 } ?: return null
        val at = header.start
        val width = Png.int(png, at)
        val height = Png.int(png, at + 4)
        val depth = png[at + 8].toInt() and 0xFF
        val colourType = png[at + 9].toInt() and 0xFF
        val methods = png[at + 10].toInt() or png[at + 11].toInt() or png[at + 12].toInt()
        if (colourType != Png.INDEXED || width !in 1..MAX_SIZE || height !in 1..MAX_SIZE) return null
        if (depth !in DEPTHS || methods != 0) return null
        val plte = chunks.firstOrNull { it.type == "PLTE" }?.takeIf { it.length % 3 == 0 && it.length in 3..768 } ?: return null
        val trns = chunks.firstOrNull { it.type == "tRNS" }
        val palette = IntArray(plte.length / 3) { i ->
            val p = plte.start + 3 * i
            val alpha = if (trns != null && i < trns.length) png[trns.start + i].toInt() and 0xFF else 0xFF
            (alpha shl 24) or ((png[p].toInt() and 0xFF) shl 16) or ((png[p + 1].toInt() and 0xFF) shl 8) or
                (png[p + 2].toInt() and 0xFF)
        }

        val rowBytes = (width * depth + 7) / 8
        val rows = zlib.inflate(Png.idat(png, chunks), (rowBytes + 1) * height) ?: return null
        if (!Png.unfilter(rows, rowBytes, height)) return null

        val indices = ByteArray(width * height)
        val perByte = 8 / depth
        val mask = (1 shl depth) - 1
        for (row in 0 until height) {
            val line = row * (rowBytes + 1) + 1
            val out = row * width
            for (column in 0 until width) {
                val sample = if (depth == 8) {
                    rows[line + column].toInt() and 0xFF
                } else {
                    val byte = rows[line + column / perByte].toInt() and 0xFF
                    (byte ushr (8 - depth * (column % perByte + 1))) and mask
                }
                if (sample >= palette.size) return null
                indices[out + column] = sample.toByte()
            }
        }
        return Image(width, height, indices, palette)
    }

    private val DEPTHS = setOf(1, 2, 4, 8)
    private const val MAX_SIZE = 4096
}
