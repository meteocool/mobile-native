package com.meteocool.shared.forecast

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Where the forecast sheet's forecast for the reader's place stands. The
 * transitions are functions here, so the sheet's view model only feeds in
 * what happened.
 */
sealed interface ForecastState {
    /** Location is not allowed (or not asked yet): nothing to forecast for. */
    data object NoLocation : ForecastState

    /** Allowed, but the device has no position yet. */
    data object Locating : ForecastState

    /** The first forecast for this place is on its way. */
    data object Loading : ForecastState

    data class Loaded(val forecast: RainForecast, val fetchedAt: Long) : ForecastState

    /**
     * The newest request failed, at [since] for the first time in a row. [last]
     * is the forecast from before, which the sheet keeps showing while it is
     * still fresh.
     */
    data class Offline(val last: Loaded?, val since: Long) : ForecastState

    /** The forecast the sheet can show, or null. */
    val shownForecast: RainForecast?
        get() = when (this) {
            is Loaded -> forecast
            is Offline -> last?.forecast
            else -> null
        }

    /** The summary to draw at [nowSeconds], or null with no forecast or one too old to say anything. */
    fun summary(nowSeconds: Long): ForecastSummary? {
        val forecast = shownForecast ?: return null
        if (!forecast.fresh(nowSeconds)) return null
        return ForecastSummary.of(forecast, nowSeconds)
    }

    /** A forecast arrived. */
    fun loaded(forecast: RainForecast, nowSeconds: Long): ForecastState = Loaded(forecast, nowSeconds)

    /** A request failed: keep what there was, and when the failures began. */
    fun failed(nowSeconds: Long): ForecastState = when (this) {
        is Loaded -> Offline(this, nowSeconds)
        is Offline -> this
        else -> Offline(null, nowSeconds)
    }

    companion object {
        /**
         * How far the reader can move with the old forecast still on screen while
         * the new place's forecast loads. Rain a few kilometres away is close enough
         * to bridge a refetch, and a walk or a drive never blanks the chart.
         */
        const val NEARBY_METRES = 5_000.0

        /**
         * The state for the location as it stands: [allowed] and [located].
         * [nearby] says the place is the one [current] is about, or close to it
         * (see [isNearby]): then it keeps [current] when that has a forecast or is
         * fetching one, and the next forecast replaces it. A place further away
         * starts [Loading], as the old place's forecast says nothing about it.
         */
        fun forLocation(allowed: Boolean, located: Boolean, nearby: Boolean, current: ForecastState): ForecastState = when {
            !allowed -> NoLocation
            !located -> Locating
            nearby && (current is Loaded || current is Offline || current is Loading) -> current
            else -> Loading
        }

        /** Whether two places are within [NEARBY_METRES] of each other. */
        fun isNearby(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Boolean {
            val toRadians = PI / 180
            val x = (lon2 - lon1) * toRadians * cos((lat1 + lat2) / 2 * toRadians)
            val y = (lat2 - lat1) * toRadians
            return sqrt(x * x + y * y) * EARTH_RADIUS_METRES <= NEARBY_METRES
        }

        private const val EARTH_RADIUS_METRES = 6_371_000.0
    }
}
