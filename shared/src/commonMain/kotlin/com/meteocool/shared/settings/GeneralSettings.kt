package com.meteocool.shared.settings

/** Light, dark, or whatever the system uses. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** How amounts are shown: millimetres and kilometres, or inches and miles. */
enum class UnitSystem { METRIC, IMPERIAL }

/**
 * The app-wide display choices from the Settings tab. They live in `shared`, not in
 * the settings package, because every feature and both widgets read them.
 */
object GeneralSettings {
    val THEME = SettingKey.enum("settings.theme", ThemeMode.SYSTEM)
    val UNITS = SettingKey.enum("settings.units", UnitSystem.METRIC)

    /** The radar colour map (a `RadarColormaps` name): the map, the forecast chart and the widgets use it. */
    val RADAR_PALETTE = SettingKey.string("map.radar.palette", "classic")
}
