package com.meteocool.app.core.location

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest

/**
 * The app's own location switch: on while the map's locate button is not off. The
 * permission says what the app may do; this says what the reader wants. While it is
 * off the map runs no location updates and no fix is kept for the widgets.
 */
class LocationSwitch {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun set(on: Boolean) {
        _on.value = on
    }

    /** The fixes of [location] that arrive while the switch is on; none while it is off. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun fixes(location: Flow<LatLon?>): Flow<LatLon> =
        on.flatMapLatest { on -> if (on) location.filterNotNull() else emptyFlow() }
}
