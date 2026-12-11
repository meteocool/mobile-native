package com.meteocool.shared.widget

import com.meteocool.shared.forecast.ForecastChart
import com.meteocool.shared.forecast.RainForecast

/**
 * What a configured widget shows for one place: a one-line summary with absolute
 * times, the bars of its chart or the arcs of its dial, and the time of the newest
 * observation. Both platforms draw this; neither works anything out on its own.
 */
data class WidgetForecast(
    val summary: Summary,
    /** The chart's steps over the widget's range, oldest first. */
    val chart: List<Step>,
    /** The dial's steps, five minutes each, from the newest observation on. */
    val dial: List<Step>,
    /** Epoch seconds of the newest observation: the "as of" time. */
    val asOf: Long,
) {
    sealed interface Summary {
        /** Raining now; it stops at [end] (epoch seconds), or not within the forecast when null. */
        data class RainUntil(val end: Long?) : Summary

        data class RainFrom(val start: Long) : Summary

        data class DryThrough(val end: Long) : Summary

        data object Unavailable : Summary
    }

    /** One five-minute step: [dbz] null for no data, [strong] at or above the widget's threshold. */
    data class Step(val time: Long, val dbz: Double?, val forecast: Boolean, val strong: Boolean) {
        /** ARGB in the radar [palette], or null for dry or no data. */
        fun colour(palette: String): Int? =
            if (dbz == null || dbz < DRY_DBZ) null else ForecastChart.barColour(dbz, palette, forecast)
    }

    companion object {
        /** Below this the chart draws nothing: the radar's noise floor. */
        const val DRY_DBZ = 5.0

        /**
         * The forecast for one place at [nowSeconds], or null when [forecast] is missing or says
         * nothing about now, so the widget shows "unavailable" rather than old weather.
         */
        fun of(forecast: RainForecast?, nowSeconds: Long, range: WidgetRange, dialHours: Int): WidgetForecast? {
            if (forecast == null) return null
            val summary = when (val phase = forecast.phase(nowSeconds)) {
                is RainForecast.Phase.Raining -> Summary.RainUntil(phase.end)
                is RainForecast.Phase.Approaching -> Summary.RainFrom(phase.arrival)
                RainForecast.Phase.Dry -> Summary.DryThrough(forecast.at(forecast.dbz.lastIndex))
                RainForecast.Phase.Unavailable -> return null
            }
            fun step(i: Int) = forecast.dbz[i].let { dbz ->
                Step(forecast.at(i), dbz, i >= forecast.observed, dbz != null && dbz >= forecast.threshold)
            }
            val from = maxOf(0, forecast.observed - range.past)
            val to = minOf(forecast.dbz.size, forecast.observed + range.ahead)
            val chart = (from until to).map(::step)
            val dial = (0 until dialHours * 12).map { offset ->
                val i = forecast.observed - 1 + offset
                if (i < forecast.dbz.size) step(i) else Step(forecast.at(i), null, true, false)
            }
            return WidgetForecast(summary, chart, dial, forecast.at(forecast.observed - 1))
        }

        /** Made-up rain arriving in 20 minutes, for previews that must not wait on the network. */
        fun sample(nowSeconds: Long, range: WidgetRange = WidgetRange.TWO_HOURS, dialHours: Int = 1): WidgetForecast {
            val start = nowSeconds / 300 * 300 - 6 * 300
            val dbz = List(31) { i -> if (i < 10) 0.0 else minOf(45.0, 15.0 + 3.0 * (i - 10)) }
            val forecast = RainForecast(start, 300, dbz, observed = 7, threshold = 20.0)
            return of(forecast, nowSeconds, range, dialHours)!!
        }
    }
}

/** The radar map image the Radar and Forecast widgets show, rendered by the backend. */
object WidgetMap {
    /**
     * The URL of a map centred on [lat], [lon] at [zoom], [wide] (2:1) or square, in the
     * radar [palette], without the logo. [api] is the API host without a trailing slash.
     */
    fun url(api: String, lat: Double, lon: Double, zoom: Double, wide: Boolean, palette: String): String =
        "$api/v3/preview/og.png?latLonZ=${fixed(lat)},${fixed(lon)},$zoom" +
            "&aspectRatio=${if (wide) "wide" else "square"}&logo=false&colormap=$palette"

    /** The most the app downloads for one map; the backend's are well under 2 MB. */
    const val MAX_BYTES = 4 * 1024 * 1024

    private fun fixed(value: Double): String {
        val scaled = kotlin.math.round(value * 10_000).toLong()
        val sign = if (scaled < 0) "-" else ""
        val abs = kotlin.math.abs(scaled)
        return "$sign${abs / 10_000}.${(abs % 10_000).toString().padStart(4, '0')}"
    }
}
