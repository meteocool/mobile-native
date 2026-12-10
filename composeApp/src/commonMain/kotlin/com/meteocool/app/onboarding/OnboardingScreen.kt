package com.meteocool.app.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meteocool.app.alerts.AlertsViewModel
import com.meteocool.app.alerts.rememberBackgroundLocationRequest
import com.meteocool.app.alerts.rememberNotificationPermissionRequest
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.core.location.rememberLocationPermissionRequest
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.alerts_background_rationale
import com.meteocool.app.resources.alerts_background_title
import com.meteocool.app.resources.ic_feature_bell
import com.meteocool.app.resources.ic_feature_heart
import com.meteocool.app.resources.ic_feature_radar
import com.meteocool.app.resources.ic_feature_wind
import com.meteocool.app.resources.ic_location_active
import com.meteocool.app.resources.onboarding_alerts_allow
import com.meteocool.app.resources.onboarding_alerts_text
import com.meteocool.app.resources.onboarding_continue
import com.meteocool.app.resources.onboarding_feature_alerts_text
import com.meteocool.app.resources.onboarding_feature_alerts_title
import com.meteocool.app.resources.onboarding_feature_free_text
import com.meteocool.app.resources.onboarding_feature_free_title
import com.meteocool.app.resources.onboarding_feature_nowcast_text
import com.meteocool.app.resources.onboarding_feature_nowcast_title
import com.meteocool.app.resources.onboarding_feature_radar_text
import com.meteocool.app.resources.onboarding_feature_radar_title
import com.meteocool.app.resources.onboarding_location_allow
import com.meteocool.app.resources.onboarding_location_text
import com.meteocool.app.resources.onboarding_location_title
import com.meteocool.app.resources.onboarding_not_now
import com.meteocool.app.resources.onboarding_settings_footnote
import com.meteocool.app.resources.onboarding_welcome_title
import com.meteocool.app.ui.shell.SystemBack
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.SettingKey
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

object OnboardingSettings {
    /** Set once the first start's pages were gone through, skipped or not. */
    val DONE = SettingKey.boolean("onboarding.done", false)
}

private enum class Page { WELCOME, LOCATION, ALERTS }

private class Feature(val icon: DrawableResource, val title: StringResource, val text: StringResource)

private val FEATURES = listOf(
    Feature(Res.drawable.ic_feature_radar, Res.string.onboarding_feature_radar_title, Res.string.onboarding_feature_radar_text),
    Feature(Res.drawable.ic_feature_wind, Res.string.onboarding_feature_nowcast_title, Res.string.onboarding_feature_nowcast_text),
    Feature(Res.drawable.ic_feature_bell, Res.string.onboarding_feature_alerts_title, Res.string.onboarding_feature_alerts_text),
    Feature(Res.drawable.ic_feature_heart, Res.string.onboarding_feature_free_title, Res.string.onboarding_feature_free_text),
)

/**
 * First start, as the Android app has it: what meteocool is, then location, then
 * rain alerts. Location comes first so the "all the time" upgrade alerts need builds
 * on it. Every page can be skipped, and a skip or a denial still completes it; the
 * settings carry every choice afterwards.
 */
