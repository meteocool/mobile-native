package com.meteocool.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLLocationAccuracyHundredMeters
import platform.darwin.NSObject

@Composable
actual fun rememberUserLocation(): LatLon? {
    var location by remember { mutableStateOf<LatLon?>(null) }
    // CLLocationManager holds its delegate weakly; remember keeps it alive.
    val delegate = remember { LocationDelegate { location = it } }
    DisposableEffect(delegate) {
        val manager = CLLocationManager()
        manager.delegate = delegate
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.distanceFilter = 50.0
        manager.requestWhenInUseAuthorization()
        manager.startUpdatingLocation()
        onDispose {
            manager.stopUpdatingLocation()
            manager.delegate = null
        }
    }
    return location
}

@OptIn(ExperimentalForeignApi::class)
private class LocationDelegate(private val onLocation: (LatLon) -> Unit) : NSObject(), CLLocationManagerDelegateProtocol {
    override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
        val last = didUpdateLocations.lastOrNull() as? CLLocation ?: return
        last.coordinate.useContents { onLocation(LatLon(latitude, longitude)) }
    }

    override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) {
        val status = manager.authorizationStatus
        if (status == kCLAuthorizationStatusAuthorizedWhenInUse || status == kCLAuthorizationStatusAuthorizedAlways) {
            manager.startUpdatingLocation()
        }
    }
}
