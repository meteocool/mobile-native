package com.meteocool.shared

import com.meteocool.shared.radar.ColumnScales
import com.meteocool.shared.radar.RadarColormaps
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.RadarPng
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import com.meteocool.shared.radar.ValuePng
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * [ValuePng] on the two real fixture tiles (see [RadarPngFixtureTest]): read, cut and write must paint every pixel
 * as the path it replaces does (decode, the mask clearing cut pixels, [RadarLut.paint], encode), for every palette, a
 * real network cut and a synthetic one. Written tiles are decoded by [ReferencePng], not by the code under test.
 */
class ValuePngFixtureTest {
    private val tiles = listOf("gray-observed.png", "indexed-observed.png")
        .associateWith { File("src/androidHostTest/fixtures/radar/$it").readBytes() }

    private val palettes = RadarColormaps.tables.keys + listOf(ColumnScales.ECHO_TOP_PALETTE, ColumnScales.VIL_PALETTE)

    /** The Dutch network's ground at Aachen (z7), crossed by its border: the over mask the app lays it with there. */
    private val networkMask: TileMask.Partial = run {
        val cut = TileCut(keep = "nl")
        // Aachen is tile 66/42 at z7, TMS row 85; the first of its neighbours a border crosses.
        val masks = (64..68).flatMap { x -> (82..86).map { y -> cut.mask(7, x, y, 512).over } }
        masks.filterIsInstance<TileMask.Partial>().first()
    }

    /** A diagonal half, with a ragged edge: every row is cut somewhere else. */
    private val diagonalMask = TileMask.Partial(512, LongArray(512 * 512 / 64).also { bits ->
        for (row in 0 until 512) for (column in 0 until 512) {
            if (column + (row * 7) % 13 > row) bits[(row * 512 + column) ushr 6] = bits[(row * 512 + column) ushr 6] or
                (1L shl ((row * 512 + column) and 63))
        }
    })

    /** Paints a value as itself, opaque: a written tile then reads back to the values it was written from. */
    private val identity = IntArray(256) { (0xFF shl 24) or (it * 0x010101) }

    @Test
    fun fixturesRoundTrip() {
        for ((name, tile) in tiles) {
            val values = assertNotNull(ValuePng.read(tile), "$name is a value tile")
            assertEquals(512, values.size)
            val again = assertNotNull(ValuePng.read(ValuePng.write(values, identity)), "$name written")
            assertContentEquals(values.values, again.values, name)
        }
    }

    @Test
    fun valuesAreWhatTheDecodedTileHolds() {
        for ((name, tile) in tiles) {
            val decoded = ReferencePng.decode(tile)
            val values = assertNotNull(ValuePng.read(tile)).values
            for (i in decoded.indices) assertEquals((decoded[i] shr 16) and 0xFF, values[i].toInt() and 0xFF, "$name, pixel $i")
        }
    }

    @Test
    fun writtenTilesPaintLikeRadarPngColour() {
        for ((name, tile) in tiles) for (palette in palettes) {
            val lut = RadarLut.forPalette(palette)
            val old = ReferencePng.decode(assertNotNull(RadarPng.colour(tile, lut)))
            val new = ReferencePng.decode(ValuePng.write(assertNotNull(ValuePng.read(tile)), lut))
            assertSamePixels(old, new, "$name, $palette")
        }
    }

    @Test
    fun cutTilesPaintLikeTheDecodedPath() {
        for ((name, tile) in tiles) for (mask in listOf(networkMask, diagonalMask)) for (palette in palettes) {
            val lut = RadarLut.forPalette(palette)
            val old = ReferencePng.decode(tile).also { clear(it, mask); RadarLut.paint(it, lut) }
            val new = ReferencePng.decode(ValuePng.write(assertNotNull(ValuePng.read(tile)).also { it.cut(mask) }, lut))
            assertSamePixels(old, new, "$name, $palette")
        }
    }

    @Test
    fun cutTilesStayAboutAsSmallAsTheirSource() {
        for ((name, tile) in tiles) for (mask in listOf(networkMask, diagonalMask)) {
            val values = assertNotNull(ValuePng.read(tile)).also { it.cut(mask) }
            val out = ValuePng.write(values, RadarLut.forPalette(RadarColormaps.tables.keys.first()))
            // An RGBA re-encode is about three times the source; the indexed one stays near it.
            assertTrue(out.size < tile.size * 3 / 2, "$name: ${out.size} bytes from ${tile.size}")
        }
    }

    /**
     * Why a [ValueTile] needs no transparency bit: neither fixture has a `tRNS` chunk, so no source pixel is
     * transparent, and every palette paints 0 (what a cut leaves) and 255 transparent.
     */
    @Test
    fun transparencyComesFromValuesAlone() {
        for ((name, tile) in tiles) assertTrue("tRNS" !in String(tile, Charsets.ISO_8859_1), "$name has no tRNS")
        for (palette in palettes) {
            val lut = RadarLut.forPalette(palette)
            assertEquals(0, lut[0], "$palette paints 0")
            assertEquals(0, lut[255], "$palette paints 255")
        }
    }

    /** The old path's cut: the pixels [mask] cuts made transparent, row by row from the north-west corner. */
    private fun clear(pixels: IntArray, mask: TileMask.Partial) {
        for (row in 0 until mask.size) for (column in 0 until mask.size) {
            if (!mask.keeps(column, row)) pixels[row * mask.size + column] = 0
        }
    }

    private fun assertSamePixels(old: IntArray, new: IntArray, what: String) {
        assertEquals(old.size, new.size)
        for (i in old.indices) assertEquals(ReferencePng.visible(old[i]), ReferencePng.visible(new[i]), "$what, pixel $i")
    }
}
