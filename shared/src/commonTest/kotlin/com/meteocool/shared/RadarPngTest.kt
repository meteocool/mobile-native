package com.meteocool.shared

import com.meteocool.shared.radar.Crc32
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.RadarPng
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RadarPngTest {
    private val lut = RadarLut.forPalette("classic")

    @Test
    fun crcMatchesPng() {
        assertEquals(0xAE426082.toInt(), Crc32.of("IEND".encodeToByteArray()))
    }

    @Test
    fun grayTileGetsThePaletteOfItsValues() {
        val idat = byteArrayOf(1, 2, 3, 4, 5)
        val out = assertNotNull(RadarPng.colour(png(header(depth = 8, colourType = 0), "IDAT" to idat), lut))
        val chunks = parse(out)

        assertEquals(listOf("IHDR", "PLTE", "tRNS", "IDAT", "IEND"), chunks.map { it.first })
        assertEquals(3, chunks[0].second[9].toInt(), "colour type becomes indexed")
        assertEquals(8, chunks[0].second[8].toInt(), "bit depth stays")
        assertContentEquals(idat, chunks[3].second, "pixel data is copied as it is")

        val colours = palette(chunks)
        assertEquals(256, colours.size)
        for (value in 0..255) {
            val gray = (0xFF shl 24) or (value shl 16) or (value shl 8) or value
            assertEquals(visible(RadarLut.paintPixel(gray, lut)), visible(colours[value]), "value $value")
        }
    }

    @Test
    fun grayTransparencyIsKept() {
        val trns = byteArrayOf(0, 120)
        val out = assertNotNull(RadarPng.colour(png(header(8, 0), "tRNS" to trns, "IDAT" to byteArrayOf(0)), lut))
        val colours = palette(parse(out))
        assertEquals(0, colours[120] ushr 24)
        assertEquals(visible(RadarLut.paintPixel(0xFF797979.toInt(), lut)), visible(colours[121]))
    }

    @Test
    fun lowBitDepthGraySpreadsOverTheByteRange() {
        val out = assertNotNull(RadarPng.colour(png(header(depth = 2, colourType = 0), "IDAT" to byteArrayOf(0)), lut))
        val colours = palette(parse(out))
        assertEquals(4, colours.size)
        listOf(0, 85, 170, 255).forEachIndexed { k, gray ->
            assertEquals(visible(RadarLut.paintPixel((0xFF shl 24) or (gray shl 16), lut)), visible(colours[k]))
        }
    }

    @Test
    fun indexedTileKeepsItsEntriesAndAlpha() {
        val plte = byteArrayOf(0, 0, 0, 60, 60, 60, 100, 100, 100)
        val trns = byteArrayOf(-1, -128)
        val out = assertNotNull(RadarPng.colour(png(header(8, 3), "PLTE" to plte, "tRNS" to trns, "IDAT" to byteArrayOf(9)), lut))
        val colours = palette(parse(out))
        assertEquals(3, colours.size)
        assertEquals(visible(RadarLut.paintPixel(0x803C3C3C.toInt(), lut)), visible(colours[1]))
        assertEquals(visible(RadarLut.paintPixel(0xFF646464.toInt(), lut)), visible(colours[2]))
    }

    @Test
    fun othersAreLeftToTheDecoder() {
        assertNull(RadarPng.colour(png(header(8, 6), "IDAT" to byteArrayOf(0)), lut), "RGBA")
        assertNull(RadarPng.colour(png(header(16, 0), "IDAT" to byteArrayOf(0)), lut), "16-bit")
        assertNull(RadarPng.colour(byteArrayOf(1, 2, 3), lut), "not a PNG")
        assertNull(RadarPng.colour(png(header(8, 0), "IDAT" to byteArrayOf(0)).copyOf(40), lut), "cut short")
    }

    @Test
    fun aChunkLengthNearIntMaxIsRejected() {
        val tile = png(header(8, 0), "IDAT" to byteArrayOf(1, 2, 3))
        // The IDAT length sits after the signature (8) and the IHDR chunk (12 + 13).
        int(0x7FFFFFF0).copyInto(tile, 8 + 12 + 13)
        assertNull(RadarPng.colour(tile, lut))
    }

    // Fully transparent colours compare equal whatever their RGB.
    private fun visible(argb: Int) = if (argb ushr 24 == 0) 0 else argb

    private fun header(depth: Int, colourType: Int) =
        int(4) + int(2) + byteArrayOf(depth.toByte(), colourType.toByte(), 0, 0, 0)

    private fun png(ihdr: ByteArray, vararg chunks: Pair<String, ByteArray>): ByteArray {
        var out = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
        (listOf("IHDR" to ihdr) + chunks + ("IEND" to ByteArray(0))).forEach { (type, data) ->
            val typeBytes = type.encodeToByteArray()
            out += int(data.size) + typeBytes + data + int(Crc32.of(typeBytes, data))
        }
        return out
    }

    private fun parse(png: ByteArray): List<Pair<String, ByteArray>> {
        val chunks = ArrayList<Pair<String, ByteArray>>()
        var at = 8
        while (at < png.size) {
            val length = readInt(png, at)
            val type = png.copyOfRange(at + 4, at + 8)
            val data = png.copyOfRange(at + 8, at + 8 + length)
            assertEquals(Crc32.of(type, data), readInt(png, at + 8 + length), "CRC of ${type.decodeToString()}")
            chunks += type.decodeToString() to data
            at += 12 + length
        }
        return chunks
    }

    private fun palette(chunks: List<Pair<String, ByteArray>>): IntArray {
        val plte = chunks.first { it.first == "PLTE" }.second
        val trns = chunks.firstOrNull { it.first == "tRNS" }?.second ?: ByteArray(0)
        return IntArray(plte.size / 3) { k ->
            val alpha = if (k < trns.size) trns[k].toInt() and 0xFF else 255
            (alpha shl 24) or ((plte[k * 3].toInt() and 0xFF) shl 16) or
                ((plte[k * 3 + 1].toInt() and 0xFF) shl 8) or (plte[k * 3 + 2].toInt() and 0xFF)
        }
    }

    private fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    private fun readInt(b: ByteArray, at: Int) =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)
}
