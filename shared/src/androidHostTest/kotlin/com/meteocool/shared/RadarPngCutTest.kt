package com.meteocool.shared

import com.meteocool.shared.radar.RadarColormaps
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.RadarPng
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [RadarPng.cut] against the path it replaces: decode, [TileMask.Partial.apply], [RadarLut.paint], encode.
 * Every pixel must come out the same, for both fixture tiles (see [RadarPngFixtureTest]), every palette, a real
 * network cut and a synthetic one. The output is decoded by [ReferencePng], not by the code under test.
 */
class RadarPngCutTest {
    private val tiles = listOf("gray-observed.png", "indexed-observed.png")
        .associateWith { File("src/androidHostTest/fixtures/radar/$it").readBytes() }

    /** DWD's tile at Aachen (z7), crossed by the Dutch and Belgian holes: the cut the app draws there. */
    private val networkMask: TileMask.Partial = run {
        val cut = TileCut(holes = listOf("nl", "be"))
        // Aachen is tile 66/42 at z7, TMS row 85; the first of its neighbours a border crosses.
        val masks = (64..68).flatMap { x -> (82..86).map { y -> cut.mask(7, x, y, 512) } }
        masks.filterIsInstance<TileMask.Partial>().first()
    }

    /** A diagonal half, with a ragged edge: every row is cut somewhere else. */
    private val diagonalMask = TileMask.Partial(512, LongArray(512 * 512 / 64).also { bits ->
        for (row in 0 until 512) for (column in 0 until 512) {
            if (column + (row * 7) % 13 > row) bits[(row * 512 + column) ushr 6] = bits[(row * 512 + column) ushr 6] or
                (1L shl ((row * 512 + column) and 63))
        }
    })

    @Test
    fun cutTilesEqualTheDecodedPath() {
        for ((name, tile) in tiles) for (mask in listOf(networkMask, diagonalMask)) for (palette in RadarColormaps.tables.keys) {
            val lut = RadarLut.forPalette(palette)
            val old = ReferencePng.decode(tile).also { mask.apply(it); RadarLut.paint(it, lut) }
            val new = ReferencePng.decode(assertNotNull(RadarPng.cut(tile, lut, mask), "$name takes the indexed path"))
            assertEquals(old.size, new.size)
            for (i in old.indices) {
                assertEquals(ReferencePng.visible(old[i]), ReferencePng.visible(new[i]), "$name, $palette, pixel $i")
            }
        }
    }

    @Test
    fun cutTilesStayAboutAsSmallAsTheirSource() {
        for ((name, tile) in tiles) for (mask in listOf(networkMask, diagonalMask)) {
            val out = assertNotNull(RadarPng.cut(tile, RadarLut.forPalette(RadarColormaps.tables.keys.first()), mask))
            // An RGBA re-encode is about three times the source; the indexed cut stays near it.
            assertTrue(out.size < tile.size * 3 / 2, "$name: ${out.size} bytes from ${tile.size}")
        }
    }

    @Test
    fun aMaskOfAnotherSizeIsLeftToTheDecoder() {
        val small = TileMask.Partial(256, LongArray(256 * 256 / 64))
        assertNull(RadarPng.cut(tiles.values.first(), RadarLut.forPalette(RadarColormaps.tables.keys.first()), small))
    }
}
