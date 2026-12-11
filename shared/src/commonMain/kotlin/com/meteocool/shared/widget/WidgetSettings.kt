package com.meteocool.shared.widget

import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.api.Backend
import com.meteocool.shared.api.BackendEnvironment
import com.meteocool.shared.settings.SettingKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs

/**
 * The place the widgets show: the last position the app or a widget saw. The
 * app saves every fix here, so a widget has a place even when the system
 * gives a background process no location.
 */
object WidgetSettings {
    val LAT = SettingKey.double("widget.location.lat", Double.NaN)
    val LON = SettingKey.double("widget.location.lon", Double.NaN)
    val TIME = SettingKey.long("widget.location.time", 0L)

    /** Older fixes are not shown as "your location": after a day the user has likely moved. */
    const val MAX_AGE_SECONDS = 24 * 60 * 60L

    fun save(settings: AppSettings, lat: Double, lon: Double, nowSeconds: Long) {
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return
        settings[LAT] = lat
        settings[LON] = lon
        settings[TIME] = nowSeconds
    }

    /** The saved place as (lat, lon), or null when there is none or it is older than [MAX_AGE_SECONDS]. */
    fun lastFix(settings: AppSettings, nowSeconds: Long): Pair<Double, Double>? {
        val lat = settings[LAT]
        val lon = settings[LON]
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (nowSeconds - settings[TIME] !in 0..MAX_AGE_SECONDS) return null
        return lat to lon
    }

    /** The last forecast that loaded, as JSON [CachedForecast], so a widget offline can show it with its own time. */
    val CACHE = SettingKey.string("widget.cache.forecast", "")

    /** A cached forecast only counts for roughly the same place: about 2 km. */
    private const val CACHE_RADIUS_DEGREES = 0.02

    /** After the two hours a forecast covers, a cached one has nothing left to say. */
    const val CACHE_MAX_AGE_SECONDS = 2 * 60 * 60L

    @Serializable
    internal data class CachedForecast(
        val lat: Double,
        val lon: Double,
        val fetched: Long,
        val forecast: RainForecast,
        /** The [BackendEnvironment] it came from; entries from before the tag came from production. */
        val backend: String = BackendEnvironment.PRODUCTION.name,
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun cache(settings: AppSettings, lat: Double, lon: Double, fetched: Long, forecast: RainForecast) {
        settings[CACHE] = json.encodeToString(CachedForecast.serializer(), CachedForecast(lat, lon, fetched, forecast, Backend.current.name))
    }

    /** Drops the cached forecast, as when the app switches its backend environment. */
    fun clearCache(settings: AppSettings) = settings.reset(CACHE)

    /**
     * The cached forecast for [lat], [lon] and the time it was fetched, or null when there is none that fits.
     * An entry from another [BackendEnvironment] never fits: the iOS app and its widget extension share
     * this cache from separate processes, which can run on different environments for a while.
     */
    fun cached(settings: AppSettings, lat: Double, lon: Double, nowSeconds: Long): Pair<RainForecast, Long>? {
        val cached = runCatching { json.decodeFromString(CachedForecast.serializer(), settings[CACHE]) }.getOrNull()
            ?: return null
        if (cached.backend != Backend.current.name) return null
        if (abs(cached.lat - lat) > CACHE_RADIUS_DEGREES || abs(cached.lon - lon) > CACHE_RADIUS_DEGREES) return null
        if (nowSeconds - cached.fetched !in 0..CACHE_MAX_AGE_SECONDS) return null
        return cached.forecast to cached.fetched
    }
}
