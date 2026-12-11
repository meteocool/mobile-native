package com.meteocool.app.alerts

import com.meteocool.app.core.location.LatLon
import com.meteocool.shared.alerts.AlertHistory
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.settings.StoredAppSettings
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [RainAlertMonitor.check]: when it runs at all, where it looks, and that one spell alerts once. */
class RainAlertMonitorTest {
    private val berlin = LatLon(52.52, 13.405)
    private val settings = StoredAppSettings(MapSettings())
    private val location = FakeLocation()
    private val platform = FakePlatform()
    private var requests = 0
    private val frameStart = AlertRepository.nowSeconds() / 300 * 300

    /** Dry now, rain of 30 dBZ from the next frame on for 15 minutes: due within the default lead time. */
    private val approachingRain = listOf(0, 30, 30, 30, 0, 0)
    private val dry = listOf(0, 0, 0, 0, 0, 0)
    private var answer = approachingRain

    private fun timeseries(dbz: List<Int>): String {
        val start = frameStart
        return dbz.mapIndexed { i, v ->
            val source = if (i == 0) "observation" else "nowcast_phys"
            """"${start + i * 300}":{"dbz":$v,"source":"$source"}"""
        }.joinToString(",", """{"frames":{""", "}}")
    }

    private val api = MeteocoolApi(
        HttpClient(MockEngine) {
            engine {
                addHandler {
                    requests++
                    respond(timeseries(answer), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        },
        api = "https://api.test",
        data = "https://data.test",
    )

    private val repository = AlertRepository(settings)

    private fun monitor(push: Boolean = false) = RainAlertMonitor(api, settings, repository, platform, location, FakePush(push))

    @Test
    fun `alerts off, so no forecast, no position and no notification`() = runTest {
        platform.lastKnown = berlin
        assertEquals(RainAlertMonitor.Outcome.DISABLED, monitor().check())
        assertEquals(0, requests)
        assertEquals(0, location.reads)
        assertEquals(0, platform.lastKnownReads)
        assertTrue(settings[AlertKeys.LAST_LAT].isNaN())
        assertTrue(platform.notified.isEmpty())
    }

    @Test
    fun `with push the backend alerts, so the device does not look`() = runTest {
        settings[AlertKeys.ENABLED] = true
        platform.lastKnown = berlin
        assertEquals(RainAlertMonitor.Outcome.DISABLED, monitor(push = true).check())
        assertEquals(0, requests)
        assertEquals(0, location.reads)
        assertEquals(0, platform.lastKnownReads)
    }

    @Test
    fun `no place known, so nothing is fetched`() = runTest {
        settings[AlertKeys.ENABLED] = true
        assertEquals(RainAlertMonitor.Outcome.NO_PLACE, monitor().check())
        assertEquals(0, requests)
    }

    @Test
    fun `without a fresh position the last checked place is used`() = runTest {
        settings[AlertKeys.ENABLED] = true
        settings[AlertKeys.LAST_LAT] = berlin.lat
        settings[AlertKeys.LAST_LON] = berlin.lon
        answer = dry
        assertEquals(RainAlertMonitor.Outcome.QUIET, monitor().check())
        assertEquals(1, requests)
        assertEquals(0L, settings[AlertKeys.ALERTED_UNTIL])
    }

    // An alert's text comes from compose resources, which need Android's Resources, so
    // these host tests stop short of building one: the spell is marked alerted up front.
    @Test
    fun `a spell that was alerted already does not alert again`() = runTest {
        settings[AlertKeys.ENABLED] = true
        location.location.value = berlin
        val spellEnd = frameStart + 4 * 300
        settings[AlertKeys.ALERTED_UNTIL] = spellEnd

        assertEquals(RainAlertMonitor.Outcome.QUIET, monitor().check())
        assertEquals(1, requests)
        assertTrue(platform.notified.isEmpty())
        assertEquals(0, historySize())
        // The spell stays marked, so the next run is quiet too.
        assertTrue(settings[AlertKeys.ALERTED_UNTIL] >= spellEnd)
        assertEquals(berlin.lat, settings[AlertKeys.LAST_LAT])
    }

    private fun historySize() = AlertHistory.decode(settings[AlertKeys.HISTORY]).size
}
