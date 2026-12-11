package com.meteocool.shared

import com.meteocool.shared.radar.ComposedFrame
import com.meteocool.shared.radar.FrameInput
import com.meteocool.shared.radar.PreviewPlan
import com.meteocool.shared.radar.PreviewPlan.View
import com.meteocool.shared.radar.TileAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PreviewPlanTest {
    // A Pixel 9 as the baseline's emulator: 1080 x 2424 px at 2.625 px per dp.
    private val width = 411.0
    private val height = 923.0

    private val germany = View(10.4, 51.2, 6.0, width, height)
    private val cologne = View(6.96, 50.94, 9.0, width, height)
    private val aachen = View(6.08, 50.78, 7.0, width, height)

    private fun frame(minZoom: Int = 0, maxZoom: Int = 7, code: String? = null) = ComposedFrame(
        step = 0, forecast = false, palette = "dwd",
        inputs = listOf(FrameInput("hx", "b", code, null, maxZoom, null)),
        minZoom = minZoom, maxZoom = maxZoom,
    )

    @Test
    fun germanyAtZ6KeepsOneZ3Tile() {
        assertEquals(3, PreviewPlan.zoomFor(germany, frame()))
        assertEquals(listOf(TileAddress(3, 4, 5)), PreviewPlan.places(germany, frame()))
    }

    @Test
    fun cologneAtZ9IsCappedByThePlaybackZoom() {
        // Shown at z9, but frames are composed to z7: the previews are 3 above that.
        assertEquals(4, PreviewPlan.zoomFor(cologne, frame()))
        assertEquals(listOf(TileAddress(4, 8, 10)), PreviewPlan.places(cologne, frame()))
    }

    @Test
    fun aachenAtZ7KeepsOneZ4Tile() {
        assertEquals(listOf(TileAddress(4, 8, 10)), PreviewPlan.places(aachen, frame()))
    }

    @Test
    fun zoomIsClampedAtTheSourcesMinimum() {
        // Tiles start at z5: z3 has none to ask for.
        assertEquals(5, PreviewPlan.zoomFor(germany, frame(minZoom = 5)))
        assertTrue(PreviewPlan.places(germany, frame(minZoom = 5)).all { it.z == 5 })
        // Never above the zoom the frame is composed at.
        assertNull(PreviewPlan.zoomFor(germany, frame(minZoom = 9, maxZoom = 7)))
        assertEquals(emptyList(), PreviewPlan.places(germany, frame(minZoom = 9, maxZoom = 7)))
    }

    @Test
    fun zoomNeverGoesBelowZero() {
        assertEquals(0, PreviewPlan.zoomFor(View(0.0, 0.0, 2.0, width, height), frame()))
    }

    @Test
    fun tilesThatDrawNothingAreLeftOut() {
        // The US network's box is far west of Germany.
        assertEquals(emptyList(), PreviewPlan.places(germany, frame(code = "us")))
    }

    @Test
    fun aViewOnATileCornerKeepsAllFourNearestFirst() {
        val corner = View(0.0, 0.0, 5.0, width, height)
        val places = PreviewPlan.places(corner, frame())
        assertEquals(setOf(TileAddress(2, 1, 1), TileAddress(2, 2, 1), TileAddress(2, 1, 2), TileAddress(2, 2, 2)), places.toSet())
        assertEquals(4, places.size)
        // Off the corner towards the south east: that tile (x 2, TMS row 1) comes first.
        val shifted = PreviewPlan.places(View(5.0, -5.0, 5.0, width, height), frame())
        assertEquals(TileAddress(2, 2, 1), shifted.first())
    }

    @Test
    fun theMarginReachesNeighbours() {
        // A wide margin reaches the neighbouring z3 tiles; the one the view is in stays first.
        val wide = PreviewPlan.places(germany, frame(), margin = 3.0)
        assertTrue(wide.size > 1)
        assertEquals(TileAddress(3, 4, 5), wide.first())
    }

    @Test
    fun cropOfAQuarterWorldViewOnTheCorner() {
        // z2, 512 dp wide: the view is exactly one z2 tile wide and high, centred on lon 0, lat 0.
        val view = View(0.0, 0.0, 2.0, 512.0, 512.0)
        // The tile west and south of the corner: the view's south west quarter.
        val crop = assertNotNull(PreviewPlan.crop(view, TileAddress(2, 1, 1)))
        assertRect(256.0, 0.0, 256.0, 256.0, crop.source)
        assertRect(0.0, 256.0, 256.0, 256.0, crop.dest)
        // The tile east and north: the north east quarter.
        val northEast = assertNotNull(PreviewPlan.crop(view, TileAddress(2, 2, 2)))
        assertRect(0.0, 256.0, 256.0, 256.0, northEast.source)
        assertRect(256.0, 0.0, 256.0, 256.0, northEast.dest)
    }

    @Test
    fun cropOfATileSmallerThanTheView() {
        // A z4 tile (128 dp at this zoom) inside the z2 view is whole and lands in one spot.
        val view = View(0.0, 0.0, 2.0, 512.0, 512.0)
        val crop = assertNotNull(PreviewPlan.crop(view, TileAddress(4, 8, 8)))
        assertRect(0.0, 0.0, 512.0, 512.0, crop.source)
        assertRect(256.0, 128.0, 128.0, 128.0, crop.dest)
    }

    @Test
    fun cropOfGermanyAtZ6IsTheViewInsideTheZ3Tile() {
        val crop = assertNotNull(PreviewPlan.crop(germany, TileAddress(3, 4, 5)))
        val tile = 40075016.68557849 / 8
        val centreX = 10.4 / 180 * 20037508.342789244
        val perDp = 40075016.68557849 / (512 * 64)
        // x: from the tile's west edge (0 m) to the view's west edge, in tile pixels.
        assertEquals((centreX - width / 2 * perDp) / tile * 512, crop.source.left, 1e-6)
        assertEquals(width * perDp / tile * 512, crop.source.width, 1e-6)
        assertEquals(height * perDp / tile * 512, crop.source.height, 1e-6)
        // The view is inside the tile, so all of it is filled.
        assertRect(0.0, 0.0, width, height, crop.dest)
    }

    @Test
    fun cropIsNullOutsideTheTile() {
        assertNull(PreviewPlan.crop(germany, TileAddress(3, 0, 0)))
        // A tile that only touches the view's edge has nothing in it.
        assertNull(PreviewPlan.crop(View(0.0, 0.0, 2.0, 512.0, 512.0), TileAddress(2, 0, 1)))
    }

    private fun assertRect(left: Double, top: Double, width: Double, height: Double, actual: PreviewPlan.Rect) {
        assertEquals(left, actual.left, 1e-6, "left")
        assertEquals(top, actual.top, 1e-6, "top")
        assertEquals(width, actual.width, 1e-6, "width")
        assertEquals(height, actual.height, 1e-6, "height")
    }
}
