package com.meteocool.shared

import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.NetworkCoverage
import com.meteocool.shared.radar.NetworkPolygons
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.RadarLayerPlan
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TileCutTest {
    private val half = 20037508.342789244

    /** Web mercator metres of a place. */
    private fun metres(lon: Double, lat: Double): Pair<Double, Double> =
        lon / 180.0 * half to ln(tan(PI / 4 + lat * PI / 360.0)) / PI * half

    /** The TMS tile at [z] holding a place. */
    private fun tileAt(z: Int, lon: Double, lat: Double): Pair<Int, Int> {
        val (x, y) = metres(lon, lat)
        val n = 1 shl z
        return floor((x + half) / (2 * half) * n).toInt() to floor((y + half) / (2 * half) * n).toInt()
    }

    private val zurich = 8.54 to 47.37
    private val stuttgart = 9.18 to 48.78
    private val cologne = 6.96 to 50.94

    @Test
    fun theEncodedPolygonsAreRead() {
        val ch = assertNotNull(NetworkPolygons.exclusive("ch"))
        assertEquals(NetworkCoverage.keep("ch")!!.minX, ch.box.minX, 1.0)
        assertNull(NetworkPolygons.exclusive("xx"))
        // Estonia is out of DWD's reach: it cuts no hole.
        assertNull(NetworkPolygons.dwdHole("ee"))
        assertNotNull(NetworkPolygons.dwdHole("nl"))
        val square = assertNotNull(NetworkPolygons.parse("0,0 10,0 10,10 0,10"))
        assertTrue(square.contains(5.0, 5.0))
        assertFalse(square.contains(15.0, 5.0))
        assertNull(NetworkPolygons.parse(""))
    }

    @Test
    fun eachNetworkKeepsItsOwnGround() {
        val ch = NetworkPolygons.exclusive("ch")!!
        assertTrue(metres(zurich.first, zurich.second).let { (x, y) -> ch.contains(x, y) })
        assertFalse(metres(stuttgart.first, stuttgart.second).let { (x, y) -> ch.contains(x, y) })
        listOf("nl", "be", "fr", "ch", "cz", "pl").forEach { code ->
            val (x, y) = metres(cologne.first, cologne.second)
            assertFalse(NetworkPolygons.exclusive(code)!!.contains(x, y), "$code keeps Cologne")
        }
    }

    @Test
    fun aTileFarFromTheNetworkIsEmptyAndOneWithoutACutWhole() {
        val (x, y) = tileAt(7, 10.0, 53.55) // Hamburg
        assertEquals(TileMask.Empty, TileCut(keep = "ch").mask(7, x, y, 64))
        assertEquals(TileMask.Whole, TileCut().mask(7, x, y, 64))
        // A network core doesn't know is drawn whole, as before.
        assertEquals(TileMask.Whole, TileCut(keep = "xx").mask(7, x, y, 64))
        // DWD over Hamburg: no hole reaches it.
        assertEquals(TileMask.Whole, TileCut(holes = listOf("ch", "fr")).mask(7, x, y, 64))
    }

    @Test
    fun aBorderTileIsCutExactlyAlongThePolygon() {
        val size = 128
        val (x, y) = tileAt(7, zurich.first, zurich.second)
        val keep = assertIs<TileMask.Partial>(TileCut(keep = "ch").mask(7, x, y, size))
        val hole = assertIs<TileMask.Partial>(TileCut(holes = listOf("ch")).mask(7, x, y, size))
        val tile = NetworkCoverage.tile(7, x, y)
        val pixel = (tile.maxX - tile.minX) / size
        val exclusive = NetworkPolygons.exclusive("ch")!!
        val dwdHole = NetworkPolygons.dwdHole("ch")!!
        var kept = 0
        for (row in 0 until size step 3) for (column in 0 until size step 3) {
            val px = tile.minX + (column + 0.5) * pixel
            val py = tile.maxY - (row + 0.5) * pixel
            assertEquals(exclusive.contains(px, py), keep.keeps(column, row), "keep at $column,$row")
            assertEquals(!dwdHole.contains(px, py), hole.keeps(column, row), "hole at $column,$row")
            if (keep.keeps(column, row)) kept++
        }
        assertTrue(kept > 0)
    }

    @Test
    fun aPartialMaskClearsTheCutPixels() {
        val (x, y) = tileAt(7, zurich.first, zurich.second)
        val mask = assertIs<TileMask.Partial>(TileCut(keep = "ch").mask(7, x, y, 32))
        val pixels = IntArray(32 * 32) { -1 }
        mask.apply(pixels)
        for (row in 0 until 32) for (column in 0 until 32) {
            assertEquals(if (mask.keeps(column, row)) -1 else 0, pixels[row * 32 + column])
        }
    }

    @Test
    fun aCutTravelsInItsUrl() {
        assertEquals(TileCut(keep = "ch"), TileCut.parse(TileCut(keep = "ch").param))
        val holes = TileCut.holes(listOf("nl", "ee", "ch", "nl", "xx"))
        assertEquals(listOf("ch", "nl"), holes.holes)
        assertEquals("h-ch.nl", holes.param)
        assertEquals(holes, TileCut.parse(holes.param))
        assertNull(TileCut().param)
        assertNull(TileCut.parse(null))

        val url = TileUrls.radar("t", "classic", cut = "h-ch.nl").replace("{z}/{x}/{y}", "7/67/83")
        assertEquals("h-ch.nl", TileUrls.cutOf(url))
        val (upstream, palette) = TileUrls.paletteOf(url)!!
        assertEquals("classic", palette)
        assertFalse("mc_" in upstream)
        assertNull(TileUrls.cutOf(TileUrls.radar("t", "classic")))
    }

    @Test
    fun onlyTheNetworksNearTheViewAreInIt() {
        val (lon, lat) = cologne
        val near = NetworkCoverage.inView(lon, lat, 9.0, 400.0, 800.0)!!
        assertTrue("nl" in near)
        assertFalse("ch" in near)
        assertFalse("pl" in near)
        val germany = NetworkCoverage.inView(10.4, 51.2, 6.0, 400.0, 800.0)!!
        assertTrue(setOf("nl", "be", "fr", "ch", "cz", "pl").all { it in germany })
    }

    @Test
    fun aTiltedViewKeepsEveryNetworkWhoseHoleDwdDraws() {
        val (lon, lat) = cologne
        // Slightly tilted, the margin still covers the far edge.
        assertEquals(NetworkCoverage.inView(lon, lat, 9.0, 400.0, 800.0), NetworkCoverage.inView(lon, lat, 9.0, 400.0, 800.0, tilt = 15.0))
        // Tilted towards the horizon, Switzerland may be on screen: no network is left out.
        assertNull(NetworkCoverage.inView(lon, lat, 9.0, 400.0, 800.0, tilt = 45.0))
        val frame = RadarFrame(1, "dwd", 1, false, listOf("nl-1", "ch-1"), networkCodes = mapOf("nl-1" to "nl", "ch-1" to "ch"))
        val layers = RadarLayerPlan.layers(listOf(frame), frame, "classic", networksInView = NetworkCoverage.inView(lon, lat, 9.0, 400.0, 800.0, tilt = 45.0))
        // Every hole cut in DWD has its network's layer.
        val holes = layers.first().cut!!.holes
        assertTrue(holes.all { code -> layers.any { it.cut?.keep == code } }, "holes $holes, layers ${layers.map { it.id }}")
    }

    @Test
    fun theCheapShapeAgreesWithThePixels() {
        // Over many tiles around the border, a settled shape must be what the pixels say.
        listOf(TileCut(keep = "ch"), TileCut(keep = "nl"), TileCut(holes = listOf("ch", "nl", "be", "fr"))).forEach { cut ->
            val (cx, cy) = tileAt(7, 7.0, 49.0)
            for (x in cx - 4..cx + 4) for (y in cy - 4..cy + 4) {
                val shape = cut.shape(7, x, y)
                if (shape is TileCut.Shape.Settled) {
                    // Every polygon tested pixel by pixel, whether its square meets the tile or not.
                    val pieces = listOfNotNull(cut.keep?.let { TileCut.Piece(it, keep = true) }) + cut.holes.map { TileCut.Piece(it, keep = false) }
                    assertEquals(shape.mask, TileCut.combine(32, pieces.map { it to it.inside(7, x, y, 32) }), "$cut at $x,$y")
                }
            }
        }
    }

    @Test
    fun aDwdTileInsideAHoleIsEmptyWithoutAPixelTest() {
        val (x, y) = tileAt(10, 5.12, 52.09) // Utrecht
        assertEquals(TileCut.Shape.Settled(TileMask.Empty), TileCut(holes = listOf("nl")).shape(10, x, y))
        // A step without the Dutch frame leaves it whole.
        assertEquals(TileCut.Shape.Settled(TileMask.Whole), TileCut(holes = listOf("ch")).shape(10, x, y))
    }

    @Test
    fun piecesCombineIntoTheSameMaskAsTheCutComputesWhole() {
        val (x, y) = tileAt(7, zurich.first, zurich.second)
        val cut = TileCut(holes = listOf("ch", "fr"))
        val crossed = assertIs<TileCut.Shape.Crossed>(cut.shape(7, x, y))
        val combined = assertIs<TileMask.Partial>(TileCut.combine(64, crossed.pieces.map { it to it.inside(7, x, y, 64) }))
        val hole = NetworkPolygons.dwdHole("ch")!!
        val tile = NetworkCoverage.tile(7, x, y)
        val pixel = (tile.maxX - tile.minX) / 64
        for (row in 0 until 64 step 5) for (column in 0 until 64 step 5) {
            val px = tile.minX + (column + 0.5) * pixel
            val py = tile.maxY - (row + 0.5) * pixel
            if (hole.contains(px, py)) assertFalse(combined.keeps(column, row), "hole at $column,$row")
        }
    }
}
