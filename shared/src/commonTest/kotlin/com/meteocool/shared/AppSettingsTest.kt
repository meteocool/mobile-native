package com.meteocool.shared

import com.meteocool.shared.settings.SettingKey
import com.meteocool.shared.settings.StoredAppSettings
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals

class AppSettingsTest {
    private enum class Palette { CLASSIC, NWS }

    private val storms = SettingKey.boolean("map.overlay.storms", true)
    private val palette = SettingKey.enum("map.palette", Palette.CLASSIC)

    @Test
    fun `an unset key reads its default`() {
        val settings = StoredAppSettings(MapSettings())
        assertEquals(true, settings[storms])
        assertEquals(Palette.CLASSIC, settings[palette])
    }

    @Test
    fun `a written value survives a new instance on the same store`() {
        val store = MapSettings()
        StoredAppSettings(store)[palette] = Palette.NWS
        StoredAppSettings(store)[storms] = false
        assertEquals(Palette.NWS, StoredAppSettings(store)[palette])
        assertEquals(false, StoredAppSettings(store)[storms])
    }

    @Test
    fun `observers see writes and resets`() {
        val settings = StoredAppSettings(MapSettings())
        val flow = settings.observe(storms)
        settings[storms] = false
        assertEquals(false, flow.value)
        settings.reset(storms)
        assertEquals(true, flow.value)
    }

    @Test
    fun `an unknown stored enum reads as the default`() {
        val store = MapSettings()
        store.putString("map.palette", "GONE")
        assertEquals(Palette.CLASSIC, StoredAppSettings(store)[palette])
    }
}
