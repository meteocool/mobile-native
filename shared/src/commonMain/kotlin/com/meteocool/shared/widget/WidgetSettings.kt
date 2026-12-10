package com.meteocool.shared.widget

import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.SettingKey

/**
 * The place the widgets show: the last position the app or a widget saw. The
 * app saves every fix here, so a widget has a place even when the system
 * gives a background process no location.
 */
object WidgetSettings {
    val LAT = SettingKey.double("widget.location.lat", Double.NaN)
    val LON = SettingKey.double("widget.location.lon", Double.NaN)
    val TIME = SettingKey.long("widget.location.time", 0L)

    /** Older fixes are not shown as "your location": after a day the user has likely moved. */
    const val MAX_AGE_SECONDS = 24 * 60 * 60L

    fun save(settings: AppSettings, lat: Double, lon: Double, nowSeconds: Long) {
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return
        settings[LAT] = lat
        settings[LON] = lon
        settings[TIME] = nowSeconds
    }

    /** The saved place as (lat, lon), or null when there is none or it is older than [MAX_AGE_SECONDS]. */
    fun lastFix(settings: AppSettings, nowSeconds: Long): Pair<Double, Double>? {
        val lat = settings[LAT]
        val lon = settings[LON]
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (nowSeconds - settings[TIME] !in 0..MAX_AGE_SECONDS) return null
        return lat to lon
    }
}
