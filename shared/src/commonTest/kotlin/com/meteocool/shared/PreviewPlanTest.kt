package com.meteocool.shared

import com.meteocool.shared.radar.ComposedFrame
import com.meteocool.shared.radar.FrameInput
import com.meteocool.shared.radar.FramePlan
import com.meteocool.shared.radar.PreviewPlan
import com.meteocool.shared.radar.PreviewPlan.View
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.TileAddress
import com.meteocool.shared.radar.TileIndex
import com.meteocool.shared.radar.ZoomPolicy
import kotlin.math.pow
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

    private fun frame(minZoom: Int = 0, maxZoom: Int = ZoomPolicy.PLAYBACK_MAX_ZOOM, code: String? = null) = ComposedFrame(
        step = 0, forecast = false, palette = "dwd",
        inputs = listOf(FrameInput("hx", "b", code, null, maxZoom, null)),
        minZoom = minZoom, maxZoom = maxZoom,
    )

    @Test
    fun germanyAtZ6KeepsTheZ3TileAndItsWesternNeighbour() {
        assertEquals(3, PreviewPlan.zoomFor(germany, frame()))
        // The margin (half the diagonal each way) reaches over the tile's west edge, 1.16 Mm west of the centre.
        assertEquals(listOf(TileAddress(3, 4, 5), TileAddress(3, 3, 5)), PreviewPlan.places(germany, frame()).map { it.at })
    }

    @Test
    fun cologneAtZ9IsCappedByThePlaybackZoom() {
        // Shown at z9, but frames are composed to z7: the previews are 3 above that.
        assertEquals(4, PreviewPlan.zoomFor(cologne, frame()))
        assertEquals(listOf(TileAddress(4, 8, 10)), PreviewPlan.places(cologne, frame()).map { it.at })
    }

    @Test
    fun aachenAtZ7KeepsOneZ4Tile() {
        assertEquals(listOf(TileAddress(4, 8, 10)), PreviewPlan.places(aachen, frame()).map { it.at })
    }

    /** DWD, unindexed, plus the Dutch network indexed from z3; built the way the app builds it. */
    private fun realFrame(): ComposedFrame {
        // One z3 tile, (3,4,5): the Netherlands' and Germany's.
        val index = TileIndex(mapOf(3 to TileIndex.Rows(4, 5, 1, 1, "gA==")))
        val radar = RadarFrame(
            1, "dwd", 1, false, listOf("nl-1"),
            indexes = mapOf("nl-1" to index), networkCodes = mapOf("nl-1" to "nl"),
        )
        return FramePlan.of(radar, "classic")
    }

    @Test
    fun zoomIsClampedAtTheDeepestMinimumOfTheInputsInView() {
        val frame = realFrame()
        // The frame's own minimum is DWD's 0, which would let the network drop out of the preview.
        assertEquals(0, frame.minZoom)
        val nl = View(5.0, 52.0, 5.0, width, height)
        assertEquals(3, PreviewPlan.zoomFor(nl, frame))
        val place = PreviewPlan.places(nl, frame).first()
        assertEquals(TileAddress(3, 4, 5), place.at)
        assertTrue(place.recipe.parts.any { it.input.code == "nl" })
        // Far from the network it doesn't count: DWD alone reaches the view.
        assertEquals(2, PreviewPlan.zoomFor(View(-100.0, 40.0, 5.0, width, height), frame))
    }

    @Test
    fun aPreviewIsNeverFinerThanTheZoomShown() {
        val frame = realFrame()
        // The network starts at z3, but at z2 nothing is shown that fine: stay at z2, a handful of tiles.
        val world = View(5.0, 52.0, 2.0, width, height)
        assertTrue(assertNotNull(PreviewPlan.zoomFor(world, frame)) <= 2)
        assertTrue(PreviewPlan.places(world, frame).size <= 4)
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
        val places = PreviewPlan.places(corner, frame()).map { it.at }
        assertEquals(setOf(TileAddress(2, 1, 1), TileAddress(2, 2, 1), TileAddress(2, 1, 2), TileAddress(2, 2, 2)), places.toSet())
        assertEquals(4, places.size)
        // Off the corner towards the south east: that tile (x 2, TMS row 1) comes first.
        val shifted = PreviewPlan.places(View(5.0, -5.0, 5.0, width, height), frame()).map { it.at }
        assertEquals(TileAddress(2, 2, 1), shifted.first())
    }

    @Test
    fun theMarginReachesNeighbours() {
        // A wide margin reaches the neighbouring z3 tiles; the one the view is in stays first.
        val wide = PreviewPlan.places(germany, frame(), margin = 3.0).map { it.at }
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
    fun cropAtAFractionalZoomAndASmallerTileSize() {
        val view = View(10.4, 51.2, 6.4, width, height)
        val at = TileAddress(3, 4, 5)
        val big = assertNotNull(PreviewPlan.crop(view, at))
        val small = assertNotNull(PreviewPlan.crop(view, at, size = 256))
        val perDp = 40075016.68557849 / (512 * 2.0.pow(6.4))
        assertEquals(width, big.dest.width, 1e-6)
        assertEquals(height, big.dest.height, 1e-6)
        assertEquals(width * perDp / (40075016.68557849 / 8) * 512, big.source.width, 1e-6)
        // Half the pixels per tile: every source number halves, the dest is the same.
        assertRect(big.source.left / 2, big.source.top / 2, big.source.width / 2, big.source.height / 2, small.source)
        assertRect(big.dest.left, big.dest.top, big.dest.width, big.dest.height, small.dest)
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
