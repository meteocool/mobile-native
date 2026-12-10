package com.meteocool.shared.widget

import com.meteocool.shared.forecast.ForecastHeadline
import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.forecast.RainIntensity

/**
 * What a home-screen widget shows for one place: the sheet's headline, the
 * strongest rain ahead, and one bar per forecast step from now on. Both
 * platforms' widgets draw this; neither works anything out on its own.
 */
data class WidgetNowcast(
    val headline: ForecastHeadline,
    /** One per step from the current one on, at most [MAX_BARS]. Empty when there is no forecast. */
    val bars: List<Bar>,
    /** Epoch seconds of the first bar, and the seconds between bars. */
    val start: Long,
    val interval: Int,
    /** The strongest reflectivity in [bars], or null when it stays dry or there is no forecast. */
    val peakDbz: Double?,
    /** Epoch seconds the data was fetched. */
    val updated: Long,
) {
    /** One forecast step: [height] from 0 (dry) to 1 (extreme), [level] one of [RainIntensity]'s or null when dry. */
    data class Bar(val height: Float, val level: Int?)

    /** The headline's kind as a plain name, for Swift: STARTS_IN, RAINING_NOW, DRY, UNAVAILABLE. */
    val kind: String
        get() = when (headline) {
            is ForecastHeadline.StartsIn -> "STARTS_IN"
            is ForecastHeadline.RainingNow -> "RAINING_NOW"
            ForecastHeadline.Dry -> "DRY"
            ForecastHeadline.Unavailable -> "UNAVAILABLE"
        }

    /** The headline's rain level, or -1 when there is none. */
    val level: Int
        get() = when (val h = headline) {
            is ForecastHeadline.StartsIn -> h.level
            is ForecastHeadline.RainingNow -> h.level
            else -> -1
        }

    /** Minutes until the rain starts, or -1 when it isn't on its way. */
    val minutes: Int
        get() = (headline as? ForecastHeadline.StartsIn)?.minutes ?: -1

    companion object {
        /** Two hours of five-minute steps; more does not fit a small widget. */
        const val MAX_BARS = 24

        private const val FLOOR_DBZ = 5.0
        private const val CEILING_DBZ = 55.0

        fun unavailable(nowSeconds: Long) =
            WidgetNowcast(ForecastHeadline.Unavailable, emptyList(), nowSeconds, 0, null, nowSeconds)

        fun of(forecast: RainForecast?, nowSeconds: Long): WidgetNowcast {
            val headline = ForecastHeadline.of(forecast, nowSeconds)
            if (forecast == null || headline == ForecastHeadline.Unavailable) return unavailable(nowSeconds)
            val from = maxOf(forecast.observed - 1, ((nowSeconds - forecast.start) / forecast.interval).toInt())
                .coerceIn(0, forecast.dbz.lastIndex)
            val values = forecast.dbz.subList(from, minOf(forecast.dbz.size, from + MAX_BARS))
            val bars = values.map { dbz ->
                val level = RainIntensity.level(dbz)
                val height = if (level == null) 0f else
                    (((dbz!! - FLOOR_DBZ) / (CEILING_DBZ - FLOOR_DBZ)).coerceIn(0.08, 1.0)).toFloat()
                Bar(height, level)
            }
            val peak = values.filterNotNull().filter { RainIntensity.level(it) != null }.maxOrNull()
            return WidgetNowcast(headline, bars, forecast.at(from), forecast.interval, peak, nowSeconds)
        }
    }
}
