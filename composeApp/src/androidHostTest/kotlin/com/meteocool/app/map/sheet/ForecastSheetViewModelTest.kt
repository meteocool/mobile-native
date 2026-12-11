package com.meteocool.app.map.sheet

import androidx.lifecycle.viewModelScope
import com.meteocool.app.core.location.LatLon
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.app.core.location.LocationSwitch
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.forecast.ForecastState
import com.meteocool.shared.forecast.PlaceName
import com.meteocool.shared.forecast.ReverseGeocoder
import com.meteocool.shared.settings.StoredAppSettings
import com.meteocool.shared.timeline.TimelineState
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The forecast and the place's name follow the app's location switch, not only the permission. */
@OptIn(ExperimentalCoroutinesApi::class)
class ForecastSheetViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    private class FakeLocation(permission: LocationPermission, at: LatLon?) : LocationProvider {
        override val permission = MutableStateFlow(permission)
        override val location = MutableStateFlow(at)

        override fun start() = Unit

        override fun stop() = Unit

        override fun refreshPermission() = Unit
    }

    /** Answers each lookup only when [answer] is completed; counts the lookups. */
    private class GatedGeocoder : ReverseGeocoder {
        var calls = 0
        var answer = CompletableDeferred<String?>()

        override suspend fun placeName(lat: Double, lon: Double): String? {
            calls++
            return answer.await()
        }
    }

    private val munich = LatLon(48.137, 11.575)
    private val geocoder = GatedGeocoder()
    private val switch = LocationSwitch()

    /** Every URL the API was asked for; the mock engine answers on a thread of its own. */
    private val requests: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    /** Gives the mock engine real time: until a request came, or [millis] passed. */
    private suspend fun settle(millis: Long = 300) = withContext(Dispatchers.Default) {
        withTimeoutOrNull(millis) { while (requests.isEmpty()) delay(10) }
    }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(location: LocationProvider): ForecastSheetViewModel {
        val api = MeteocoolApi(
            HttpClient(
                MockEngine {
                    requests += it.url.toString()
                    respondError(HttpStatusCode.ServiceUnavailable)
                },
            ),
        )
        val timelineScope = CoroutineScope(dispatcher)
        return ForecastSheetViewModel(
            api,
            TimelineState(timelineScope),
            location,
            StoredAppSettings(MapSettings()),
            PlaceName(geocoder) { testScheduler.currentTime },
            switch,
        )
    }

    private fun scenario(
        permission: LocationPermission = LocationPermission.GRANTED,
        body: suspend TestScope.(ForecastSheetViewModel) -> Unit,
    ) = runTest(dispatcher) {
        val vm = viewModel(FakeLocation(permission, munich))
        try {
            runCurrent()
            body(vm)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `a fix with location off in the app is not looked up`() = scenario {
        switch.set(false)
        runCurrent()
        assertEquals(0, geocoder.calls)
        assertNull(it.place.value)
    }

    @Test
    fun `location on with the permission looks the place up`() = scenario {
        switch.set(true)
        runCurrent()
        geocoder.answer.complete("München")
        runCurrent()
        assertEquals(1, geocoder.calls)
        assertEquals("München", it.place.value)
    }

    @Test
    fun `without the permission location on looks nothing up`() = scenario(LocationPermission.DENIED) {
        switch.set(true)
        runCurrent()
        assertEquals(0, geocoder.calls)
        assertNull(it.place.value)
    }

    @Test
    fun `turning location off clears the name`() = scenario {
        switch.set(true)
        runCurrent()
        geocoder.answer.complete("München")
        runCurrent()
        assertEquals("München", it.place.value)

        switch.set(false)
        runCurrent()
        assertNull(it.place.value)
    }

    @Test
    fun `a name arriving after location was turned off is dropped`() = scenario {
        switch.set(true)
        runCurrent()
        assertEquals(1, geocoder.calls)

        switch.set(false)
        runCurrent()
        geocoder.answer.complete("München")
        runCurrent()
        assertNull(it.place.value)
    }

    @Test
    fun `with the switch off no forecast is asked for the fix the provider holds`() = scenario {
        switch.set(false)
        runCurrent()
        settle()
        runCurrent()
        assertEquals(emptyList(), requests.toList())
        assertEquals(ForecastState.NoLocation, it.state)
    }

    @Test
    fun `turning the switch off stops the forecast for the place`() = scenario {
        switch.set(true)
        runCurrent()
        settle(5_000)
        assertTrue(requests.any { "timeseries" in it && "lat=48.137" in it }, requests.toString())

        switch.set(false)
        runCurrent()
        requests.clear()
        testScheduler.advanceTimeBy(5 * 60_000L)
        runCurrent()
        settle()
        assertEquals(emptyList(), requests.toList())
        assertEquals(ForecastState.NoLocation, it.state)
    }
}
