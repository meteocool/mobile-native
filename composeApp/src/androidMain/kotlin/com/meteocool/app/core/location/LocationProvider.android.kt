package com.meteocool.app.core.location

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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

class AndroidLocationProvider(private val context: Context) : LocationProvider {
    private val manager = context.getSystemService(LocationManager::class.java)
    private val listener = LocationListener { _location.value = it.toLatLon() }
    private var started = false

    private val _permission = MutableStateFlow(readPermission(asked = false))
    override val permission: StateFlow<LocationPermission> = _permission.asStateFlow()

    private val _location = MutableStateFlow<LatLon?>(null)
    override val location: StateFlow<LatLon?> = _location.asStateFlow()

    override fun start() {
        started = true
        subscribe()
    }

    override fun stop() {
        started = false
        manager.removeUpdates(listener)
    }

    override fun refreshPermission() = answered()

    internal fun answered() {
        _permission.value = readPermission(asked = true)
        subscribe()
    }

    @SuppressLint("MissingPermission")
    private fun subscribe() {
        if (!started || _permission.value != LocationPermission.GRANTED) return
        manager.removeUpdates(listener)
        val providers = manager.getProviders(true).filter { it != LocationManager.PASSIVE_PROVIDER }
        providers.mapNotNull { manager.getLastKnownLocation(it) }.maxByOrNull { it.time }
            ?.let { _location.value = it.toLatLon() }
        providers.forEach { manager.requestLocationUpdates(it, 30_000L, 50f, listener, Looper.getMainLooper()) }
    }

    private fun readPermission(asked: Boolean): LocationPermission = when {
        PERMISSIONS.any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } -> LocationPermission.GRANTED
        asked -> LocationPermission.DENIED
        else -> LocationPermission.UNDECIDED
    }
}

@Composable
actual fun rememberLocationPermissionRequest(provider: LocationProvider): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        (provider as? AndroidLocationProvider)?.answered() ?: provider.refreshPermission()
    }
    return { launcher.launch(PERMISSIONS) }
}

private fun Location.toLatLon() = LatLon(latitude, longitude)
