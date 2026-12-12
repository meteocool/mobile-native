package com.meteocool.shared

import com.meteocool.shared.radar.NetworkCoverage
import com.meteocool.shared.radar.TileAddress
import kotlin.math.abs
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetworkCoverageTest {
    private fun near(expected: Double, actual: Double) = assertTrue(abs(expected - actual) < 0.01, "$expected vs $actual")

    @Test
    fun aTileCoversItsShareOfTheWorldCountedFromTheSouth() {
        val world = NetworkCoverage.tile(0, 0, 0)
        near(-20037508.34, world.minX)
        near(20037508.34, world.maxY)
        // TMS row 0 at z1 is the southern half.
        val southWest = NetworkCoverage.tile(1, 0, 0)
        near(0.0, southWest.maxX)
        near(0.0, southWest.maxY)
    }

    @Test
    fun aNetworkKeepsOnlyTilesTouchingItsCoverage() {
        val ch = NetworkCoverage.keep("ch")
        // Zurich (8.5°E, 47.4°N) at z7 is x 67, TMS y 83; Hamburg (10°E, 53.6°N) is TMS y 86.
        assertTrue(NetworkCoverage.keeps(ch, 7, 67, 83))
        assertFalse(NetworkCoverage.keeps(ch, 7, 67, 86))
        // A coarse tile over Europe touches nearly every network.
        assertTrue(NetworkCoverage.keeps(ch, 3, 4, 5))
        // Without a box every tile is kept: DWD, or a network core doesn't know.
        assertTrue(NetworkCoverage.keeps(null, 7, 67, 86))
        assertNull(NetworkCoverage.keep("de"))
    }

    @Test
    fun aNetworksReachIsItsKeepBoxGrownByTheBandAtItsLatitude() {
        val keep = assertNotNull(NetworkCoverage.keep("ch"))
        val reach = assertNotNull(NetworkCoverage.reach("ch"))
        // 40 km on the ground is 40 km x cosh(y / R) in mercator metres: about 61 km at 49 degrees, and more further north.
        val grown = keep.minX - reach.minX
        assertTrue(grown > 40_000.0 * 1.4 && grown < 40_000.0 * 1.8, "grown by $grown")
        assertEquals(grown, reach.maxX - keep.maxX, 1e-6)
        assertEquals(grown, keep.minY - reach.minY, 1e-6)
        assertEquals(grown, reach.maxY - keep.maxY, 1e-6)
        // Norway reaches far north, so its band is wider than Switzerland's.
        val no = assertNotNull(NetworkCoverage.keep("no"))
        assertTrue(no.minX - assertNotNull(NetworkCoverage.reach("no")).minX > grown)
        assertNull(NetworkCoverage.reach("de"))
        assertNull(NetworkCoverage.reach(null))
    }

    @Test
    fun aTileJustNorthOfTheKeepBoxIsInTheReachButOneFarNorthIsNot() {
        val keep = assertNotNull(NetworkCoverage.keep("ch"))
        val reach = assertNotNull(NetworkCoverage.reach("ch"))
        val half = 20037508.342789244
        val z = 10
        fun northOf(metres: Double): TileAddress {
            val n = 1 shl z
            val x = floor(((keep.minX + keep.maxX) / 2 + half) / (2 * half) * n).toInt()
            return TileAddress(z, x, floor((keep.maxY + metres + half) / (2 * half) * n).toInt())
        }
        // A z10 tile is 39 km: the one 45 km above the box starts past it, within the 40 km band (about 59 km here).
        val near = northOf(45_000.0)
        assertFalse(NetworkCoverage.keeps(keep, near.z, near.x, near.tmsY))
        assertTrue(NetworkCoverage.keeps(reach, near.z, near.x, near.tmsY))
        val far = northOf(150_000.0)
        assertFalse(NetworkCoverage.keeps(reach, far.z, far.x, far.tmsY))
    }

    @Test
    fun theUsNetworkStaysInAmerica() {
        val us = NetworkCoverage.keep("us")
        assertFalse(NetworkCoverage.keeps(us, 7, 67, 83))
    }
}
