package com.meteocool.app.core.location

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import com.meteocool.shared.forecast.ReverseGeocoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

/** The system's geocoder, or null on a device without one (no Play services backend). */
fun deviceGeocoder(context: Context): ReverseGeocoder? {
    if (!Geocoder.isPresent()) return null
    val geocoder = Geocoder(context, Locale.getDefault())
    return ReverseGeocoder { lat, lon -> geocoder.firstAddress(lat, lon)?.placeName() }
}

private fun Address.placeName(): String? = locality ?: subAdminArea ?: adminArea

private suspend fun Geocoder.firstAddress(lat: Double, lon: Double): Address? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        suspendCancellableCoroutine { done ->
            getFromLocation(
                lat, lon, 1,
                object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) = done.resume(addresses.firstOrNull())
                    override fun onError(errorMessage: String?) = done.resume(null)
                },
            )
        }
    } else {
        withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            runCatching { getFromLocation(lat, lon, 1)?.firstOrNull() }.getOrNull()
        }
    }
