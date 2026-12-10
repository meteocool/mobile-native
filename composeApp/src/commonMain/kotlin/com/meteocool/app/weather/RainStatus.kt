package com.meteocool.app.weather

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.app.core.location.rememberLocationPermissionRequest
import com.meteocool.app.map.sheet.clockTime
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.rain_checking
import com.meteocool.app.resources.rain_continues
import com.meteocool.app.resources.rain_dry_through
import com.meteocool.app.resources.rain_monitor_help
import com.meteocool.app.resources.rain_refresh
import com.meteocool.app.resources.rain_starts
import com.meteocool.app.resources.rain_unavailable
import com.meteocool.app.resources.rain_until
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.forecast.RainForecast
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What the page last found: still checking, a forecast, or none. */
private sealed interface RainCheck {
    data object Checking : RainCheck
    data class Found(val forecast: RainForecast, val nowSeconds: Long) : RainCheck
    data object Unavailable : RainCheck
}

/**
 * The rain at the reader's place in one line, as the Android app's Rain Status has
 * it: checked every minute while the page is open and the app in front, and at once on Refresh, which
 * asks for location first when it is missing.
 */
@Composable
fun RainStatus(
    api: MeteocoolApi = koinInject(),
    location: LocationProvider = koinInject(),
) {
    var check by remember { mutableStateOf<RainCheck>(RainCheck.Checking) }
    val refreshes = remember { Channel<Unit>(Channel.CONFLATED) }
    val requestLocation = rememberLocationPermissionRequest(location)
    val permission by location.permission.collectAsState()

    // Location and the checks run only while the page is in front: the app in the background polls nothing.
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val started = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    DisposableEffect(location, started) {
        if (started) location.start()
        onDispose { if (started) location.stop() }
    }
    // A permission granted from Refresh restarts the checks at once, and so does coming back to the page.
    LaunchedEffect(permission, started) {
        if (!started) return@LaunchedEffect
        while (true) {
            check = RainCheck.Checking
            check = if (permission != LocationPermission.GRANTED) {
                RainCheck.Unavailable
            } else {
                val at = withTimeoutOrNull(20.seconds) { location.location.filterNotNull().first() }
                val forecast = at?.let { api.forecast(it.lat, it.lon) }
                forecast?.let { RainCheck.Found(it, Clock.System.now().epochSeconds) } ?: RainCheck.Unavailable
            }
            withTimeoutOrNull(1.minutes) { refreshes.receive() }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(summary(check), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(Res.string.rain_monitor_help), style = MaterialTheme.typography.bodyMedium)
        Button(onClick = {
            if (permission == LocationPermission.GRANTED) refreshes.trySend(Unit) else requestLocation()
        }) { Text(stringResource(Res.string.rain_refresh)) }
    }
}

@Composable
private fun summary(check: RainCheck): String = when (check) {
    RainCheck.Checking -> stringResource(Res.string.rain_checking)
    RainCheck.Unavailable -> stringResource(Res.string.rain_unavailable)
    is RainCheck.Found -> when (val phase = check.forecast.phase(check.nowSeconds)) {
        is RainForecast.Phase.Raining -> phase.end?.let { stringResource(Res.string.rain_until, clockTime(it)) }
            ?: stringResource(Res.string.rain_continues)
        is RainForecast.Phase.Approaching -> stringResource(Res.string.rain_starts, clockTime(phase.arrival))
        RainForecast.Phase.Dry -> stringResource(Res.string.rain_dry_through, clockTime(check.forecast.at(check.forecast.dbz.lastIndex)))
        RainForecast.Phase.Unavailable -> stringResource(Res.string.rain_unavailable)
    }
}