@Composable
fun OnboardingScreen() {
    val settings = koinInject<AppSettings>()
    val viewModel = koinViewModel<AlertsViewModel>()
    val location by viewModel.location.permission.collectAsStateWithLifecycle()
    val notifications by viewModel.platform.notificationsAllowed.collectAsStateWithLifecycle()
    val background by viewModel.platform.backgroundLocation.collectAsStateWithLifecycle()
    val requestLocation = rememberLocationPermissionRequest(viewModel.location)
    val requestNotifications = rememberNotificationPermissionRequest(viewModel.platform)
    val requestBackground = rememberBackgroundLocationRequest(viewModel.platform)

    var index by rememberSaveable { mutableStateOf(0) }
    // The page whose system dialog is open: its answer, or the return to the app, moves on.
    var asking by rememberSaveable { mutableStateOf<Page?>(null) }
    var rationale by rememberSaveable { mutableStateOf(false) }
    var askedBackground by rememberSaveable { mutableStateOf(false) }
    // Set here rather than read back from the settings, which update a frame later.
    var alertsOn by rememberSaveable { mutableStateOf(false) }
    // Answers are read from the flows, not the composed values: on the return from a
    // system dialog the resume runs before the new permission state is composed.
    val locationNow = { viewModel.location.permission.value }
    val notificationsNow = { viewModel.platform.notificationsAllowed.value }
    val page = Page.entries[index]

    fun complete() {
        settings[OnboardingSettings.DONE] = true
    }

    /** Alerts while the app is closed need location "all the time", which the system asks for separately. */
    fun finish() {
        if (alertsOn && locationNow() == LocationPermission.GRANTED && !viewModel.platform.backgroundLocation.value) rationale = true else complete()
    }

    fun advance() {
        asking = null
        if (index < Page.entries.lastIndex) index++ else finish()
    }

    fun enableAlerts() {
        viewModel.setEnabled(true)
        alertsOn = true
    }

    fun answered(of: Page) {
        if (asking != of) return
        if (of == Page.ALERTS && notificationsNow() == true) enableAlerts()
        advance()
    }

    LaunchedEffect(location) { if (location != LocationPermission.UNDECIDED) answered(Page.LOCATION) }
    LaunchedEffect(notifications) { if (notifications != null) answered(Page.ALERTS) }
    LaunchedEffect(background) { if (askedBackground && background) complete() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshPermissions()
        if (askedBackground) complete()
        asking?.let(::answered)
    }
    SystemBack(enabled = index > 0) { index--; asking = null }

    fun primary() {
        when (page) {
            Page.WELCOME -> advance()
            Page.LOCATION -> if (locationNow() == LocationPermission.GRANTED) {
                advance()
            } else {
                asking = Page.LOCATION
                requestLocation()
            }
            Page.ALERTS -> if (notificationsNow() == true) {
                enableAlerts()
                advance()
            } else {
                asking = Page.ALERTS
                requestNotifications()
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 24.dp)) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 48.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (page) {
                    Page.WELCOME -> Welcome()
                    Page.LOCATION -> Permission(Res.drawable.ic_location_active, Res.string.onboarding_location_title, Res.string.onboarding_location_text, null)
                    Page.ALERTS -> Permission(Res.drawable.ic_feature_bell, Res.string.onboarding_feature_alerts_title, Res.string.onboarding_alerts_text, Res.string.onboarding_settings_footnote)
                }
            }
            Button(onClick = ::primary, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(
                        when (page) {
                            Page.WELCOME -> Res.string.onboarding_continue
                            Page.LOCATION -> Res.string.onboarding_location_allow
                            Page.ALERTS -> Res.string.onboarding_alerts_allow
                        },
                    ),
                )
            }
            if (page == Page.WELCOME) {
                Spacer(Modifier.height(56.dp))
            } else {
                TextButton(onClick = ::advance, modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 0.dp)) {
                    Text(stringResource(Res.string.onboarding_not_now))
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (rationale) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(Res.string.alerts_background_title)) },
            text = { Text(stringResource(Res.string.alerts_background_rationale, stringResource(viewModel.platform.backgroundOptionName))) },
            confirmButton = {
                TextButton(onClick = {
                    rationale = false
                    askedBackground = true
                    requestBackground()
                }) { Text(stringResource(Res.string.onboarding_continue)) }
            },
            dismissButton = {
                TextButton(onClick = { rationale = false; complete() }) { Text(stringResource(Res.string.onboarding_not_now)) }
            },
        )
    }
}

@Composable
private fun Welcome() {
    Text(
        stringResource(Res.string.onboarding_welcome_title),
        style = MaterialTheme.typography.headlineMedium,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(32.dp))
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        FEATURES.forEach { feature ->
            Row(verticalAlignment = Alignment.Top) {
                Icon(painterResource(feature.icon), null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(stringResource(feature.title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(feature.text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Permission(icon: DrawableResource, title: StringResource, text: StringResource, footnote: StringResource?) {
    Icon(painterResource(icon), null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(24.dp))
    Text(stringResource(title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    Spacer(Modifier.height(16.dp))
    Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    footnote?.let {
        Spacer(Modifier.height(16.dp))
        Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}
