package com.meteocool.shared

import com.meteocool.shared.radar.Crc32
import com.meteocool.shared.radar.TileMask
import com.meteocool.shared.radar.ValuePng
import com.meteocool.shared.radar.ValueTile
import com.meteocool.shared.radar.Zlib
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * [ValuePng] and [ValueTile] without the platform's zlib: [StoredZlib] packs and unpacks stored (uncompressed)
 * deflate blocks, which every inflater reads, so these tests run the same on every target.
 */
class ValuePngTest {
    /** Paints a value as itself, opaque, so a written tile reads back to its values. */
    private val identity = IntArray(256) { (0xFF shl 24) or (it * 0x010101) }

    @Test
    fun aWrittenTileReadsBackToItsValues() {
        val tile = ValueTile(70, ByteArray(70 * 70) { (it * 31 % 256).toByte() })
        val again = assertNotNull(ValuePng.read(ValuePng.write(tile, identity, StoredZlib), StoredZlib))
        assertEquals(70, again.size)
        assertContentEquals(tile.values, again.values)
    }

    @Test
    fun theWrittenPaletteIsTheLutsColourOfEachValue() {
        val lut = IntArray(256) { if (it == 0 || it == 255) 0 else (0xFF shl 24) or (it shl 8) }
        val png = ValuePng.write(ValueTile(2, byteArrayOf(0, 1, 2, 3)), lut, StoredZlib)
        val plte = chunk(png, "PLTE")
        assertContentEquals(byteArrayOf(0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 0), plte, "up to the highest value only")
        assertContentEquals(byteArrayOf(0), chunk(png, "tRNS"), "only value 0 is transparent")
    }

    @Test
    fun grayTilesOfFewerBitsAreScaledTo255() {
        // 2-bit gray, 4x4: one byte per row after its filter byte; samples 0..3 are values 0, 85, 170, 255.
        val png = png(4, 2, GRAY, byteArrayOf(0, 0b00011011, 0, 0b11100100.toByte(), 0, 0, 0, -1))
        val tile = assertNotNull(ValuePng.read(png, StoredZlib))
        assertContentEquals(
            byteArrayOf(0, 85, 170.toByte(), 255.toByte(), 255.toByte(), 170.toByte(), 85, 0, 0, 0, 0, 0, -1, -1, -1, -1),
            tile.values,
        )
    }

    @Test
    fun anIndexedTilesValueIsItsPaletteRed() {
        val plte = byteArrayOf(0, 0, 0, 40, 1, 2, 90, 3, 4)
        val png = png(2, 8, INDEXED, byteArrayOf(0, 0, 1, 0, 2, 1), plte = plte, trns = byteArrayOf(0))
        assertContentEquals(byteArrayOf(0, 40, 90, 40), assertNotNull(ValuePng.read(png, StoredZlib)).values)
    }

    @Test
    fun aTransparentEntryIsValue0() {
        val plte = byteArrayOf(50, 0, 0, 60, 0, 0)
        val png = png(2, 8, INDEXED, byteArrayOf(0, 0, 1, 0, 1, 0), plte = plte, trns = byteArrayOf(0))
        assertContentEquals(byteArrayOf(0, 60, 60, 0), assertNotNull(ValuePng.read(png, StoredZlib)).values)
    }

    @Test
    fun aSamplePastAShortIdentityPaletteIsNoValueTile() {
        // Red equals the index, as in a gray tile, but only three entries: sample 5 has no colour.
        val plte = byteArrayOf(0, 0, 0, 1, 0, 0, 2, 0, 0)
        assertContentEquals(
            byteArrayOf(0, 1, 2, 1),
            assertNotNull(ValuePng.read(png(2, 8, INDEXED, byteArrayOf(0, 0, 1, 0, 2, 1), plte = plte), StoredZlib)).values,
        )
        assertNull(ValuePng.read(png(2, 8, INDEXED, byteArrayOf(0, 0, 5, 0, 2, 1), plte = plte), StoredZlib))
    }

    @Test
    fun aTranslucentEntryIsNoValueTile() {
        val png = png(2, 8, INDEXED, byteArrayOf(0, 0, 1, 0, 1, 0), plte = byteArrayOf(50, 0, 0, 60, 0, 0), trns = byteArrayOf(-1, 100))
        assertNull(ValuePng.read(png, StoredZlib))
    }

    @Test
    fun colourAndNonSquareTilesAreNoValueTiles() {
        assertNull(ValuePng.read(png(2, 8, RGB, ByteArray(2 * (1 + 6))), StoredZlib))
        assertNull(ValuePng.read(png(2, 8, GRAY, ByteArray(3 * 3), height = 3), StoredZlib))
        assertNull(ValuePng.read(byteArrayOf(1, 2, 3), StoredZlib))
    }

