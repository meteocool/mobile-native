package com.meteocool.shared.alerts

import com.meteocool.shared.forecast.RainForecast
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Muted alerts, as the Android and iOS apps offer them: for a day, for a week, or
 * until the rain is over. [until] is epoch seconds, the backend's `pausedUntil`.
 */
@Serializable
data class AlertMute(
    val length: Length,
    val until: Long,
    /** For [Length.RAIN]: the rain had already begun when it was muted. */
    val rainBegan: Boolean = false,
) {
    enum class Length { DAY, WEEK, RAIN }

    fun isActive(nowSeconds: Long): Boolean = until > nowSeconds

    /**
     * A rain mute moves with the forecast: it ends once the rain it was set for is over
     * (or never came), and its end follows the forecast meanwhile. Other mutes stay.
     */
    fun following(forecast: RainForecast, nowSeconds: Long): AlertMute? {
        if (length != Length.RAIN) return this
        return when (forecast.phase(nowSeconds)) {
            RainForecast.Phase.Unavailable -> this
            RainForecast.Phase.Dry -> null
            is RainForecast.Phase.Approaching -> if (rainBegan) null else rain(forecast, nowSeconds)
            is RainForecast.Phase.Raining -> rain(forecast, nowSeconds)
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Muted for [days] (1 or 7) from [nowSeconds]. */
        fun timed(days: Int, nowSeconds: Long): AlertMute {
            require(days == 1 || days == 7)
            return AlertMute(if (days == 1) Length.DAY else Length.WEEK, nowSeconds + days * 24L * 3600)
        }

        /** Muted through the current or next rain spell; null when the forecast shows none. */
        fun rain(forecast: RainForecast, nowSeconds: Long): AlertMute? = when (val phase = forecast.phase(nowSeconds)) {
            is RainForecast.Phase.Raining -> AlertMute(Length.RAIN, phase.end ?: forecast.at(forecast.dbz.size), true)
            is RainForecast.Phase.Approaching -> AlertMute(Length.RAIN, phase.end ?: forecast.at(forecast.dbz.size))
            else -> null
        }

        /** The stored mute if it is still running. */
        fun active(stored: String, nowSeconds: Long): AlertMute? = decode(stored)?.takeIf { it.isActive(nowSeconds) }

        fun decode(text: String): AlertMute? = try {
            if (text.isBlank()) null else json.decodeFromString(serializer(), text)
        } catch (e: IllegalArgumentException) {
            null
        }

        fun encode(mute: AlertMute?): String = mute?.let { json.encodeToString(serializer(), it) } ?: ""
    }
}
