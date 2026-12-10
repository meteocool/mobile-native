package com.meteocool.app.core.location

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import com.meteocool.shared.widget.PlaceSearch
import com.meteocool.shared.widget.WidgetPlace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/** The system's geocoder for choosing widget places; answers null throughout on a device without one. */
class DevicePlaceSearch(private val context: Context) : PlaceSearch {
    private val geocoder get() = if (Geocoder.isPresent()) Geocoder(context, Locale.getDefault()) else null

    override suspend fun search(query: String): List<WidgetPlace>? {
        val text = query.trim()
        if (text.isEmpty()) return emptyList()
        val geocoder = geocoder ?: return null
        val addresses = withTimeoutOrNull(TIMEOUT_MS) { geocoder.byName(text) } ?: return null
        return addresses.mapNotNull { address ->
            if (!address.hasLatitude() || !address.hasLongitude()) return@mapNotNull null
            val name = PlaceSearch.label(address.locality ?: address.featureName, address.adminArea, address.countryName, fallback = text)
            WidgetPlace(name, address.latitude, address.longitude).takeIf { it.valid() }
        }.distinct()
    }

    override suspend fun nameOf(lat: Double, lon: Double): String? {
        val geocoder = geocoder ?: return null
        return withTimeoutOrNull(TIMEOUT_MS) { geocoder.byPosition(lat, lon) }
            ?.let { it.locality ?: it.subAdminArea ?: it.adminArea }
    }

    private suspend fun Geocoder.byName(text: String): List<Address>? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { done ->
                getFromLocationName(
                    text, PlaceSearch.MAX_RESULTS,
                    object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) { if (done.isActive) done.resume(addresses) }
                        override fun onError(errorMessage: String?) { if (done.isActive) done.resume(null) }
                    },
                )
            }
        } else {
            withContext(Dispatchers.IO) {
                @Suppress("DEPRECATION")
                runCatching { getFromLocationName(text, PlaceSearch.MAX_RESULTS) }.getOrNull()
            }
        }

    private suspend fun Geocoder.byPosition(lat: Double, lon: Double): Address? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { done ->
                getFromLocation(
                    lat, lon, 1,
                    object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) { if (done.isActive) done.resume(addresses.firstOrNull()) }
                        override fun onError(errorMessage: String?) { if (done.isActive) done.resume(null) }
                    },
                )
            }
        } else {
            withContext(Dispatchers.IO) {
                @Suppress("DEPRECATION")
                runCatching { getFromLocation(lat, lon, 1)?.firstOrNull() }.getOrNull()
            }
        }

    private companion object {
        const val TIMEOUT_MS = 15_000L
    }
}
