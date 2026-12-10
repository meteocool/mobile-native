package com.meteocool.app.alerts

import androidx.lifecycle.viewModelScope
import com.meteocool.app.core.location.LatLon
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.alerts_intensity_drizzle
import com.meteocool.shared.alerts.CoverageCheck
import com.meteocool.shared.alerts.PushSource
import com.meteocool.shared.alerts.ReceivedAlert
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.settings.StoredAppSettings
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The coverage notice is looked up once per qualifying place, never per fix, tab open or pending lookup. */
@OptIn(ExperimentalCoroutinesApi::class)
class CoverageRefreshTest {
    private val dispatcher = StandardTestDispatcher()

    private val berlin = LatLon(52.52, 13.405)
    private val jitter = LatLon(52.521, 13.405)
    private val potsdam = LatLon(52.39, 13.065)

    /** Counts the forecast requests; holds each until [gate] completes, if set; fails them without [answer]. */
    private inner class Backend {
        var calls = 0
        var gate: CompletableDeferred<Unit>? = null
        var answer: String? = INSIDE
        val api = MeteocoolApi(
            HttpClient(MockEngine) {
                engine {
                    dispatcher = this@CoverageRefreshTest.dispatcher
                    addHandler {
                        calls++
                        gate?.await()
                        answer?.let { respond(it, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) }
                            ?: respondError(HttpStatusCode.ServiceUnavailable)
                    }
                }
            },
            api = "https://api.test",
            data = "https://data.test",
        )
    }

    private class FakeLocation : LocationProvider {
        override val permission = MutableStateFlow(LocationPermission.GRANTED)
        override val location = MutableStateFlow<LatLon?>(null)

        override fun start() = Unit

        override fun stop() = Unit

        override fun refreshPermission() = Unit
    }

    private class FakePlatform(var lastKnown: LatLon? = null) : AlertsPlatform {
        override val notificationsAllowed = MutableStateFlow<Boolean?>(true)
        override val backgroundLocation = MutableStateFlow(true)
        override val backgroundOptionName = Res.string.alerts_intensity_drizzle

        override fun refreshPermissions() = Unit

        override suspend fun canNotify() = true

        override fun openNotificationSettings() = Unit

        override suspend fun notify(alert: ReceivedAlert) = Unit

        override suspend fun notifyNotice(title: String, body: String) = Unit

        override fun cancelNotice() = Unit

        override fun clearDelivered() = Unit

        override fun openAppSettings() = Unit

        override fun schedule(enabled: Boolean) = Unit

        override fun lastKnownPlace() = lastKnown
    }

    private class FakePush(override val available: Boolean) : PushProvider {
        override val source = PushSource.ANDROID

        override suspend fun token(): String? = null
    }

    private val backend = Backend()
    private val settings = StoredAppSettings(MapSettings())
    private val location = FakeLocation()
    private val platform = FakePlatform()
    private var clock = 1_800_000_000_000L

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun monitor(push: Boolean = true) =
        RainAlertMonitor(backend.api, settings, AlertRepository(settings), platform, location, FakePush(push))

    private fun scenario(enabled: Boolean = true, push: Boolean = true, body: suspend TestScope.(AlertsViewModel) -> Unit) = runTest(dispatcher) {
        settings[AlertKeys.ENABLED] = enabled
        val monitor = monitor(push)
        val vm = AlertsViewModel(settings, AlertRepository(settings), monitor, backend.api, platform, location)
        vm.nowMillis = { clock }
        try {
            runCurrent()
            body(vm)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    private fun TestScope.fix(place: LatLon) {
        location.location.value = place
        runCurrent()
    }

    @Test
    fun `one lookup per fix that moved the place, none for jitter`() = scenario {
        fix(berlin)
        assertEquals(1, backend.calls)
        fix(jitter)
        assertEquals(1, backend.calls)
        fix(potsdam)
        assertEquals(2, backend.calls)
    }

    @Test
    fun `no lookup while one is running`() = scenario {
        val gate = CompletableDeferred<Unit>().also { backend.gate = it }
        fix(berlin)
        fix(jitter)
        it.onScreenOpened()
        runCurrent()
        assertEquals(1, backend.calls)

        gate.complete(Unit)
        runCurrent()
        assertEquals(1, backend.calls)
    }

    @Test
    fun `a failed lookup is retried only after a few minutes`() = scenario {
        backend.answer = null
        fix(berlin)
        fix(potsdam)
        assertEquals(1, backend.calls)

        clock += CoverageCheck.RETRY_MILLIS
        backend.answer = INSIDE
        fix(berlin)
        assertEquals(2, backend.calls)
    }

    @Test
    fun `opening the tab again does not look again`() = scenario { vm ->
        platform.lastKnown = berlin
        repeat(3) {
            vm.onScreenOpened()
            runCurrent()
        }
        assertEquals(1, backend.calls)

        // With a live fix the fix's own lookup is the one.
        fix(berlin)
        vm.onScreenOpened()
        runCurrent()
        assertEquals(1, backend.calls)
    }

    @Test
    fun `turning alerts on with push and no fix clears a stale notice`() = scenario(enabled = false) {
        platform.lastKnown = berlin
        settings[AlertKeys.OUTSIDE] = true
        it.onScreenOpened()
        runCurrent()
        assertEquals(0, backend.calls)

        it.setEnabled(true)
        runCurrent()
        assertEquals(1, backend.calls)
        assertFalse(settings[AlertKeys.OUTSIDE])
    }

    @Test
    fun `the monitor looks nothing up while alerts are off`() = runTest(dispatcher) {
        assertFalse(monitor().refreshCoverage(berlin))
        assertEquals(0, backend.calls)
    }

    @Test
    fun `the monitor writes the notice with push on, and leaves the checked place alone`() = runTest(dispatcher) {
        settings[AlertKeys.ENABLED] = true
        backend.answer = OUTSIDE
        assertTrue(monitor(push = true).refreshCoverage(berlin))
        assertTrue(settings[AlertKeys.OUTSIDE])
        assertEquals(0L, settings[AlertKeys.LAST_AT])
    }

    @Test
    fun `a failed lookup keeps the last notice`() = runTest(dispatcher) {
        settings[AlertKeys.ENABLED] = true
        settings[AlertKeys.OUTSIDE] = true
        backend.answer = null
        assertFalse(monitor().refreshCoverage(berlin))
        assertEquals(1, backend.calls)
        assertTrue(settings[AlertKeys.OUTSIDE])
    }

    private companion object {
        const val INSIDE = """{"frames":{"1800000000":{"dbz":24,"source":"observation"},"1800000300":{"dbz":0,"source":"nowcast_phys"}}}"""
        const val OUTSIDE = """{"frames":{"1800000000":{"dbz":null,"source":"observation"},"1800000300":{"dbz":null,"source":"nowcast_phys"}}}"""
    }
}
