package com.meteocool.shared

import com.meteocool.shared.radar.IndexedPng
import com.meteocool.shared.radar.Png
import com.meteocool.shared.radar.PreviewImage
import com.meteocool.shared.radar.PreviewPlan
import com.meteocool.shared.radar.PreviewPlan.View
import com.meteocool.shared.radar.TileAddress
import com.meteocool.shared.radar.ValuePng
import com.meteocool.shared.radar.ValueTile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [IndexedPng], and [PreviewImage]: how a frame's preview tiles become one picture of the view, and when it serves. */
class PreviewImageTest {
    private val germany = View(10.4, 51.2, 6.0, 411.0, 923.0)

    /** Value 0 transparent, every other value an opaque colour of its own. */
    private val lut = IntArray(256) { if (it == 0) 0 else (0xFF shl 24) or (it shl 8) or 7 }

    @Test
    fun anIndexedTileReadsBackToItsColours() {
        val png = ValuePng.write(ValueTile(4, ByteArray(16) { (it % 3).toByte() }), lut, StoredZlib)
        val image = assertNotNull(IndexedPng.read(png, StoredZlib))
        assertEquals(4, image.width)
        assertContentEquals(ByteArray(16) { (it % 3).toByte() }, image.indices)
        assertEquals(0, image.palette[0] ushr 24, "value 0 is transparent")
        assertEquals((0xFF shl 24) or (2 shl 8) or 7, image.palette[2])
    }

