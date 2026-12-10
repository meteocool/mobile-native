package com.meteocool.shared

import com.meteocool.shared.forecast.PlaceName
import com.meteocool.shared.forecast.ReverseGeocoder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaceNameTest {
    private var now = 1_000_000L
    private val asked = mutableListOf<Pair<Double, Double>>()

    private fun named(name: String?) = PlaceName({ lat, lon -> asked += lat to lon; name }, { now })

    @Test
    fun aFixTheReaderAllowedIsNamed() = runTest {
        val place = named("Berlin")
        place.update(allowed = true, lat = 52.52, lon = 13.40)
        assertEquals("Berlin", place.name.value)
        assertEquals(listOf(52.52 to 13.40), asked)
    }

    @Test
    fun withoutPermissionNothingIsLookedUp() = runTest {
        val place = named("Berlin")
        place.update(allowed = false, lat = 52.52, lon = 13.40)
        place.update(allowed = false, lat = null, lon = null)
        assertNull(place.name.value)
        assertTrue(asked.isEmpty())
    }

    @Test
    fun withoutAFixNothingIsLookedUp() = runTest {
        val place = named("Berlin")
        place.update(allowed = true, lat = null, lon = null)
        assertTrue(asked.isEmpty())
    }

    @Test
    fun theSamePlaceIsAskedAboutOnce() = runTest {
        val place = named("Berlin")
        place.update(true, 52.52, 13.40)
        now += 60 * 60_000L
        place.update(true, 52.521, 13.401)
        assertEquals(1, asked.size)
    }

    @Test
    fun turningLocationOffAndOnNamesThePlaceAgain() = runTest {
        val place = named("Berlin")
        place.update(true, 52.52, 13.40)
        place.clear()
        assertNull(place.name.value)
        place.update(false, 52.52, 13.40)
        place.update(true, 52.52, 13.40)
        assertEquals("Berlin", place.name.value)
        assertEquals(2, asked.size)
    }

    @Test
    fun aPlaceWithoutANameStaysThrottledAfterOffAndOn() = runTest {
        val place = named(null)
        place.update(true, 52.52, 13.40)
        place.clear()
        place.update(true, 52.52, 13.40)
        assertEquals(1, asked.size)
    }

    @Test
    fun movingOnAsksAgain() = runTest {
        val place = named("Somewhere")
        place.update(true, 52.52, 13.40)
        place.update(true, 52.54, 13.40)
        assertEquals(2, asked.size)
    }

    @Test
    fun aPlaceWithoutANameIsTriedAgainOnlyLater() = runTest {
        val place = named(null)
        place.update(true, 52.52, 13.40)
        now += PlaceName.RETRY_MILLIS - 1
        place.update(true, 52.52, 13.40)
        assertEquals(1, asked.size)
        now += 1
        place.update(true, 52.52, 13.40)
        assertEquals(2, asked.size)
        assertNull(place.name.value)
    }

    @Test
    fun aFailingGeocoderLeavesNoName() = runTest {
        val place = PlaceName({ _, _ -> error("offline") }, { now })
        place.update(true, 52.52, 13.40)
        assertNull(place.name.value)
    }

    @Test
    fun noGeocoderLeavesNoName() = runTest {
        val place = PlaceName(null, { now })
        place.update(true, 52.52, 13.40)
        assertNull(place.name.value)
    }

    @Test
    fun turningLocationOffForgetsTheName() = runTest {
        val place = named("Berlin")
        place.update(true, 52.52, 13.40)
        place.update(false, null, null)
        assertNull(place.name.value)
    }

    @Test
    fun aNameArrivingAfterLocationWasTurnedOffIsDropped() = runTest {
        val answer = CompletableDeferred<String?>()
        val place = PlaceName(ReverseGeocoder { _, _ -> answer.await() }, { now })
        launch { place.update(true, 52.52, 13.40) }
        runCurrent()
        place.clear()
        answer.complete("Berlin")
        runCurrent()
        assertNull(place.name.value)
    }

    /** What the sheet's collectLatest does when location is turned off during the first lookup. */
    private fun turnedOffWhileAsking(clearFirst: Boolean) = runTest {
        var calls = 0
        val place = PlaceName(ReverseGeocoder { _, _ -> if (calls++ == 0) awaitCancellation() else "Berlin" }, { now })
        val job = launch { place.update(true, 52.52, 13.40) }
        runCurrent()
        if (clearFirst) place.clear()
        job.cancel()
        runCurrent()
        assertTrue(job.isCancelled)
        if (!clearFirst) place.update(false, 52.52, 13.40)
        place.update(true, 52.52, 13.40)
        assertEquals(2, calls)
        assertEquals("Berlin", place.name.value)
    }

    @Test
    fun aLookupCancelledThenClearedIsAskedAgainWhenBackOn() = turnedOffWhileAsking(clearFirst = false)

    @Test
    fun aLookupClearedThenCancelledIsAskedAgainWhenBackOn() = turnedOffWhileAsking(clearFirst = true)

    @Test
    fun aNameArrivingAfterTurnedOffIsAskedAgainWhenBackOn() = runTest {
        val first = CompletableDeferred<String?>()
        var calls = 0
        val place = PlaceName(ReverseGeocoder { _, _ -> if (calls++ == 0) first.await() else "Berlin" }, { now })
        launch { place.update(true, 52.52, 13.40) }
        runCurrent()
        place.clear()
        first.complete("Somewhere")
        runCurrent()
        place.update(true, 52.52, 13.40)
        assertEquals(2, calls)
        assertEquals("Berlin", place.name.value)
    }

    @Test
    fun aLookupCancelledByANewFixKeepsTheThrottle() = runTest {
        var calls = 0
        val place = PlaceName(ReverseGeocoder { _, _ -> calls++; awaitCancellation() }, { now })
        val job = launch { place.update(true, 52.52, 13.40) }
        runCurrent()
        job.cancel()
        runCurrent()
        assertTrue(job.isCancelled)
        place.update(true, 52.5201, 13.4001)
        assertEquals(1, calls)
    }

    @Test
    fun distancesAreGreatCircle() {
        val metres = PlaceName.metresBetween(52.52, 13.40, 48.137, 11.575)
        assertTrue(metres in 503_000.0..506_000.0, "$metres")
    }
}
