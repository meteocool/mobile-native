package com.meteocool.shared.alerts

import com.meteocool.shared.forecast.PlaceName

/**
 * When to look again whether the place is inside radar coverage, so the notice on
 * the alerts screen follows the user rather than the last background check.
 *
 * Every lookup is recorded as an attempt before it runs. After one that answered, the
 * next is due once the place has moved [MOVED_METRES]: coverage changes over tens of
 * kilometres, and a fetch per GPS fix would be wasted. After one that failed, or is
 * still running, the next waits [RETRY_MILLIS] wherever the place is.
 */
object CoverageCheck {
    const val MOVED_METRES = 10_000.0
    const val RETRY_MILLIS = 5 * 60_000L

    /** A lookup from [lat], [lon] that started at [atMillis]; [answered] once the forecast came back. */
    data class Checked(val lat: Double, val lon: Double, val atMillis: Long, val answered: Boolean = false)

    fun due(lat: Double, lon: Double, nowMillis: Long, last: Checked?): Boolean = when {
        last == null -> true
        !last.answered -> nowMillis - last.atMillis >= RETRY_MILLIS
        else -> PlaceName.metresBetween(last.lat, last.lon, lat, lon) >= MOVED_METRES
    }
}