    @Test
    fun aCutClearsWhatTheMaskTakesAway() {
        val tile = ValueTile(8, ByteArray(64) { 9 })
        // Keep the top half (bits 0..31).
        tile.cut(TileMask.Partial(8, longArrayOf(0xFFFFFFFFL)))
        assertContentEquals(ByteArray(32) { 9 } + ByteArray(32), tile.values)
        tile.cut(TileMask.Whole)
        assertEquals(9, tile.values[0])
        tile.cut(TileMask.Empty)
        assertContentEquals(ByteArray(64), tile.values)
        assertFailsWith<IllegalArgumentException> { tile.cut(TileMask.Partial(16, LongArray(4))) }
    }

    @Test
    fun storedZlibRoundTrips() {
        val data = ByteArray(150_000) { (it % 251).toByte() }
        assertContentEquals(data, StoredZlib.inflate(StoredZlib.deflate(data, 1), data.size))
        assertNull(StoredZlib.inflate(StoredZlib.deflate(data, 1), data.size - 1))
    }

    /** A PNG of [rows] (filter bytes included), [size] wide and [height] high. */
    private fun png(
        size: Int,
        depth: Int,
        colourType: Int,
        rows: ByteArray,
        plte: ByteArray? = null,
        trns: ByteArray? = null,
        height: Int = size,
    ): ByteArray {
        val ihdr = int(size) + int(height) + byteArrayOf(depth.toByte(), colourType.toByte(), 0, 0, 0)
        var out = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10) + chunkBytes("IHDR", ihdr)
        if (plte != null) out += chunkBytes("PLTE", plte)
        if (trns != null) out += chunkBytes("tRNS", trns)
        return out + chunkBytes("IDAT", StoredZlib.deflate(rows, 0)) + chunkBytes("IEND", ByteArray(0))
    }

    private fun chunkBytes(type: String, data: ByteArray): ByteArray {
        val typeBytes = type.encodeToByteArray()
        return int(data.size) + typeBytes + data + int(Crc32.of(typeBytes, data))
    }

    private fun chunk(png: ByteArray, type: String): ByteArray? {
        var at = 8
        while (at + 8 <= png.size) {
            val length = readInt(png, at)
            if (png.decodeToString(at + 4, at + 8) == type) return png.copyOfRange(at + 8, at + 8 + length)
            at += 12 + length
        }
        return null
    }

    private fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    private fun readInt(b: ByteArray, at: Int) =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)

    private companion object {
        const val GRAY = 0
        const val RGB = 2
        const val INDEXED = 3
    }
}

/** A zlib stream of stored deflate blocks only: no compression, but valid for any inflater, and pure Kotlin. */
internal object StoredZlib : Zlib {
    private const val BLOCK = 65_535

    override fun deflate(data: ByteArray, level: Int): ByteArray {
        val out = ArrayList<Byte>(data.size + data.size / BLOCK * 5 + 11)
        out += 0x78; out += 0x01
        var at = 0
        do {
            val length = minOf(BLOCK, data.size - at)
            out += if (at + length == data.size) 1 else 0
            out += length.toByte(); out += (length shr 8).toByte()
            out += length.inv().toByte(); out += (length.inv() shr 8).toByte()
            for (k in at until at + length) out += data[k]
            at += length
        } while (at < data.size)
        val adler = adler32(data)
        for (shift in listOf(24, 16, 8, 0)) out += (adler ushr shift).toByte()
        return out.toByteArray()
    }

    override fun inflate(data: ByteArray, size: Int): ByteArray? {
        if (data.size < 2 || data[0] != 0x78.toByte()) return null
        val out = ByteArray(size)
        var written = 0
        var at = 2
        while (true) {
            if (at + 5 > data.size) return null
            val header = data[at].toInt()
            if (header and 0b110 != 0) return null // only stored blocks
            val length = (data[at + 1].toInt() and 0xFF) or ((data[at + 2].toInt() and 0xFF) shl 8)
            val check = (data[at + 3].toInt() and 0xFF) or ((data[at + 4].toInt() and 0xFF) shl 8)
            if (length != check.inv() and 0xFFFF || at + 5 + length > data.size || written + length > size) return null
            data.copyInto(out, written, at + 5, at + 5 + length)
            written += length
            at += 5 + length
            if (header and 1 == 1) break
        }
        if (written != size || at + 4 != data.size) return null
        val adler = ((data[at].toInt() and 0xFF) shl 24) or ((data[at + 1].toInt() and 0xFF) shl 16) or
            ((data[at + 2].toInt() and 0xFF) shl 8) or (data[at + 3].toInt() and 0xFF)
        return out.takeIf { adler == adler32(it) }
    }

    private fun adler32(data: ByteArray): Int {
        var a = 1
        var b = 0
        for (byte in data) {
            a = (a + (byte.toInt() and 0xFF)) % 65521
            b = (b + a) % 65521
        }
        return (b shl 16) or a
    }
}
