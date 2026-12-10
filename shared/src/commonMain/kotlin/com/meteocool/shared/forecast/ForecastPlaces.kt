package com.meteocool.shared.forecast

/**
 * The place the shown forecast is for, to tell a short move from a long one.
 *
 * It changes only when a forecast for a place arrives, not with each fix on the
 * way. Measured from the newest fix instead, a drive on a slow network would
 * creep any distance in steps under [ForecastState.NEARBY_METRES]: each fix
 * cancels the fetch for the one before, and the forecast for a place far behind
 * would stay on screen.
 */
class ForecastPlaces {
    private var shown: Pair<Double, Double>? = null

    /**
     * The state once the reader's place is [lat]/[lon] (null: no fix), with
     * location [allowed] or not. See [ForecastState.forLocation].
     */
    fun moved(allowed: Boolean, lat: Double?, lon: Double?, current: ForecastState): ForecastState {
        val from = shown
        val nearby = lat != null && lon != null && from != null &&
            ForecastState.isNearby(from.first, from.second, lat, lon)
        val next = ForecastState.forLocation(allowed, lat != null && lon != null, nearby, current)
        if (next.shownForecast == null) shown = null
        return next
    }

    /** A forecast for [lat]/[lon] arrived and is now the one shown. */
    fun loaded(lat: Double, lon: Double) {
        shown = lat to lon
    }
}
