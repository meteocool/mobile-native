package com.meteocool.app.core.location

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.StateFlow

data class LatLon(val lat: Double, val lon: Double)

enum class LocationPermission {
    /** Not asked yet, or the system will still show its dialog. */
    UNDECIDED,
    GRANTED,
    DENIED,
}

/**
 * The device's position, shared by every feature that needs it (the map's dot,
 * the rain forecast, alerts for the current place). One instance lives in Koin.
 *
 * Updates run between [start] and [stop]; callers that only want the permission
 * state don't need to start it.
 */
interface LocationProvider {
    val permission: StateFlow<LocationPermission>

    /** The newest known position, or null while it is unknown or not allowed. */
    val location: StateFlow<LatLon?>

    fun start()

    fun stop()

    /** Re-reads the permission, after the system dialog or a trip to the system settings. */
    fun refreshPermission()
}

/**
 * Returns a function that shows the system's location permission dialog and
 * feeds the answer back into [provider].
 */
@Composable
expect fun rememberLocationPermissionRequest(provider: LocationProvider): () -> Unit
