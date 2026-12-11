package com.meteocool.shared

import com.meteocool.shared.radar.RadarColormaps
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.RadarPng
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Real tiles from assets.meteocool.com, fetched 2026-12-10: one 8-bit gray and one indexed
 * (gray `PLTE`, no `tRNS`). Neither carries ancillary chunks such as gAMA, sRGB or iCCP;
 * none of the 55 tiles checked did. The palette path must colour each pixel exactly as the
 * old path did: decode to ARGB, then [RadarLut.paint].
 *
 * The decoding is done by [ReferencePng.decode], a reference decoder in this test, standing in for the
 * platform decoder the old path used (`BitmapFactory` on Android, which host tests don't have). A decoder
 * this small is enough because the real tiles are 8-bit, non-interlaced and carry no gAMA,
 * sRGB, iCCP or tRNS that a platform decoder would apply; the test asserts the first two.
 */
class RadarPngFixtureTest {
    @Test
    fun grayTileColoursLikeDecodeAndPaint() = assertSameColours("gray-observed.png")

    @Test
    fun indexedTileColoursLikeDecodeAndPaint() = assertSameColours("indexed-observed.png")

    private fun assertSameColours(name: String) {
        val tile = File("src/androidHostTest/fixtures/radar/$name").readBytes()
        for (palette in RadarColormaps.tables.keys) {
            val lut = RadarLut.forPalette(palette)
            val old = ReferencePng.decode(tile).also { RadarLut.paint(it, lut) }
            val new = ReferencePng.decode(assertNotNull(RadarPng.colour(tile, lut), "$name takes the palette path"))
            assertEquals(old.size, new.size)
            for (i in old.indices) {
                assertEquals(ReferencePng.visible(old[i]), ReferencePng.visible(new[i]), "$name, $palette, pixel $i")
            }
        }
    }
}
