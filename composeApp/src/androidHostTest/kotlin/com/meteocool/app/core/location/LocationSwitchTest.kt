package com.meteocool.app.core.location

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class LocationSwitchTest {
    private val berlin = LatLon(52.52, 13.405)
    private val hamburg = LatLon(53.55, 9.99)

    @Test
    fun `no fix is passed on while the switch is off`() = runTest {
        val switch = LocationSwitch()
        val location = MutableStateFlow<LatLon?>(berlin)
        val kept = mutableListOf<LatLon>()
        val job = launch { switch.fixes(location).collect { kept += it } }
        runCurrent()
        location.value = hamburg
        runCurrent()
        assertEquals(emptyList(), kept)
        job.cancel()
    }

    @Test
    fun `fixes are passed on while it is on, and stop when it is turned off`() = runTest {
        val switch = LocationSwitch()
        val location = MutableStateFlow<LatLon?>(null)
        val kept = mutableListOf<LatLon>()
        val job = launch { switch.fixes(location).collect { kept += it } }
        switch.set(true)
        runCurrent()
        location.value = berlin
        runCurrent()
        switch.set(false)
        runCurrent()
        location.value = hamburg
        runCurrent()
        assertEquals(listOf(berlin), kept)
        job.cancel()
    }

    @Test
    fun `the fix held when the switch turns on is not passed on as new`() = runTest {
        val switch = LocationSwitch()
        val location = MutableStateFlow<LatLon?>(berlin)
        val kept = mutableListOf<LatLon>()
        val job = launch { switch.fixes(location).collect { kept += it } }
        runCurrent()
        switch.set(true)
        runCurrent()
        assertEquals(emptyList(), kept)
        location.value = hamburg
        runCurrent()
        assertEquals(listOf(hamburg), kept)
        job.cancel()
    }
}
