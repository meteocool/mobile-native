package com.meteocool.shared.alerts

import com.meteocool.shared.forecast.PlaceName

/**
 * When to look again whether the place is inside radar coverage, so the notice on
 * the alerts screen follows the user rather than the last background check.
 * Rechecks on a new location fix while alerts are on, once the place has moved
 * [MOVED_METRES] from where it was last checked: coverage changes over tens of
 * kilometres, and a fetch per GPS jitter would be wasted.
 */
object CoverageCheck {
    const val MOVED_METRES = PlaceName.MOVED_METRES

    /** A place where coverage was checked. */
    data class Checked(val lat: Double, val lon: Double)

    fun due(enabled: Boolean, lat: Double, lon: Double, last: Checked?): Boolean = when {
        !enabled -> false
        last == null -> true
        else -> PlaceName.metresBetween(last.lat, last.lon, lat, lon) >= MOVED_METRES
    }
}
