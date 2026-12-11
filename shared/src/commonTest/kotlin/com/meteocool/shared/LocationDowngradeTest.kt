package com.meteocool.shared

import com.meteocool.shared.alerts.LocationDowngrade
import com.meteocool.shared.alerts.LocationDowngrade.Result
import kotlin.test.Test
import kotlin.test.assertEquals

class LocationDowngradeTest {
    @Test
    fun alwaysIsRememberedWithoutWarning() {
        assertEquals(Result(alwaysSeen = true, warn = false), LocationDowngrade.check(true, true, true, false))
    }

    @Test
    fun downgradeAfterAlwaysWarnsOnce() {
        val first = LocationDowngrade.check(false, true, true, alwaysSeen = true)
        assertEquals(Result(alwaysSeen = false, warn = true), first)
        assertEquals(Result(alwaysSeen = false, warn = false), LocationDowngrade.check(false, true, true, first.alwaysSeen))
    }

    @Test
    fun warningThatCannotBeShownIsKeptForLater() {
        val blocked = LocationDowngrade.check(false, true, true, alwaysSeen = true, canWarn = false)
        assertEquals(Result(alwaysSeen = true, warn = false), blocked)
        assertEquals(Result(alwaysSeen = false, warn = true), LocationDowngrade.check(false, true, true, blocked.alwaysSeen))
    }

    @Test
    fun neverHadAlwaysDoesNotWarn() {
        assertEquals(Result(alwaysSeen = false, warn = false), LocationDowngrade.check(false, true, true, false))
    }

    @Test
    fun alertsOffKeepsTheMemoryForLater() {
        assertEquals(Result(alwaysSeen = true, warn = false), LocationDowngrade.check(false, true, false, true))
    }

    @Test
    fun noLocationAtAllIsNotADowngrade() {
        assertEquals(Result(alwaysSeen = true, warn = false), LocationDowngrade.check(false, false, true, true))
    }
}
