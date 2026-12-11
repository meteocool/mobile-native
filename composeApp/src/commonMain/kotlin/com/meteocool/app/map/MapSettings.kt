package com.meteocool.app.map

import com.meteocool.shared.radar.RadarProducts
import com.meteocool.shared.settings.GeneralSettings
import com.meteocool.shared.settings.SettingKey
import com.meteocool.shared.stations.StationParameter

/** The map's persisted choices. Other features declare their keys in their own package. */
object MapSettings {
    val STORMS = SettingKey.boolean("map.overlay.storms", true)
    val MESOCYCLONES = SettingKey.boolean("map.overlay.mesocyclones", true)
    val LIGHTNING = SettingKey.boolean("map.overlay.lightning", true)
    val MOTION = SettingKey.boolean("map.overlay.motion", false)

    /** The radar colour map, one of [RADAR_PALETTES]; set in Settings. */
    val RADAR_PALETTE = GeneralSettings.RADAR_PALETTE

    /** Two-finger rotation; off like the Android app, so north stays up. */
    val ROTATE = SettingKey.boolean("map.rotate", false)

    /** The palettes the tile painter knows (`RadarColormaps`), in the order Settings lists them. */
    val RADAR_PALETTES = listOf("classic", "nws", "pyart_stepseq", "homeyer", "lang")

    val STATIONS = SettingKey.boolean("map.overlay.stations", false)

    /** The station value on show, a [com.meteocool.shared.stations.StationParameter] id. */
    val STATION_PARAMETER = SettingKey.string("map.stations.parameter", StationParameter.DEFAULT.id)

    /** The radar product, a [com.meteocool.shared.radar.RadarProducts] id. */
    val PRODUCT = SettingKey.string("map.radar.product", RadarProducts.DEFAULT.id)

    val BASE_MAP = SettingKey.enum("map.basemap", BaseMap.METEOCOOL)

    /** Which map shows: the rain, or the lightning over a faint rain, as core's layer switcher offers. */
    val MAP_KIND = SettingKey.enum("map.kind", MapKind.RADAR)

    /** Fly to the reader's location when the map starts, as Android's `map_zoom`. */
    val ZOOM_ON_START = SettingKey.boolean("map.zoom_on_start", true)

    /** The map legend in words and pictograms; false shows the dBZ values instead. */
    val LEGEND_PICTOGRAMS = SettingKey.boolean("map.legend.pictograms", true)

    /** The last camera, restored when the location is not known; Germany before the first. */
    val CAMERA_LAT = SettingKey.double("map.camera.lat", 51.0)
    val CAMERA_LON = SettingKey.double("map.camera.lon", 10.4)
    val CAMERA_ZOOM = SettingKey.double("map.camera.zoom", 5.0)

    /**
     * Debug only, with no switch in Settings: prints the radar tile path's measurement lines
     * ([com.meteocool.shared.radar.RadarTrace]). Read when the map starts.
     */
    val RADAR_TRACE = SettingKey.boolean("map.debug.radar_trace", false)

    /**
     * Draws each radar frame as one composed source ([ComposedRadarLayers]) instead of one source per network. Off by
     * default while it is measured; there is no screen for it. Read when the map starts.
     */
    val RADAR_COMPOSER = SettingKey.boolean("map.radar.composer", false)
}
