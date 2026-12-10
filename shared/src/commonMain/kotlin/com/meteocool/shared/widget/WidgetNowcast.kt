package com.meteocool.shared.widget

import com.meteocool.shared.forecast.ForecastChart
import com.meteocool.shared.forecast.ForecastHeadline
import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.forecast.RainIntensity
import kotlin.math.sin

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
    /**
     * Epoch seconds the data was fetched, or null when there is none. A cached nowcast
     * keeps the time of its fetch, so the widget never claims a failed fetch as fresh.
     */
    val updated: Long?,
) {
    /**
     * One forecast step: [height] from 0 (dry) to 1 (extreme), [level] one of
     * [RainIntensity]'s or null when dry, [dbz] the raw value and whether it is
     * [forecast] rather than observed, for [colours].
     */
    data class Bar(val height: Float, val level: Int?, val dbz: Double? = null, val forecast: Boolean = false)

    enum class Kind { STARTS_IN, RAINING_NOW, DRY, UNAVAILABLE }

    val kind: Kind
        get() = when (headline) {
            is ForecastHeadline.StartsIn -> Kind.STARTS_IN
            is ForecastHeadline.RainingNow -> Kind.RAINING_NOW
            ForecastHeadline.Dry -> Kind.DRY
            ForecastHeadline.Unavailable -> Kind.UNAVAILABLE
        }

    /**
     * Each bar's ARGB colour in the radar [palette], as the map and the forecast chart draw it; null where
     * the bar is dry (no [Bar.level]), so a flat bar is drawn in the widget's empty-bar grey.
     */
    fun colours(palette: String): List<Int?> =
        bars.map { if (it.level == null) null else ForecastChart.barColour(it.dbz, palette, it.forecast) }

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
            WidgetNowcast(ForecastHeadline.Unavailable, emptyList(), nowSeconds, 0, null, null)

        /** Made-up rain arriving in 20 minutes, for the widget gallery, which must not wait on the network. */
        fun sample(nowSeconds: Long): WidgetNowcast {
            val dbz = List(MAX_BARS) { i -> if (i < 4) 0.0 else 20.0 + 25.0 * sin((i - 4) / 6.0).coerceAtLeast(0.2) }
            val forecast = RainForecast(nowSeconds - 300, 300, listOf<Double?>(0.0, 0.0) + dbz, observed = 2, threshold = 20.0)
            return of(forecast, nowSeconds)
        }

        /**
         * The nowcast at [nowSeconds]. [maxAgeSeconds] lets an older forecast through, as for
         * [RainForecast.fresh]; null keeps the default freshness.
         */
        fun of(forecast: RainForecast?, nowSeconds: Long, maxAgeSeconds: Long? = null): WidgetNowcast {
            val headline = ForecastHeadline.of(forecast, nowSeconds, maxAgeSeconds)
            if (forecast == null || headline == ForecastHeadline.Unavailable) return unavailable(nowSeconds)
            val from = maxOf(forecast.observed - 1, ((nowSeconds - forecast.start) / forecast.interval).toInt())
                .coerceIn(0, forecast.dbz.lastIndex)
            val values = forecast.dbz.subList(from, minOf(forecast.dbz.size, from + MAX_BARS))
            val bars = values.mapIndexed { i, dbz ->
                val level = RainIntensity.level(dbz)
                val height = if (level == null) 0f else
                    (((dbz!! - FLOOR_DBZ) / (CEILING_DBZ - FLOOR_DBZ)).coerceIn(0.08, 1.0)).toFloat()
                Bar(height, level, dbz, forecast = from + i >= forecast.observed)
            }
            val peak = values.filterNotNull().filter { RainIntensity.level(it) != null }.maxOrNull()
            return WidgetNowcast(headline, bars, forecast.at(from), forecast.interval, peak, nowSeconds)
        }
    }
}
