package com.meteocool.shared

import com.meteocool.shared.alerts.CoverageCheck
import com.meteocool.shared.alerts.CoverageCheck.Checked
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoverageCheckTest {
    private val sanFrancisco = Checked(37.785, -122.406)
    private val berlin = Checked(52.52, 13.405)

    @Test
    fun nothingIsCheckedWhileAlertsAreOff() {
        assertFalse(CoverageCheck.due(enabled = false, berlin.lat, berlin.lon, last = null))
        assertFalse(CoverageCheck.due(enabled = false, berlin.lat, berlin.lon, last = sanFrancisco))
    }

    @Test
    fun theFirstFixIsChecked() {
        assertTrue(CoverageCheck.due(enabled = true, berlin.lat, berlin.lon, last = null))
    }

    @Test
    fun aMoveToAnotherPlaceIsChecked() {
        assertTrue(CoverageCheck.due(enabled = true, berlin.lat, berlin.lon, last = sanFrancisco))
    }

    @Test
    fun jitterAroundTheCheckedPlaceIsNot() {
        // About 100 m north of the last check.
        assertFalse(CoverageCheck.due(enabled = true, berlin.lat + 0.001, berlin.lon, last = berlin))
    }
}
