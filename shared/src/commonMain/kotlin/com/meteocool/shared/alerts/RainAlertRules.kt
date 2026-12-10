package com.meteocool.shared.alerts

import com.meteocool.shared.forecast.RainForecast

/**
 * The alert settings both apps offer, with the backend's limits: the intensity
 * threshold is one of five reflectivities, the lead time 5..45 minutes in steps of 5.
 */
object AlertThresholds {
    /** Drizzle, light rain, rain, intense rain, heavy rain. */
    val INTENSITIES = listOf(14, 20, 26, 36, 41)
    const val DEFAULT_INTENSITY = 20
    val AHEAD_MINUTES = (5..45 step 5).toList()
    const val DEFAULT_AHEAD = 15

    fun clampIntensity(dbz: Int): Int = if (dbz in INTENSITIES) dbz else DEFAULT_INTENSITY

    fun clampAhead(minutes: Int): Int = (minutes.coerceIn(5, 45) / 5) * 5
}

/** What a monitor check found: an alert to raise, or nothing. */
sealed interface RainAlertDecision {
    /** Rain at or above the threshold starts in [minutes] (0: it is raining now), peaking at [peakDbz]. */
    data class Alert(val minutes: Int, val arrival: Long, val end: Long?, val peakDbz: Double?) : RainAlertDecision

    /** Nothing to say. [rearm]: the forecast is dry, so the next rain may alert again. */
    data class Quiet(val rearm: Boolean) : RainAlertDecision
}

/**
 * When the on-device monitor alerts. Like the backend: once, when rain at or above
 * the threshold is due within the lead time, and not again for the same rain spell.
 * The monitor is armed until it alerts and is re-armed only by a dry forecast; an
 * unavailable forecast changes nothing, since missing radar never means dry.
 */
object RainAlertRules {

    fun decide(forecast: RainForecast?, nowSeconds: Long, aheadMinutes: Int, armed: Boolean): RainAlertDecision {
        forecast ?: return RainAlertDecision.Quiet(rearm = false)
        return when (val phase = forecast.phase(nowSeconds)) {
            RainForecast.Phase.Unavailable -> RainAlertDecision.Quiet(rearm = false)
            RainForecast.Phase.Dry -> RainAlertDecision.Quiet(rearm = true)
            is RainForecast.Phase.Approaching -> {
                val seconds = phase.arrival - nowSeconds
                if (!armed || seconds > aheadMinutes * 60L) {
                    RainAlertDecision.Quiet(rearm = false)
                } else {
                    RainAlertDecision.Alert(minutes(seconds), phase.arrival, phase.end, peak(forecast, phase.arrival, phase.end))
                }
            }
            is RainForecast.Phase.Raining ->
                if (!armed) RainAlertDecision.Quiet(rearm = false)
                else RainAlertDecision.Alert(0, nowSeconds, phase.end, peak(forecast, nowSeconds - forecast.interval, phase.end))
        }
    }

    /** Whole minutes to the rain, rounded; never negative. */
    private fun minutes(seconds: Long): Int = ((seconds + 30).floorDiv(60L)).toInt().coerceAtLeast(0)

    /** The strongest echo of the spell from [from] to [end]. */
    fun peak(forecast: RainForecast, from: Long, end: Long?): Double? = forecast.dbz.indices
        .filter { forecast.at(it) >= from && forecast.at(it) < (end ?: Long.MAX_VALUE) }
        .mapNotNull { forecast.dbz[it]?.takeIf(Double::isFinite) }
        .maxOrNull()
}
