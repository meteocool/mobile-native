package com.meteocool.app.map.sheet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meteocool.app.core.location.LatLon
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.forecast.ForecastState
import com.meteocool.shared.forecast.PlaceName
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.timeline.TimelineState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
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
 */
class ForecastSheetViewModel(
    private val api: MeteocoolApi,
    val timeline: TimelineState,
    val location: LocationProvider,
    val settings: AppSettings,
    private val placeName: PlaceName,
) : ViewModel() {
    /** The place's name from the device's geocoder; null shows "Your location". */
    val place: StateFlow<String?> = placeName.name

    var state by mutableStateOf<ForecastState>(ForecastState.NoLocation)
        private set

    /** Wall clock in seconds, ticking every 30 s. */
    var now by mutableStateOf(nowSeconds())
        private set

    private val retries = Channel<Unit>(Channel.CONFLATED)

    /**
     * Location is on in the app (the map's locate button is not off). Off until the map
     * says otherwise: the provider keeps its last fix after stop, so a fix alone is no consent.
     */
    private val locationOn = MutableStateFlow(false)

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
            combine(location.permission, locationOn, location.location) { permission, on, at ->
                (permission == LocationPermission.GRANTED && on) to at
            }
                .distinctUntilChanged()
                .collectLatest { (allowed, at) -> placeName.update(allowed, at?.lat, at?.lon) }
        }
        viewModelScope.launch {
            // About 100 m: a walk across the street needs no new forecast.
            combine(location.permission, location.location) { permission, at -> permission to at?.rounded() }
                .distinctUntilChanged()
                .collectLatest { (permission, at) ->
                    val samePlace = at != null && at == forecastPlace
                    state = ForecastState.forLocation(permission == LocationPermission.GRANTED, at != null, samePlace, state)
                    forecastPlace = at
                    if (at == null || permission != LocationPermission.GRANTED) return@collectLatest
                    while (true) {
                        val forecast = api.forecast(at.lat, at.lon)
                        now = nowSeconds()
                        state = if (forecast != null) state.loaded(forecast, now) else state.failed(now)
                        withTimeoutOrNull(if (forecast != null) 1.minutes else 30.seconds) { retries.receive() }
                    }
                }
        }
    }

    /** Whether location is on in the app; off forgets the place's name and drops one on its way. */
    fun setLocationOn(on: Boolean) {
        if (!on) placeName.clear()
        locationOn.value = on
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