    @Test
    fun aSubByteDepthIsUnpacked() {
        // 3 x 2 pixels at 2 bits: 0 1 2 / 2 1 0, each row one byte after its filter byte.
        val rows = byteArrayOf(0, 0b00_01_10_00, 0, 0b10_01_00_00.toByte())
        val out = Png.Writer()
        out.raw(Png.SIGNATURE)
        out.chunk("IHDR", byteArrayOf(0, 0, 0, 3, 0, 0, 0, 2, 2, 3, 0, 0, 0))
        out.chunk("PLTE", byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9))
        out.chunk("tRNS", byteArrayOf(0))
        out.chunk("IDAT", StoredZlib.deflate(rows, 0))
        out.chunk("IEND", ByteArray(0))
        val image = assertNotNull(IndexedPng.read(out.bytes(), StoredZlib))
        assertContentEquals(byteArrayOf(0, 1, 2, 2, 1, 0), image.indices)
        assertContentEquals(intArrayOf(0x00010203, 0xFF040506.toInt(), 0xFF070809.toInt()), image.palette)
    }

    @Test
    fun aGrayTileIsNotRead() {
        val out = Png.Writer()
        out.raw(Png.SIGNATURE)
        out.chunk("IHDR", byteArrayOf(0, 0, 0, 1, 0, 0, 0, 1, 8, 0, 0, 0, 0))
        out.chunk("IDAT", StoredZlib.deflate(byteArrayOf(0, 5), 0))
        out.chunk("IEND", ByteArray(0))
        assertNull(IndexedPng.read(out.bytes(), StoredZlib))
    }

    /** A 512 px tile of one colour, [value]. */
    private fun solid(value: Int) = IndexedPng.Image(
        512, 512, ByteArray(512 * 512) { 1 }, intArrayOf(0, (0xFF shl 24) or value),
    )

    @Test
    fun germanyAtZ6IsOnePictureOfItsTwoZ3TilesAtTheirResolution() {
        val image = assertNotNull(
            PreviewImage.build("sig", germany, 3, mapOf(TileAddress(3, 4, 5) to solid(0x00FF00), TileAddress(3, 3, 5) to solid(0x0000FF))),
        )
        // The view grown by half its diagonal each way: 2014 dp square, an eighth of a z3 tile pixel per dp.
        assertEquals(252, image.width)
        assertEquals(252, image.height)
        assertTrue(image.bytes < 70_000, "about 64 KB kept, not 250 KB of ARGB: ${image.bytes}")
        // Left of the prime meridian (the tiles' border) is the western tile, right of it the eastern one.
        val area = image.area
        val border = ((0.0 - area.west) / (area.east - area.west) * image.width).toInt()
        val row = image.height / 2
        val left = image.palette[image.indices[row * image.width + border - 2].toInt()]
        val right = image.palette[image.indices[row * image.width + border + 2].toInt()]
        assertEquals(0xFF0000FF.toInt(), left)
        assertEquals(0xFF00FF00.toInt(), right)
        assertTrue(area.west < 0.0 && area.east > 15.0 && area.south < 47.0 && area.north > 55.0)
    }

    @Test
    fun aTileWithNothingInItOrNoRecipeIsTransparent() {
        val image = assertNotNull(PreviewImage.build("sig", germany, 3, mapOf(TileAddress(3, 4, 5) to null)))
        assertTrue(image.indices.all { it.toInt() == 0 })
        assertEquals(0, image.argb()[0])
    }

    @Test
    fun aViewCloseToTheTilesZoomIsCappedInPixels() {
        val image = assertNotNull(PreviewImage.build("sig", germany, 6, emptyMap()))
        assertTrue(image.width * image.height <= PreviewImage.MAX_PIXELS)
    }

    @Test
    fun theOpacityScalesEachColoursAlpha() {
        val image = assertNotNull(PreviewImage.build("sig", germany, 3, mapOf(TileAddress(3, 4, 5) to solid(0x00FF00))))
        val centre = image.height / 2 * image.width + image.width * 3 / 4
        assertEquals(0xE500FF00.toInt(), image.argb(0.9)[centre])
    }

    @Test
    fun itServesItsFrameWhileTheViewStaysInsideItsMargin() {
        val image = assertNotNull(PreviewImage.build("sig", germany, 3, emptyMap()))
        assertTrue(image.fits("sig", germany))
        // A small pan and a small zoom stay inside: the view grown by half its diagonal is within the area.
        assertTrue(image.fits("sig", germany.copy(lon = 11.5, lat = 51.8)))
        assertTrue(image.fits("sig", germany.copy(zoom = 6.6)))
    }

    @Test
    fun aPanPastTheMarginNeedsANewPicture() {
        val image = assertNotNull(PreviewImage.build("sig", germany, 3, emptyMap()))
        assertFalse(image.fits("sig", germany.copy(lon = 16.0)))
        assertFalse(image.fits("sig", germany.copy(lat = 46.0)))
    }

    @Test
    fun aZoomLevelEitherWayNeedsANewPicture() {
        val image = assertNotNull(PreviewImage.build("sig", germany, 3, emptyMap()))
        assertFalse(image.fits("sig", germany.copy(zoom = 7.0)), "a zoom in: too coarse")
        assertFalse(image.fits("sig", germany.copy(zoom = 5.0)), "a zoom out: too small")
    }

    @Test
    fun anotherFramesSignatureNeedsItsOwnPicture() {
        val image = assertNotNull(PreviewImage.build("sig", germany, 3, emptyMap()))
        assertFalse(image.fits("other", germany))
    }

    @Test
    fun theAreaIsClampedToTheWorld() {
        val area = PreviewPlan.area(View(179.0, 84.0, 2.0, 411.0, 923.0))
        assertEquals(180.0, area.east, 1e-9)
        assertTrue(area.north <= 85.06)
    }

    @Test
    fun coloursPastThe256thAreCounted() {
        // The whole world at z1: four tiles of 255 opaque colours each, none shared.
        val world = View(0.0, 0.0, 1.0, 411.0, 923.0)
        fun tile(t: Int) = IndexedPng.Image(16, 16, ByteArray(256) { (it % 255 + 1).toByte() }, IntArray(256) { if (it == 0) 0 else (0xFF shl 24) or (t shl 16) or it })
        val tiles = (0..3).associate { TileAddress(1, it % 2, it / 2) to tile(it) }
        val image = assertNotNull(PreviewImage.build("sig", world, 1, tiles))
        assertEquals(256, image.palette.size)
        assertTrue(image.lostColours > 0, "lost: ${image.lostColours}")
        assertEquals(0, assertNotNull(PreviewImage.build("sig", germany, 3, emptyMap())).lostColours)
    }
}
