package com.meteocool.shared

import com.meteocool.shared.radar.NetworkCoverage
import com.meteocool.shared.radar.NetworkPolygons
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import kotlin.math.PI
import kotlin.math.cosh
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sqrt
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
    private val frankfurtOder = 14.55 to 52.35

    private val whole = TileCut.Shape.Settled(TileMask.Whole, TileMask.Whole)
    private val empty = TileCut.Shape.Settled(TileMask.Empty, TileMask.Empty)

    /** The distance in ground metres from a point to the polygon's outline, measured at the point's latitude. */
    private fun groundDistance(polygon: NetworkPolygons.Polygon, x: Double, y: Double): Double {
        var best = Double.POSITIVE_INFINITY
        polygon.rings.forEach { ring ->
            val n = ring.size / 2
            for (i in 0 until n) {
                val j = (i + 1) % n
                val ax = ring[i * 2]
                val ay = ring[i * 2 + 1]
                val dx = ring[j * 2] - ax
                val dy = ring[j * 2 + 1] - ay
                val length = dx * dx + dy * dy
                val t = if (length == 0.0) 0.0 else (((x - ax) * dx + (y - ay) * dy) / length).coerceIn(0.0, 1.0)
                val ex = ax + t * dx - x
                val ey = ay + t * dy - y
                best = minOf(best, sqrt(ex * ex + ey * ey))
            }
        }
        return best / cosh(y / 6378137.0)
    }

    @Test
    fun theEncodedPolygonsAreRead() {
        val ch = assertNotNull(NetworkPolygons.exclusive("ch"))
        assertEquals(NetworkCoverage.keep("ch")!!.minX, ch.box.minX, 1.0)
        assertNull(NetworkPolygons.exclusive("xx"))
        assertNull(NetworkPolygons.exclusive(null))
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
    fun aPolygonIsNearATileWhenItsEdgeIsWithinReach() {
        val square = assertNotNull(NetworkPolygons.parse("0,0 1000,0 1000,1000 0,1000"))
        fun tile(minX: Double, minY: Double) = NetworkCoverage.Box(minX, minY, minX + 100, minY + 100)
        fun near(tile: NetworkCoverage.Box, reach: Double) = square.near(tile, reach, reach, square.cover(tile))
        assertEquals(NetworkPolygons.Cover.INSIDE, near(tile(400.0, 400.0), 50.0))
        assertEquals(NetworkPolygons.Cover.CROSSES, near(tile(950.0, 400.0), 50.0))
        // Outside by 100: no pixel is within 50, some may be within 150, and all are within 300 (a 100 square's
        // diagonal is 141, its far corner is 241 away).
        assertEquals(NetworkPolygons.Cover.OUTSIDE, near(tile(1100.0, 400.0), 50.0))
        assertEquals(NetworkPolygons.Cover.CROSSES, near(tile(1100.0, 400.0), 150.0))
        assertEquals(NetworkPolygons.Cover.INSIDE, near(tile(1100.0, 400.0), 300.0))
        // An edge through the tile: all of it is within a diagonal of that edge.
        assertEquals(NetworkPolygons.Cover.INSIDE, near(tile(950.0, 400.0), 150.0))
        // Far past a corner, and beyond its box altogether.
        assertEquals(NetworkPolygons.Cover.OUTSIDE, near(tile(1500.0, 1500.0), 50.0))
        assertEquals(NetworkPolygons.Cover.OUTSIDE, near(tile(-5000.0, -5000.0), 50.0))
    }

    @Test
    fun aTileWhollyWithinTheBandIsLaidUnderWhole() {
        // Germany west of Frankfurt (Oder), 20 km from the Polish ground at z12 (6 km tiles): every pixel is within 40 km.
        val (x, y) = tileAt(12, 14.2, 52.35)
        val cut = TileCut(keep = "pl")
        val band = TileCut.Shape.Settled(TileMask.Empty, TileMask.Whole)
        assertEquals(band, cut.shape(12, x, y))
        val pieces = TileCut.Piece.Kind.entries.map { TileCut.Piece("pl", it) }
        assertEquals(band, TileCut.combine(32, pieces.map { it to it.inside(12, x, y, 32) }))
    }

    @Test
    fun aTileFarFromTheNetworkIsEmptyAndOneWithoutACutWhole() {
        val (x, y) = tileAt(7, 10.0, 53.55) // Hamburg
        assertEquals(empty, TileCut(keep = "ch").mask(7, x, y, 64))
        assertEquals(whole, TileCut().mask(7, x, y, 64))
        // A network core doesn't know is laid whole, as before.
        assertEquals(whole, TileCut(keep = "xx").mask(7, x, y, 64))
    }

    @Test
    fun aTileInsideTheGroundIsLaidOverWhole() {
        val (x, y) = tileAt(10, 21.0, 52.2) // Warsaw
        assertEquals(whole, TileCut(keep = "pl").shape(10, x, y))
    }

    @Test
    fun aTileBeyondTheBandIsLaidNowhere() {
        val (x, y) = tileAt(10, 9.73, 52.37) // Hanover: 350 km from the Polish border
        assertEquals(empty, TileCut(keep = "pl").shape(10, x, y))
    }

    @Test
    fun aTileOnTheBorderIsCrossedByGroundAndReach() {
        val (x, y) = tileAt(7, frankfurtOder.first, frankfurtOder.second)
        val shape = assertIs<TileCut.Shape.Crossed>(TileCut(keep = "pl").shape(7, x, y))
        assertEquals(listOf(TileCut.Piece("pl", TileCut.Piece.Kind.GROUND), TileCut.Piece("pl", TileCut.Piece.Kind.REACH)), shape.pieces)
    }

    @Test
    fun aSmallTileOnTheBorderIsCrossedByTheGroundAloneWhenTheBandCoversIt() {
        // At z10 the tile is 24 km wide with the border through it, so all of it is within 40 km of the ground.
        val (x, y) = tileAt(10, frankfurtOder.first, frankfurtOder.second)
        val shape = assertIs<TileCut.Shape.Crossed>(TileCut(keep = "pl").shape(10, x, y))
        assertEquals(listOf(TileCut.Piece("pl", TileCut.Piece.Kind.GROUND)), shape.pieces)
    }

    @Test
    fun aTileInTheBandWithoutTheBorderHasOnlyTheReachPiece() {
        // West of the Polish ground at z10 (tiles are 24 km wide there): no edge is in the tile, and the band reaches
        // into it from the east without covering it.
        val (x, y) = tileAt(10, 13.9, 52.35)
        val shape = assertIs<TileCut.Shape.Crossed>(TileCut(keep = "pl").shape(10, x, y))
        assertEquals(listOf(TileCut.Piece("pl", TileCut.Piece.Kind.REACH)), shape.pieces)
        val settled = TileCut(keep = "pl").mask(10, x, y, 64)
        assertEquals(TileMask.Empty, settled.over)
        assertIs<TileMask.Partial>(settled.under)
    }

    @Test
    fun aBorderTileIsLaidOverExactlyAlongThePolygon() {
        val size = 128
        val (x, y) = tileAt(7, zurich.first, zurich.second)
        val settled = TileCut(keep = "ch").mask(7, x, y, size)
        val over = assertIs<TileMask.Partial>(settled.over)
        val under = assertIs<TileMask.Partial>(settled.under)
        val tile = NetworkCoverage.tile(7, x, y)
        val pixel = (tile.maxX - tile.minX) / size
        val exclusive = NetworkPolygons.exclusive("ch")!!
        var laid = 0
        for (row in 0 until size step 3) for (column in 0 until size step 3) {
            val px = tile.minX + (column + 0.5) * pixel
            val py = tile.maxY - (row + 0.5) * pixel
            assertEquals(exclusive.contains(px, py), over.keeps(column, row), "over at $column,$row")
            // The ground is within the reach.
            if (over.keeps(column, row)) {
                assertTrue(under.keeps(column, row), "under at $column,$row")
                laid++
            }
        }
        assertTrue(laid > 0)
    }

    @Test
    fun theReachIsSetWithin40KmOfTheGroundAndNotBeyond() {
        val size = 128
        val (x, y) = tileAt(7, frankfurtOder.first, frankfurtOder.second)
        val settled = TileCut(keep = "pl").mask(7, x, y, size)
        val over = assertIs<TileMask.Partial>(settled.over)
        val under = assertIs<TileMask.Partial>(settled.under)
        val tile = NetworkCoverage.tile(7, x, y)
        val pixel = (tile.maxX - tile.minX) / size
        val polygon = NetworkPolygons.exclusive("pl")!!
        var justInside = 0
        var beyond = 0
        var outsideTheGround = 0
        for (row in 0 until size step 2) for (column in 0 until size step 2) {
            val px = tile.minX + (column + 0.5) * pixel
            val py = tile.maxY - (row + 0.5) * pixel
            if (over.keeps(column, row)) continue
            val distance = groundDistance(polygon, px, py)
            // A margin of 2 km each way: the raster takes the band's width at the pixel's row, not at the edge.
            if (distance < TileCut.BAND_METRES - 2_000) {
                assertTrue(under.keeps(column, row), "$column,$row is ${distance.toInt()} m from the ground and not in the reach")
                justInside++
            } else if (distance > TileCut.BAND_METRES + 2_000) {
                assertFalse(under.keeps(column, row), "$column,$row is ${distance.toInt()} m from the ground and in the reach")
                beyond++
            }
            if (under.keeps(column, row)) outsideTheGround++
        }
        assertTrue(justInside > 100, "$justInside pixels in the band")
        assertTrue(beyond > 100, "$beyond pixels beyond it")
        assertTrue(outsideTheGround > 0)
    }

    @Test
    fun aCutNamesItselfInShortText() {
        assertEquals("f-ch", TileCut(keep = "ch").param)
        assertNull(TileCut().param)
        assertEquals("k-pl", TileCut.Piece("pl", TileCut.Piece.Kind.GROUND).key)
        assertEquals("r-pl", TileCut.Piece("pl", TileCut.Piece.Kind.REACH).key)
    }

    @Test
    fun theCheapShapeAgreesWithThePixels() {
        // Over many tiles around the border, a settled shape must be what the pixels say.
        val around = listOf("ch" to tileAt(7, 7.0, 49.0), "nl" to tileAt(7, 6.0, 51.5), "pl" to tileAt(7, frankfurtOder.first, frankfurtOder.second))
        var settled = 0
        around.forEach { (code, centre) ->
            val cut = TileCut(keep = code)
            for (x in centre.first - 4..centre.first + 4) for (y in centre.second - 4..centre.second + 4) {
                val shape = cut.shape(7, x, y)
                if (shape is TileCut.Shape.Settled) {
                    // Both polygons tested pixel by pixel, whether their squares meet the tile or not.
                    val pieces = listOf(TileCut.Piece.Kind.GROUND, TileCut.Piece.Kind.REACH).map { TileCut.Piece(code, it) }
                    assertEquals(shape, TileCut.combine(32, pieces.map { it to it.inside(7, x, y, 32) }), "$code at $x,$y")
                    settled++
                }
            }
        }
        assertTrue(settled > 20, "$settled settled tiles")
    }

    @Test
    fun piecesCombineIntoOverAndUnder() {
        val ground = TileCut.Piece("pl", TileCut.Piece.Kind.GROUND)
        val reach = TileCut.Piece("pl", TileCut.Piece.Kind.REACH)
        val (x, y) = tileAt(7, frankfurtOder.first, frankfurtOder.second)
        val g = ground.inside(7, x, y, 64)
        val r = reach.inside(7, x, y, 64)
        assertEquals(TileCut.Shape.Settled(g, r), TileCut.combine(64, listOf(ground to g, reach to r)))
        // Without a ground piece nothing is laid over, without a reach piece everything is laid under.
        assertEquals(TileCut.Shape.Settled(TileMask.Empty, r), TileCut.combine(64, listOf(reach to r)))
        assertEquals(TileCut.Shape.Settled(g, TileMask.Whole), TileCut.combine(64, listOf(ground to g)))
    }

    @Test
    fun aPieceOfAnUnknownNetworkIsEmpty() {
        assertEquals(TileMask.Empty, TileCut.Piece("xx", TileCut.Piece.Kind.REACH).inside(7, 0, 0, 16))
    }
}
