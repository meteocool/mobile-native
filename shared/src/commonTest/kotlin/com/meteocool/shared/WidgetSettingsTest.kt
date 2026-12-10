package com.meteocool.shared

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
}
