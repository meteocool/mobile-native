package com.meteocool.shared

import java.util.zip.Inflater
import kotlin.test.assertEquals

/** A reference PNG decoder for the radar tests, independent of the code under test. */
internal object ReferencePng {
    /** Fully transparent colours compare equal whatever their RGB. */
    fun visible(argb: Int) = if (argb ushr 24 == 0) 0 else argb

    /** A minimal decoder for 8-bit gray and 8-bit indexed PNGs, to ARGB like the platform decoders. */
    fun decode(png: ByteArray): IntArray {
        var width = 0
        var height = 0
        var colourType = 0
        var plte = ByteArray(0)
        var trns = ByteArray(0)
        val idat = java.io.ByteArrayOutputStream()
        var at = 8
        while (at < png.size) {
            val length = readInt(png, at)
            val type = String(png, at + 4, 4, Charsets.ISO_8859_1)
            val data = png.copyOfRange(at + 8, at + 8 + length)
            when (type) {
                "IHDR" -> {
                    width = readInt(data, 0)
                    height = readInt(data, 4)
                    assertEquals(8, data[8].toInt(), "bit depth")
                    colourType = data[9].toInt()
                    assertEquals(0, data[12].toInt(), "interlace method: the tiles are not interlaced")
                }
                "PLTE" -> plte = data
                "tRNS" -> trns = data
                "IDAT" -> idat.write(data)
            }
            at += 12 + length
        }
        val raw = ByteArray((width + 1) * height)
        Inflater().run { setInput(idat.toByteArray()); inflate(raw); end() }
        val rows = unfilter(raw, width, height)
        return IntArray(width * height) { i ->
            val v = rows[i].toInt() and 0xFF
            when (colourType) {
                0 -> (0xFF shl 24) or (v * 0x010101)
                3 -> {
                    val alpha = if (v < trns.size) trns[v].toInt() and 0xFF else 0xFF
                    (alpha shl 24) or ((plte[v * 3].toInt() and 0xFF) shl 16) or
                        ((plte[v * 3 + 1].toInt() and 0xFF) shl 8) or (plte[v * 3 + 2].toInt() and 0xFF)
                }
                else -> error("colour type $colourType")
            }
        }
    }

    private fun unfilter(raw: ByteArray, width: Int, height: Int): ByteArray {
        val out = ByteArray(width * height)
        for (y in 0 until height) {
            val filter = raw[y * (width + 1)].toInt()
            for (x in 0 until width) {
                val cur = raw[y * (width + 1) + 1 + x].toInt() and 0xFF
                val a = if (x > 0) out[y * width + x - 1].toInt() and 0xFF else 0
                val b = if (y > 0) out[(y - 1) * width + x].toInt() and 0xFF else 0
                val c = if (x > 0 && y > 0) out[(y - 1) * width + x - 1].toInt() and 0xFF else 0
                val v = when (filter) {
                    0 -> cur
                    1 -> cur + a
                    2 -> cur + b
                    3 -> cur + (a + b) / 2
                    4 -> cur + paeth(a, b, c)
                    else -> error("filter $filter")
                }
                out[y * width + x] = v.toByte()
            }
        }
        return out
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = kotlin.math.abs(p - a)
        val pb = kotlin.math.abs(p - b)
        val pc = kotlin.math.abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
    }

    private fun readInt(b: ByteArray, at: Int) =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)
}
