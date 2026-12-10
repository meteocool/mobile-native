package com.meteocool.app.alerts

import androidx.lifecycle.viewModelScope
import com.meteocool.app.core.location.LatLon
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.settings.StoredAppSettings
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The view model's collectors start in `init`, on Main.immediate, so they run before the
 * constructor has finished. Everything they touch must be initialised above `init`; on a
 * warm start with alerts on and a known place, the coverage lookup once met its Mutex unset.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AlertsViewModelInitTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a lookup the collector starts during construction finds its state initialised`() = runTest(dispatcher) {
        var calls = 0
        val api = MeteocoolApi(
            HttpClient(MockEngine) {
                engine {
                    dispatcher = this@AlertsViewModelInitTest.dispatcher
                    addHandler { calls++; respondError(HttpStatusCode.ServiceUnavailable) }
                }
            },
            api = "https://api.test",
            data = "https://data.test",
        )
        val settings = StoredAppSettings(MapSettings())
        settings[AlertKeys.ENABLED] = true
        val location = FakeLocation().apply { location.value = LatLon(52.52, 13.405) }
        val platform = FakePlatform()
        val monitor = RainAlertMonitor(api, settings, AlertRepository(settings), platform, location, FakePush(true))

        val vm = AlertsViewModel(settings, AlertRepository(settings), monitor, api, platform, location)
        try {
            assertEquals(1, calls, "the fix known at construction is looked up at once")
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
