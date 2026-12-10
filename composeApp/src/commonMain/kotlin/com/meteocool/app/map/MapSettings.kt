package com.meteocool.app.map

import com.meteocool.shared.settings.SettingKey

/** The map's persisted choices. Other features declare their keys in their own package. */
object MapSettings {
    val STORMS = SettingKey.boolean("map.overlay.storms", true)
    val MESOCYCLONES = SettingKey.boolean("map.overlay.mesocyclones", true)
    val LIGHTNING = SettingKey.boolean("map.overlay.lightning", true)
    val MOTION = SettingKey.boolean("map.overlay.motion", false)

    /** The radar colour map, one of [RADAR_PALETTES]; set in Settings. */
    val RADAR_PALETTE = SettingKey.string("map.radar.palette", "classic")

    /** Two-finger rotation; off like the Android app, so north stays up. */
    val ROTATE = SettingKey.boolean("map.rotate", false)

    /** The palettes the tile painter knows (`RadarColormaps`), in the order Settings lists them. */
    val RADAR_PALETTES = listOf("classic", "nws", "pyart_stepseq", "homeyer", "lang")
}
