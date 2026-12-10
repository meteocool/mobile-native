package com.meteocool.shared.widget

import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.settings.AppSettings
import kotlin.time.Clock

/**
 * Fetches what a widget shows. Never throws. A forecast that loads is cached; when
 * the next fetch fails, the widget shows the cached one as it was at its own fetch
 * time, and only without a usable cache [WidgetNowcast.unavailable].
 */
class NowcastLoader(private val api: MeteocoolApi, private val settings: AppSettings) {
    suspend fun load(lat: Double, lon: Double, nowSeconds: Long = Clock.System.now().epochSeconds): WidgetNowcast {
        val forecast = api.forecast(lat, lon)
        val fresh = WidgetNowcast.of(forecast, nowSeconds)
        if (forecast != null && fresh.kind != WidgetNowcast.Kind.UNAVAILABLE) {
            WidgetSettings.cache(settings, lat, lon, nowSeconds, forecast)
            return fresh
        }
        return cached(lat, lon, nowSeconds) ?: fresh
    }

    /** The cached nowcast for [lat], [lon], as of its fetch, without the network; null when there is none. */
    fun cached(lat: Double, lon: Double, nowSeconds: Long = Clock.System.now().epochSeconds): WidgetNowcast? {
        val (forecast, fetched) = WidgetSettings.cached(settings, lat, lon, nowSeconds) ?: return null
        return WidgetNowcast.of(forecast, fetched).takeIf { it.kind != WidgetNowcast.Kind.UNAVAILABLE }
    }
}
