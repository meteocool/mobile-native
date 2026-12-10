package com.meteocool.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

private val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

@SuppressLint("MissingPermission")
@Composable
actual fun rememberUserLocation(): LatLon? {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(context.hasLocationPermission()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        granted = result.values.any { it }
    }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(PERMISSIONS) }

    var location by remember { mutableStateOf<LatLon?>(null) }
    DisposableEffect(granted) {
        if (!granted) return@DisposableEffect onDispose { }
        val manager = context.getSystemService(LocationManager::class.java)
        val listener = LocationListener { location = it.toLatLon() }
        val providers = manager.getProviders(true).filter { it != LocationManager.PASSIVE_PROVIDER }
        providers.mapNotNull { manager.getLastKnownLocation(it) }.maxByOrNull { it.time }
            ?.let { location = it.toLatLon() }
        providers.forEach { manager.requestLocationUpdates(it, 30_000L, 50f, listener, Looper.getMainLooper()) }
        onDispose { manager.removeUpdates(listener) }
    }
    return location
}

private fun Context.hasLocationPermission() =
    PERMISSIONS.any { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

private fun Location.toLatLon() = LatLon(latitude, longitude)
