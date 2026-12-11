package com.meteocool.app.core.location

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest

/**
 * The app's own location switch: on while the map's locate button is not off. The
 * permission says what the app may do; this says what the reader wants. While it is
 * off the map runs no location updates, the forecast sheet asks for no forecast or
 * place name, and no fix is kept for the widgets.
 *
 * Rain Status and rain alerts do not follow it: each is an opt-in of its own, so they
 * keep using the location while the map's switch is off. Rain Status starts the
 * provider itself while it is open. Alerts use the fix the provider holds (whoever
 * started it), falling back to the platform's last known place.
 */
class LocationSwitch {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun set(on: Boolean) {
        _on.value = on
    }

    /**
     * The fixes of [location] that arrive while the switch is on; none while it is off.
     * Only new ones: the fix [location] already holds when the switch turns on (a state
     * flow replays it) may be old, and is left out.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun fixes(location: StateFlow<LatLon?>): Flow<LatLon> =
        on.flatMapLatest { on -> if (on) location.drop(1).filterNotNull() else emptyFlow() }
}
