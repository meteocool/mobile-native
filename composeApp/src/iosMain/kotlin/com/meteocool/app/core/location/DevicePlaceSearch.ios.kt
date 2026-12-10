package com.meteocool.app.core.location

import com.meteocool.shared.widget.PlaceSearch
import com.meteocool.shared.widget.WidgetPlace
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import platform.CoreLocation.CLGeocoder
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLPlacemark
import kotlin.coroutines.resume

/** Apple's geocoder for choosing widget places. CLGeocoder runs one request at a time, so each call gets its own. */
class DevicePlaceSearch : PlaceSearch {
    @OptIn(ExperimentalForeignApi::class)
    override suspend fun search(query: String): List<WidgetPlace>? {
        val text = query.trim()
        if (text.isEmpty()) return emptyList()
        val placemarks = withTimeoutOrNull(TIMEOUT_MS) {
            suspendCancellableCoroutine<List<*>?> { done ->
                val geocoder = CLGeocoder()
                done.invokeOnCancellation { geocoder.cancelGeocode() }
                geocoder.geocodeAddressString(text) { found, error ->
                    if (done.isActive) done.resume(if (error != null && found == null) null else found.orEmpty())
                }
            }
        } ?: return null
        return placemarks.filterIsInstance<CLPlacemark>().take(PlaceSearch.MAX_RESULTS).mapNotNull { mark ->
            val location = mark.location ?: return@mapNotNull null
            val (lat, lon) = location.coordinate.useContents { latitude to longitude }
            val name = PlaceSearch.label(mark.locality ?: mark.name, mark.administrativeArea, mark.country, fallback = text)
            WidgetPlace(name, lat, lon).takeIf { it.valid() }
        }.distinct()
    }

    override suspend fun nameOf(lat: Double, lon: Double): String? = withTimeoutOrNull(TIMEOUT_MS) {
        suspendCancellableCoroutine { done ->
            val geocoder = CLGeocoder()
            done.invokeOnCancellation { geocoder.cancelGeocode() }
            geocoder.reverseGeocodeLocation(CLLocation(latitude = lat, longitude = lon)) { placemarks, _ ->
                val place = placemarks?.firstOrNull() as? CLPlacemark
                if (done.isActive) done.resume(place?.let { it.locality ?: it.subAdministrativeArea ?: it.administrativeArea })
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 15_000L
    }
}
