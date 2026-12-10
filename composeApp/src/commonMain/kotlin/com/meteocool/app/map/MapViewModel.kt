package com.meteocool.app.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meteocool.app.core.location.LatLon
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.shared.api.LightningLayer
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.api.MotionLayer
import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.overlays.OverlayGeoJson
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.timeline.TimelineState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Whether the radar timeline is fresh, coming, or stale. */
sealed interface MapStatus {
    data object Loading : MapStatus

    data object Ready : MapStatus

    /** The first radar request failed: nothing to show yet. */
    data object Error : MapStatus

    /** The latest radar request failed; the map shows what it had at [since] (unix seconds). */
    data class Offline(val since: Long) : MapStatus
}

/**
 * What the map draws, kept fresh at the backend's polling rates while the app is
 * open. Radar frames go into the shared [TimelineState]; a failed request keeps
 * the last good value.
 */
class MapViewModel(
    private val api: MeteocoolApi,
    val timeline: TimelineState,
    val location: LocationProvider,
    val settings: AppSettings,
) : ViewModel() {
    var status by mutableStateOf<MapStatus>(MapStatus.Loading)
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

    private var lastRadarAt: Long? = null
    private var radar: Job? = null

    init {
        viewModelScope.run {
            radar = every(2.minutes) { refreshRadar() }
            every(1.minutes) { api.lightning()?.let { lightning = it } }
            every(3.minutes) { api.storms(EUROPE, nowSeconds())?.let { storms = it } }
            every(3.minutes) { api.mesocyclones()?.let { mesocyclones = it } }
            every(5.minutes) { api.motion()?.let { motion = it } }
            every(30.seconds) { now = nowSeconds() }
            launch {
                location.location.filterNotNull().collectLatest { at ->
                    while (true) {
                        refreshForecast(at)
                        delay(1.minutes)
                    }
                }
            }
        }
    }

    /** Tries the radar again now, from the error or offline banner. */
    fun retry() {
        if (status == MapStatus.Error) status = MapStatus.Loading
        radar?.cancel()
        radar = viewModelScope.every(2.minutes) { refreshRadar() }
    }

    private suspend fun refreshRadar() {
        val frames = api.radarFrames()
        if (frames != null) {
            timeline.setFrames(frames)
            lastRadarAt = nowSeconds()
            status = MapStatus.Ready
        } else {
            status = lastRadarAt?.let { MapStatus.Offline(it) } ?: MapStatus.Error
        }
    }

    private suspend fun refreshForecast(at: LatLon) {
        api.forecast(at.lat, at.lon)?.let { forecast = it }
    }

    private fun CoroutineScope.every(period: Duration, block: suspend () -> Unit) = launch {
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
