package com.meteocool.app.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.widget.WidgetSettings
import kotlinx.coroutines.flow.filterNotNull
import org.koin.compose.koinInject
import kotlin.time.Clock

/**
 * Saves each location fix the app gets for the home-screen widgets, which fall
 * back to it when they cannot get a position of their own.
 */
@Composable
fun WidgetLocationSync(
    location: LocationProvider = koinInject(),
    settings: AppSettings = koinInject(),
) {
    LaunchedEffect(location, settings) {
        location.location.filterNotNull().collect {
            WidgetSettings.save(settings, it.lat, it.lon, Clock.System.now().epochSeconds)
        }
    }
}
