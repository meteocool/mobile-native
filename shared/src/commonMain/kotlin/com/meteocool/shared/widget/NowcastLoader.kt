package com.meteocool.shared.widget

import com.meteocool.shared.api.MeteocoolApi
import kotlin.time.Clock

/** Fetches what a widget shows. Never throws; a failed fetch is [WidgetNowcast.unavailable]. */
class NowcastLoader(private val api: MeteocoolApi) {
    suspend fun load(lat: Double, lon: Double, nowSeconds: Long = Clock.System.now().epochSeconds): WidgetNowcast =
        WidgetNowcast.of(api.forecast(lat, lon), nowSeconds)
}
