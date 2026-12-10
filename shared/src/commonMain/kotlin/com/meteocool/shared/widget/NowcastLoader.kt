package com.meteocool.shared.widget

import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.settings.AppSettings
import kotlin.time.Clock

/**
 * Fetches what a widget shows. Never throws. A forecast that loads is cached; when
 * the next fetch fails, the widget shows the cached one as of now, stamped with its
 * fetch time, until its forecast window runs out; after that, or without a cache,
 * [WidgetNowcast.unavailable].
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

    /**
     * The cached forecast for [lat], [lon] read as of [nowSeconds], with [WidgetNowcast.updated] at its
     * fetch, without the network. Null when there is none or its forecast no longer reaches past now.
     */
    fun cached(lat: Double, lon: Double, nowSeconds: Long = Clock.System.now().epochSeconds): WidgetNowcast? {
        val (forecast, fetched) = WidgetSettings.cached(settings, lat, lon, nowSeconds) ?: return null
        // Old observations are expected here; the cache's own age limit and the window bound it instead.
        return WidgetNowcast.of(forecast, nowSeconds, maxAgeSeconds = Long.MAX_VALUE)
            .takeIf { it.kind != WidgetNowcast.Kind.UNAVAILABLE }
            ?.copy(updated = fetched)
    }
}
