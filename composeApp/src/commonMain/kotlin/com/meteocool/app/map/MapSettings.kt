package com.meteocool.app.map

import com.meteocool.shared.settings.SettingKey

/** The map's persisted choices. Other features declare their keys in their own package. */
object MapSettings {
    val STORMS = SettingKey.boolean("map.overlay.storms", true)
    val MESOCYCLONES = SettingKey.boolean("map.overlay.mesocyclones", true)
    val LIGHTNING = SettingKey.boolean("map.overlay.lightning", true)
    val MOTION = SettingKey.boolean("map.overlay.motion", false)
}
