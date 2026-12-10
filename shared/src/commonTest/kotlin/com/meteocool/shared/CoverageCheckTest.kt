package com.meteocool.shared

import com.meteocool.shared.alerts.CoverageCheck
import com.meteocool.shared.alerts.CoverageCheck.Checked
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoverageCheckTest {
    private val now = 1_800_000_000_000L
    private val berlin = Checked(52.52, 13.405, now, answered = true)

    @Test
    fun theFirstFixIsChecked() {
        assertTrue(CoverageCheck.due(berlin.lat, berlin.lon, now, last = null))
    }

    @Test
    fun aMoveToAnotherPlaceIsChecked() {
        val sanFrancisco = Checked(37.785, -122.406, now, answered = true)
        assertTrue(CoverageCheck.due(berlin.lat, berlin.lon, now, last = sanFrancisco))
    }

    @Test
    fun aMoveOfAboutFifteenKilometresIsChecked() {
        assertTrue(CoverageCheck.due(berlin.lat + 0.135, berlin.lon, now + 1, last = berlin))
    }

    @Test
    fun aMoveWithinTheTownIsNot() {
        // About 5 km and about 100 m north of the last check.
        assertFalse(CoverageCheck.due(berlin.lat + 0.045, berlin.lon, now + 1, last = berlin))
        assertFalse(CoverageCheck.due(berlin.lat + 0.001, berlin.lon, now + 1, last = berlin))
    }

    @Test
    fun aRunningOrFailedLookupHoldsTheNextOneOffForAFewMinutes() {
        val attempt = berlin.copy(answered = false)
        val far = 37.785 to -122.406
        assertFalse(CoverageCheck.due(far.first, far.second, now + CoverageCheck.RETRY_MILLIS - 1, last = attempt))
        assertFalse(CoverageCheck.due(berlin.lat, berlin.lon, now + 60_000, last = attempt))
        assertTrue(CoverageCheck.due(berlin.lat, berlin.lon, now + CoverageCheck.RETRY_MILLIS, last = attempt))
    }
}
