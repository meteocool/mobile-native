package com.meteocool.app.core.location

import com.meteocool.shared.forecast.ReverseGeocoder
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.CoreLocation.CLGeocoder
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLPlacemark
import kotlin.coroutines.resume

/** The system's geocoder (Apple's); one request at a time, as CLGeocoder allows. */
fun deviceGeocoder(): ReverseGeocoder {
    val geocoder = CLGeocoder()
    return ReverseGeocoder { lat, lon ->
        suspendCancellableCoroutine { done ->
            done.invokeOnCancellation { geocoder.cancelGeocode() }
            geocoder.reverseGeocodeLocation(CLLocation(latitude = lat, longitude = lon)) { placemarks, _ ->
                val place = placemarks?.firstOrNull() as? CLPlacemark
                done.resume(place?.let { it.locality ?: it.subAdministrativeArea ?: it.administrativeArea })
            }
        }
    }
}
