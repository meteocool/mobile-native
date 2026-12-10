package com.meteocool.app

import androidx.compose.runtime.Composable

data class LatLon(val lat: Double, val lon: Double)

/**
 * The device's position while the caller is in composition, or null while it is
 * unknown or not allowed. Asks for the permission the first time.
 */
@Composable
expect fun rememberUserLocation(): LatLon?
