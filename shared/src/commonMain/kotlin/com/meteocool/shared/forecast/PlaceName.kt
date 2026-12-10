package com.meteocool.shared.forecast

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** The device's reverse geocoder: a place's name for a position, or null without one. */
fun interface ReverseGeocoder {
    suspend fun placeName(lat: Double, lon: Double): String?
}

/**
 * The name of the reader's place for the forecast sheet, from the device's geocoder.
 *
 * That sends the position to whatever backend the device's geocoder uses, so it is
 * asked only for a real fix the reader allowed, once per place and again only after
 * moving on, as the Android app does. It never asks for a permission or starts
 * location updates itself. A name that arrives after location was turned off is
 * dropped; without a geocoder, a network or a result [name] stays null and the
 * sheet says "Your location".
 */
class PlaceName(
    private val geocoder: ReverseGeocoder?,
    private val nowMillis: () -> Long,
) {
    data class Lookup(val lat: Double, val lon: Double, val atMillis: Long)

    private val _name = MutableStateFlow<String?>(null)
    val name: StateFlow<String?> = _name.asStateFlow()

    private var found: Lookup? = null
    private var tried: Lookup? = null
    private var allowed = false

    /** The last lookup started and didn't finish: it was cancelled, or is still on its way. */
    private var unfinished = false

    /**
     * The newest location state: [allowed] when the permission is granted and the app
     * has location on, [lat]/[lon] the fix, null without one. Looks the name up when
     * one is due; call it from one coroutine at a time.
     */
    suspend fun update(allowed: Boolean, lat: Double?, lon: Double?) {
        this.allowed = allowed
        if (!allowed || lat == null || lon == null) {
            clear()
            return
        }
        val now = nowMillis()
        if (!lookupDue(found?.takeIf { _name.value != null }, tried, lat, lon, now)) return
        val geocoder = geocoder ?: return
        // Whatever comes of it, not again for this place at once: a place without a name is asked about once.
        tried = Lookup(lat, lon, now)
        unfinished = true
        val result = try {
            geocoder.placeName(lat, lon)
        } catch (e: CancellationException) {
            // Left unfinished on purpose: turning location off cancels this lookup, before or after clear() runs.
            throw e
        } catch (e: Throwable) {
            null
        }?.trim()?.takeIf { it.isNotEmpty() }
        unfinished = false
        if (!this.allowed) {
            // Turned off while asking: the next time it is on, this place is asked about afresh.
            tried = null
            return
        }
        if (result == null) return
        found = Lookup(lat, lon, now)
        _name.value = result
    }

    /** Location was turned off or the permission withdrawn: forget the name, and drop one still on its way. */
    fun clear() {
        allowed = false
        // A name that was found, or a lookup cut short, is asked for again once location is back on;
        // a place the geocoder had no name for stays throttled.
        if (found != null || unfinished) tried = null
        unfinished = false
        found = null
        _name.value = null
    }

    companion object {
        const val MOVED_METRES = 1_000.0
        const val RETRY_MILLIS = 5 * 60_000L

        /** Not while the name found is for here, and not again soon for a place just tried. */
        fun lookupDue(found: Lookup?, tried: Lookup?, lat: Double, lon: Double, nowMillis: Long): Boolean {
            if (found != null && metresBetween(found.lat, found.lon, lat, lon) < MOVED_METRES) return false
            if (tried != null && nowMillis - tried.atMillis in 0 until RETRY_MILLIS &&
                metresBetween(tried.lat, tried.lon, lat, lon) < MOVED_METRES
            ) {
                return false
            }
            return true
        }

        /** Great-circle distance, by the haversine formula. */
        fun metresBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            fun rad(deg: Double) = deg * kotlin.math.PI / 180
            val h = sin(rad(lat2 - lat1) / 2).pow(2) + cos(rad(lat1)) * cos(rad(lat2)) * sin(rad(lon2 - lon1) / 2).pow(2)
            return 2 * 6_371_000.0 * asin(sqrt(h.coerceIn(0.0, 1.0)))
        }
    }
}
