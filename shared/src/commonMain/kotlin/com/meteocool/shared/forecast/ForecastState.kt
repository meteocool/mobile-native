package com.meteocool.shared.forecast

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
         * The state for the location as it stands: [allowed] and [located].
         * [samePlace] says the place is the one [current] is about: then it
         * keeps [current] when that has a forecast or is fetching one. A new
         * place starts [Loading], as the old place's forecast says nothing
         * about it.
         */
        fun forLocation(allowed: Boolean, located: Boolean, samePlace: Boolean, current: ForecastState): ForecastState = when {
            !allowed -> NoLocation
            !located -> Locating
            samePlace && (current is Loaded || current is Offline || current is Loading) -> current
            else -> Loading
        }
    }
}
