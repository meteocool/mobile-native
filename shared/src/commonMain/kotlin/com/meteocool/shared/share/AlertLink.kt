package com.meteocool.shared.share

import com.meteocool.shared.alerts.ReceivedAlert

/**
 * The map link to the moment an alert came in: the radar where it was sent for, at
 * the five-minute grid frame it arrived at. A notification carries it and an alert
 * row opens it, both through the app's one link entry point.
 *
 * The map shows such a frame from its live timeline or, further back, from the
 * archive, which keeps about a month; a frame it no longer has leaves it on the live
 * radar. So a link is only made where it can work, as the Android app does.
 */
object AlertLink {
    /** How long after an alert the link is still offered: inside the month the archive keeps. */
    const val REACH_MILLIS = 28L * 24 * 60 * 60 * 1000

    const val ZOOM = 9
    private const val STEP_MILLIS = 5L * 60 * 1000

    /** `meteocool://map?…` for [alert], or null without a place or once it is too old. */
    fun url(alert: ReceivedAlert, nowMillis: Long): String? {
        val lat = alert.latitude ?: return null
        val lon = alert.longitude ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        if (nowMillis - alert.received !in 0..REACH_MILLIS) return null
        val onGrid = alert.received - ((alert.received % STEP_MILLIS) + STEP_MILLIS) % STEP_MILLIS
        val view = "${MapLink.fixed(lat, 5)},${MapLink.fixed(lon, 5)},$ZOOM"
        return "${MapLink.APP_SCHEME}://map?layer=radar&latLonZ=$view&t=${MapLink.frameLink(onGrid / 1000)}"
    }
}
