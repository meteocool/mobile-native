package com.meteocool.app.core.location

import androidx.compose.runtime.Composable
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import platform.CoreLocation.CLAuthorizationStatus
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLLocationAccuracyHundredMeters
import platform.darwin.NSObject

class IosLocationProvider : LocationProvider {
    private val manager = CLLocationManager()

    // CLLocationManager holds its delegate weakly; this field keeps it alive.
    private val delegate = Delegate()
    private var started = false

    private val _permission = MutableStateFlow(manager.authorizationStatus.toPermission())
    override val permission: StateFlow<LocationPermission> = _permission.asStateFlow()

    private val _location = MutableStateFlow<LatLon?>(null)
    override val location: StateFlow<LatLon?> = _location.asStateFlow()

    init {
        manager.delegate = delegate
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.distanceFilter = 50.0
    }

    override fun start() {
        started = true
        if (_permission.value == LocationPermission.GRANTED) manager.startUpdatingLocation()
    }

    override fun stop() {
        started = false
        manager.stopUpdatingLocation()
    }

    override fun refreshPermission() {
        _permission.value = manager.authorizationStatus.toPermission()
        if (started && _permission.value == LocationPermission.GRANTED) manager.startUpdatingLocation()
    }

    fun requestPermission() = manager.requestWhenInUseAuthorization()

    @OptIn(ExperimentalForeignApi::class)
    private inner class Delegate : NSObject(), CLLocationManagerDelegateProtocol {
        override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
            val last = didUpdateLocations.lastOrNull() as? CLLocation ?: return
            last.coordinate.useContents { _location.value = LatLon(latitude, longitude) }
        }

        override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) = refreshPermission()
    }
}

private fun CLAuthorizationStatus.toPermission() = when (this) {
    kCLAuthorizationStatusAuthorizedWhenInUse, kCLAuthorizationStatusAuthorizedAlways -> LocationPermission.GRANTED
    kCLAuthorizationStatusNotDetermined -> LocationPermission.UNDECIDED
    else -> LocationPermission.DENIED
}

@Composable
actual fun rememberLocationPermissionRequest(provider: LocationProvider): () -> Unit =
    { (provider as? IosLocationProvider)?.requestPermission() }
