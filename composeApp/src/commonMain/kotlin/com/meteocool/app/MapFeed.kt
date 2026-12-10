package com.meteocool.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.meteocool.shared.api.LightningLayer
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.api.MotionLayer
import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.overlays.OverlayGeoJson
import com.meteocool.shared.radar.RadarFrames
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * What the map draws, kept fresh by [run] at the native map's polling rates.
 * A failed request keeps the last good value.
 */
class MapFeed(private val api: MeteocoolApi) {
    var frames by mutableStateOf(RadarFrames.EMPTY)
        private set
    var lightning by mutableStateOf<LightningLayer?>(null)
        private set
    var motion by mutableStateOf<MotionLayer?>(null)
        private set
    var storms by mutableStateOf(OverlayGeoJson.EMPTY)
        private set
    var mesocyclones by mutableStateOf(OverlayGeoJson.EMPTY)
        private set
    var forecast by mutableStateOf<RainForecast?>(null)
        private set

    /** Wall clock in seconds, ticking every 30 s, for ages and the nowcast. */
    var now by mutableStateOf(nowSeconds())
        private set

    suspend fun run() = coroutineScope {
        every(2.minutes) { api.radarFrames()?.let { frames = it } }
        every(1.minutes) { api.lightning()?.let { lightning = it } }
        every(3.minutes) { api.storms(EUROPE, nowSeconds())?.let { storms = it } }
        every(3.minutes) { api.mesocyclones()?.let { mesocyclones = it } }
        every(5.minutes) { api.motion()?.let { motion = it } }
        every(30.seconds) { now = nowSeconds() }
    }

    suspend fun refreshForecast(at: LatLon) {
        api.forecast(at.lat, at.lon)?.let { forecast = it }
    }

    private fun kotlinx.coroutines.CoroutineScope.every(period: Duration, block: suspend () -> Unit) = launch {
        while (true) {
            block()
            delay(period)
        }
    }

    companion object {
        /** West, south, east, north: the area storms are asked for. */
        val EUROPE = doubleArrayOf(-25.0, 30.0, 45.0, 72.0)

        fun nowSeconds() = Clock.System.now().epochSeconds
    }
}
