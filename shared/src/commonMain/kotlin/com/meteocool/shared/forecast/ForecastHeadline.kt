package com.meteocool.shared.forecast

/**
 * The one line the sheet says about the rain at the reader's place, from
 * [RainForecast.phase]. A level is one of [RainIntensity]'s.
 */
sealed interface ForecastHeadline {
    data class StartsIn(val level: Int, val minutes: Int) : ForecastHeadline
    data class RainingNow(val level: Int) : ForecastHeadline
    data object Dry : ForecastHeadline
    data object Unavailable : ForecastHeadline

    /** The headline in English, e.g. "Heavy rain in 23 min". */
    val text: String
        get() = when (this) {
            is StartsIn -> "${RainIntensity.name(level)} in $minutes min"
            is RainingNow -> "${RainIntensity.name(level)} now"
            Dry -> "No rain expected"
            Unavailable -> "No forecast available"
        }

    companion object {
        /** [maxAgeSeconds] as for [RainForecast.fresh]; null keeps its default. */
        fun of(forecast: RainForecast?, nowSeconds: Long, maxAgeSeconds: Long? = null): ForecastHeadline {
            forecast ?: return Unavailable
            val phase = if (maxAgeSeconds == null) forecast.phase(nowSeconds) else forecast.phase(nowSeconds, maxAgeSeconds)
            val interval = forecast.interval.toLong()
            val episode = when (phase) {
                is RainForecast.Phase.Raining -> (nowSeconds - interval)..(phase.end ?: Long.MAX_VALUE)
                is RainForecast.Phase.Approaching -> phase.arrival..(phase.end ?: Long.MAX_VALUE)
                else -> return if (phase == RainForecast.Phase.Dry) Dry else Unavailable
            }
            val peak = forecast.dbz.indices
                .filter { forecast.at(it) >= episode.first && forecast.at(it) < episode.last }
                .mapNotNull { forecast.dbz[it]?.takeIf(Double::isFinite) }
                .maxOrNull()
            val level = RainIntensity.level(peak) ?: RainIntensity.LIGHT
            return when (phase) {
                is RainForecast.Phase.Approaching -> {
                    val minutes = ((phase.arrival - nowSeconds + 30).floorDiv(60L)).toInt()
                    if (minutes <= 0) RainingNow(level) else StartsIn(level, minutes)
                }
                else -> RainingNow(level)
            }
        }
    }
}
