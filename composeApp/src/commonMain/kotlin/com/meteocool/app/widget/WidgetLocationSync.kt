package com.meteocool.app.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.app.core.location.LocationSwitch
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.widget.WidgetSettings
import org.koin.compose.koinInject
import kotlin.time.Clock

/**
 * Saves each location fix the app gets for the home-screen widgets, which fall
 * back to it when they cannot get a position of their own. Only while the app's
 * location [switch] is on: with it off, no fix is kept.
 */
@Composable
fun WidgetLocationSync(
    location: LocationProvider = koinInject(),
    settings: AppSettings = koinInject(),
    switch: LocationSwitch = koinInject(),
) {
    LaunchedEffect(location, settings, switch) {
        switch.fixes(location.location).collect {
            WidgetSettings.save(settings, it.lat, it.lon, Clock.System.now().epochSeconds)
        }
    }
}
