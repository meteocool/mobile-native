package com.meteocool.shared

import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.settings.StoredAppSettings
import com.meteocool.shared.widget.WidgetSettings
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
}
