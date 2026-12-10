package com.meteocool.app.map.sheet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meteocool.app.core.location.LatLon
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.app.core.location.LocationSwitch
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.forecast.ForecastState
import com.meteocool.shared.forecast.PlaceName
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.timeline.TimelineState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The rain forecast for the reader's place, kept fresh while the sheet is on
 * screen: once a minute, every half minute after a failure, or at once on
 * [retry]. The timeline itself is the shared [TimelineState].
 *
 * Only with the permission and the app's location [switch] on: with the switch off the
 * provider may still hold an old fix, or get fresh ones for Rain Status, and neither is
 * sent for a forecast or a place name.
 */
class ForecastSheetViewModel(
    private val api: MeteocoolApi,
    val timeline: TimelineState,
    val location: LocationProvider,
    val settings: AppSettings,
    private val placeName: PlaceName,
    private val switch: LocationSwitch,
) : ViewModel() {
    /** The place's name from the device's geocoder; null shows "Your location". */
    val place: StateFlow<String?> = placeName.name

    var state by mutableStateOf<ForecastState>(ForecastState.NoLocation)
        private set

    /** Wall clock in seconds, ticking every 30 s. */
    var now by mutableStateOf(nowSeconds())
        private set

    private val retries = Channel<Unit>(Channel.CONFLATED)

    /** The rounded place [state] is about, to tell a move from a permission change. */
    private var forecastPlace: LatLon? = null

    init {
        viewModelScope.launch {
            while (true) {
                now = nowSeconds()
                delay(30.seconds)
            }
        }
        viewModelScope.launch {
            // Only for a fix the reader allowed, with location on in the app; withdrawing either cancels a lookup on its way.
            combine(location.permission, switch.on, location.location) { permission, on, at ->
                (permission == LocationPermission.GRANTED && on) to at
            }
                .distinctUntilChanged()
                .collectLatest { (allowed, at) -> placeName.update(allowed, at?.lat, at?.lon) }
        }
        viewModelScope.launch {
            // About 100 m: a walk across the street needs no new forecast.
            // With the switch off there is no place at all: the state is NoLocation and nothing is asked.
            combine(location.permission, switch.on, location.location) { permission, on, at ->
                val allowed = permission == LocationPermission.GRANTED && on
                allowed to at?.takeIf { allowed }?.rounded()
            }
                .distinctUntilChanged()
                .collectLatest { (allowed, at) ->
                    // A short move keeps the forecast on screen until the new place's arrives.
                    val from = forecastPlace
                    val nearby = at != null && from != null && ForecastState.isNearby(from.lat, from.lon, at.lat, at.lon)
                    state = ForecastState.forLocation(allowed, at != null, nearby, state)
                    forecastPlace = at
                    if (at == null) return@collectLatest
                    while (true) {
                        val forecast = api.forecast(at.lat, at.lon)
                        now = nowSeconds()
                        state = if (forecast != null) state.loaded(forecast, now) else state.failed(now)
                        withTimeoutOrNull(if (forecast != null) 1.minutes else 30.seconds) { retries.receive() }
                    }
                }
        }
    }

    /** Asks for the forecast again now, from the offline line. */
    fun retry() {
        retries.trySend(Unit)
    }

    private fun LatLon.rounded() = LatLon((lat * 1000).roundToInt() / 1000.0, (lon * 1000).roundToInt() / 1000.0)

    private companion object {
        fun nowSeconds() = Clock.System.now().epochSeconds
    }
}
