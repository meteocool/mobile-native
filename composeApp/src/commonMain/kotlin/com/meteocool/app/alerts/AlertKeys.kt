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
    /** Epoch seconds when that place was last updated from a position; 0 when never. */
    val LAST_AT = SettingKey.long("alerts.lastAt", 0L)
    /** Whether the app has asked for the notification permission (Android 13+), to tell "not yet asked" from "denied for good". */
    val NOTIFICATIONS_ASKED = SettingKey.boolean("alerts.notificationsAsked", false)
    /** Epoch seconds when the rain spell last alerted for ends; 0 when none. See RainAlertRules. */
    val ALERTED_UNTIL = SettingKey.long("alerts.alertedUntil", 0L)
    /** Epoch seconds when the spell last recorded as not delivered (notifications blocked) ends; 0 when none. */
    val HELD_UNTIL = SettingKey.long("alerts.heldUntil", 0L)
    /** Whether the last forecast for the place came back without any radar data: outside coverage. */
    val OUTSIDE = SettingKey.boolean("alerts.outsideCoverage", false)
    /** Whether location "all the time" was granted at the last check; see LocationDowngrade. */
    val ALWAYS_SEEN = SettingKey.boolean("alerts.alwaysSeen", false)
    /** Whether alerts show the meteorological details (peak reflectivity). */
    // TODO: pass this as PushRegistration.withDbz once push is switched on, so backend alerts carry it too.
    val DETAILS = SettingKey.boolean("alerts.details", false)
}
