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
    /**
     * Rain at or above the threshold starts in [minutes] (0: it is raining now), peaking at [peakDbz].
     * [episodeEnd] is when this rain spell ends, or the end of the forecast when it lasts beyond it;
     * store it as the new `alertedUntil` once the alert is out.
     */
    data class Alert(val minutes: Int, val arrival: Long, val end: Long?, val peakDbz: Double?, val episodeEnd: Long) : RainAlertDecision

    /** Nothing to say. [alertedUntil]: the value to store from now on (null: the next rain may alert). */
    data class Quiet(val alertedUntil: Long?) : RainAlertDecision
}

/**
 * When the on-device monitor alerts. Like the backend: once, when rain at or above
 * the threshold is due within the lead time, and not again for the same rain spell.
 *
 * The monitor remembers when the spell it last alerted for ends (`alertedUntil`).
 * Rain that starts later than that, by more than [SAME_SPELL_GAP], is a new spell and
 * alerts again, so a showery day alerts once per shower. A spell that goes on longer
 * than forecast pushes `alertedUntil` out. A dry forecast forgets it; an unavailable
 * forecast changes nothing, since missing radar never means dry.
 */
object RainAlertRules {
    /** Rain that resumes within this many seconds of the alerted spell's end belongs to that spell: one check interval. */
    const val SAME_SPELL_GAP = 15 * 60L

    fun decide(forecast: RainForecast?, nowSeconds: Long, aheadMinutes: Int, alertedUntil: Long?): RainAlertDecision {
        forecast ?: return RainAlertDecision.Quiet(alertedUntil)
        val (arrival, end) = when (val phase = forecast.phase(nowSeconds)) {
            RainForecast.Phase.Unavailable -> return RainAlertDecision.Quiet(alertedUntil)
            RainForecast.Phase.Dry -> return RainAlertDecision.Quiet(null)
            is RainForecast.Phase.Approaching -> phase.arrival to phase.end
            is RainForecast.Phase.Raining -> nowSeconds to phase.end
        }
        val episodeEnd = end ?: forecastEnd(forecast)
        if (sameSpell(arrival, alertedUntil)) return RainAlertDecision.Quiet(maxOf(alertedUntil!!, episodeEnd))
        val seconds = arrival - nowSeconds
        if (seconds > aheadMinutes * 60L) return RainAlertDecision.Quiet(alertedUntil)
        val from = if (seconds <= 0) nowSeconds - forecast.interval else arrival
        return RainAlertDecision.Alert(minutes(seconds), arrival, end, peak(forecast, from, end), episodeEnd)
    }

    /** Whether rain starting at [start] is still the spell that ended at [alertedUntil]. */
    fun sameSpell(start: Long, alertedUntil: Long?): Boolean =
        alertedUntil != null && start <= alertedUntil + SAME_SPELL_GAP

    /** What happens to an alert the rules raised. */
    enum class Delivery {
        /** Post the notification; the spell counts as alerted. */
        NOTIFY,
        /** Muted: record it as held back; the spell counts as alerted, as the user asked for quiet. */
        HOLD_MUTED,
        /**
         * Notifications are blocked: record it as not delivered, once per spell (`heldUntil`), but
         * leave the spell un-alerted, so it still alerts once notifications are allowed again.
         */
        HOLD_BLOCKED,
        /** Blocked, and this spell is already recorded as not delivered. */
        SKIP,
    }

    fun delivery(alert: RainAlertDecision.Alert, muted: Boolean, notificationsAllowed: Boolean, heldUntil: Long?): Delivery = when {
        muted -> Delivery.HOLD_MUTED
        notificationsAllowed -> Delivery.NOTIFY
        sameSpell(alert.arrival, heldUntil) -> Delivery.SKIP
        else -> Delivery.HOLD_BLOCKED
    }

    private fun forecastEnd(forecast: RainForecast): Long = forecast.at(forecast.dbz.size)

    /** Whole minutes to the rain, rounded; never negative. */
    private fun minutes(seconds: Long): Int = ((seconds + 30).floorDiv(60L)).toInt().coerceAtLeast(0)

    /** The strongest echo of the spell from [from] to [end]. */
    fun peak(forecast: RainForecast, from: Long, end: Long?): Double? = forecast.dbz.indices
        .filter { forecast.at(it) >= from && forecast.at(it) < (end ?: Long.MAX_VALUE) }
        .mapNotNull { forecast.dbz[it]?.takeIf(Double::isFinite) }
        .maxOrNull()
}
