package com.meteocool.app.alerts

import com.meteocool.shared.alerts.AlertThresholds
import com.meteocool.shared.settings.SettingKey

/**
 * The alerts' persisted state. Named `AlertKeys`, not `AlertsSettings`, because
 * `AlertsSettings` is the settings page composable other features link to.
 */
object AlertKeys {
    val ENABLED = SettingKey.boolean("alerts.enabled", false)
    /** The reflectivity (dBZ) rain must reach; one of [AlertThresholds.INTENSITIES]. */
    val INTENSITY = SettingKey.int("alerts.intensity", AlertThresholds.DEFAULT_INTENSITY)
    /** Minutes of warning before the rain. */
    val AHEAD = SettingKey.int("alerts.ahead", AlertThresholds.DEFAULT_AHEAD)
    /** The running mute as JSON, "" when not muted. */
    val MUTE = SettingKey.string("alerts.mute", "")
    /** The alert history as JSON. */
    val HISTORY = SettingKey.string("alerts.history", "")
    /** Epoch millis of the newest alert the user has seen in the tab. */
    val SEEN_UNTIL = SettingKey.long("alerts.seenUntil", 0L)
    /** Where the last check ran, for background runs that get no fresh position. */
    val LAST_LAT = SettingKey.double("alerts.lastLat", Double.NaN)
    val LAST_LON = SettingKey.double("alerts.lastLon", Double.NaN)
    /** Whether the next rain spell may alert; cleared by an alert, set again by a dry forecast. */
    val ARMED = SettingKey.boolean("alerts.armed", true)
}
