package com.meteocool.shared

import com.meteocool.shared.radar.NetworkCoverage
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
    fun theUsNetworkStaysInAmerica() {
        val us = NetworkCoverage.keep("us")
        assertFalse(NetworkCoverage.keeps(us, 7, 67, 83))
        assertEquals(-130.0, NetworkCoverage.extent("us")?.west)
    }
}
