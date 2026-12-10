package com.meteocool.mobile.widget

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.widget.WidgetSettings

/** Where the widget forecasts for: the device's last known fix, else the last one the app saved. */
internal object WidgetLocation {
    fun current(context: Context, settings: AppSettings): Pair<Double, Double>? {
        val now = System.currentTimeMillis() / 1000
        lastKnown(context)?.let { (lat, lon, time) ->
            if (now - time < WidgetSettings.MAX_AGE_SECONDS) {
                WidgetSettings.save(settings, lat, lon, time)
            }
        }
        return WidgetSettings.lastFix(settings, now)
    }

    private fun lastKnown(context: Context): Triple<Double, Double, Long>? {
        val granted = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        if (!granted) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        return try {
            manager.getProviders(true)
                .mapNotNull { manager.getLastKnownLocation(it) }
                .maxByOrNull { it.time }
                ?.let { Triple(it.latitude, it.longitude, it.time / 1000) }
        } catch (_: SecurityException) {
            null
        }
    }
}
