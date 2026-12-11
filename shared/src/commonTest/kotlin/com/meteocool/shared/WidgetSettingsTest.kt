package com.meteocool.shared

import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.settings.StoredAppSettings
import com.meteocool.shared.widget.NowcastLoader
import com.meteocool.shared.widget.WidgetNowcast
import com.meteocool.shared.widget.WidgetSettings
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class WidgetSettingsTest {
    private val now = 1_800_000_000L

    @Test fun `a saved fix reads back until it is a day old`() {
        val settings = StoredAppSettings(MapSettings())
        assertNull(WidgetSettings.lastFix(settings, now))
        WidgetSettings.save(settings, 48.1, 11.6, now)
        assertEquals(48.1 to 11.6, WidgetSettings.lastFix(settings, now + 3600))
        assertNull(WidgetSettings.lastFix(settings, now + WidgetSettings.MAX_AGE_SECONDS + 1))
    }

    @Test fun `nonsense positions are not saved`() {
        val settings = StoredAppSettings(MapSettings())
        WidgetSettings.save(settings, Double.NaN, 11.6, now)
        WidgetSettings.save(settings, 91.0, 11.6, now)
        assertNull(WidgetSettings.lastFix(settings, now))
    }

    @Test fun `a cached forecast reads back for the same place with its fetch time`() {
        val settings = StoredAppSettings(MapSettings())
        val forecast = RainForecast(now - 300, 300, listOf(null, 30.0, 35.0), observed = 1, threshold = 20.0)
        assertNull(WidgetSettings.cached(settings, 48.1, 11.6, now))
        WidgetSettings.cache(settings, 48.1, 11.6, now, forecast)
        assertEquals(forecast to now, WidgetSettings.cached(settings, 48.105, 11.6, now + 1800))
        assertNull(WidgetSettings.cached(settings, 48.5, 11.6, now + 1800))
        assertNull(WidgetSettings.cached(settings, 48.1, 11.6, now + WidgetSettings.CACHE_MAX_AGE_SECONDS + 1))
    }

    private fun loader(settings: StoredAppSettings) =
        NowcastLoader(MeteocoolApi(HttpClient(MockEngine { respondError(HttpStatusCode.ServiceUnavailable) })), settings)

    /** Fetched at [now]: one observation, dry for 10 minutes, then rain until the window ends at [end]. */
    private fun twoHours() = RainForecast(now, 300, listOf<Double?>(0.0, 0.0) + List(16) { 35.0 }, observed = 1, threshold = 20.0)
    private val end = now + 17 * 300

    @Test fun `a cached nowcast is read as of now and keeps its fetch time`() {
        val settings = StoredAppSettings(MapSettings())
        WidgetSettings.cache(settings, 48.1, 11.6, now, twoHours())
        assertEquals(10, loader(settings).cached(48.1, 11.6, now)?.minutes)

        val n = loader(settings).cached(48.1, 11.6, now + 60 * 60)!!
        assertEquals(WidgetNowcast.Kind.RAINING_NOW, n.kind)
        assertEquals(now + 60 * 60, n.start)
        assertEquals(18 - 12, n.bars.size)
        assertEquals(now, n.updated)
    }

    @Test fun `a cached nowcast is dropped once its forecast window has run out`() {
        val settings = StoredAppSettings(MapSettings())
        WidgetSettings.cache(settings, 48.1, 11.6, now, twoHours())
        assertTrue(loader(settings).cached(48.1, 11.6, end - 1) != null)
        assertNull(loader(settings).cached(48.1, 11.6, end))
    }

    @Test fun `an offline load without a usable cache is unavailable with no time`() = runTest {
        val settings = StoredAppSettings(MapSettings())
        WidgetSettings.cache(settings, 48.1, 11.6, now, twoHours())
        val n = loader(settings).load(48.1, 11.6, end)
        assertEquals(WidgetNowcast.Kind.UNAVAILABLE, n.kind)
        assertNull(n.updated)
        assertEquals(now, loader(settings).load(48.1, 11.6, now + 600).updated)
    }
}
