package com.meteocool.app.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.core.location.rememberLocationPermissionRequest
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.alerts_ahead
import com.meteocool.app.resources.alerts_ahead_value
import com.meteocool.app.resources.alerts_back
import com.meteocool.app.resources.alerts_background_allow
import com.meteocool.app.resources.alerts_background_rationale
import com.meteocool.app.resources.alerts_background_title
import com.meteocool.app.resources.alerts_details
import com.meteocool.app.resources.alerts_details_summary
import com.meteocool.app.resources.alerts_disclaimer
import com.meteocool.app.resources.alerts_enable
import com.meteocool.app.resources.alerts_enable_summary
import com.meteocool.app.resources.alerts_intensity
import com.meteocool.app.resources.alerts_location_allow
import com.meteocool.app.resources.alerts_location_rationale
import com.meteocool.app.resources.alerts_location_title
import com.meteocool.app.resources.alerts_mute
import com.meteocool.app.resources.alerts_notifications_allow
import com.meteocool.app.resources.alerts_notifications_rationale
import com.meteocool.app.resources.alerts_notifications_title
import com.meteocool.app.resources.alerts_on_device
import com.meteocool.app.resources.alerts_outside_coverage
import com.meteocool.app.resources.alerts_settings
import com.meteocool.app.resources.alerts_test
import com.meteocool.app.resources.alerts_test_summary
import com.meteocool.app.resources.ic_alerts_back
import com.meteocool.shared.alerts.AlertThresholds
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/**
 * The alert settings: on/off, the permissions alerts need and why, intensity
 * threshold, lead time, mute and a test alert. A sub-page with its own top bar;
 * the Alerts tab and the Settings tab both open it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertsSettings(onBack: () -> Unit) {
    val viewModel = koinViewModel<AlertsViewModel>()
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val intensity by viewModel.intensity.collectAsStateWithLifecycle()
    val ahead by viewModel.ahead.collectAsStateWithLifecycle()
    val mute by viewModel.mute.collectAsStateWithLifecycle()
    val locationPermission by viewModel.location.permission.collectAsStateWithLifecycle()
    val notifications by viewModel.platform.notificationsAllowed.collectAsStateWithLifecycle()
    val background by viewModel.platform.backgroundLocation.collectAsStateWithLifecycle()
    val details by viewModel.details.collectAsStateWithLifecycle()
    val outside by viewModel.outsideCoverage.collectAsStateWithLifecycle()
    val requestLocation = rememberLocationPermissionRequest(viewModel.location)
    val requestNotifications = rememberNotificationPermissionRequest(viewModel.platform)
    val requestBackground = rememberBackgroundLocationRequest(viewModel.platform)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshPermissions() }
    MuteMessage(viewModel)

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(Res.string.alerts_settings)) },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_alerts_back), stringResource(Res.string.alerts_back)) }
            },
            windowInsets = WindowInsets(0),
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.alerts_enable), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.alerts_enable_summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = enabled, onCheckedChange = viewModel::setEnabled)
            }
            if (enabled) {
                if (locationPermission != LocationPermission.GRANTED) {
                    Explanation(Res.string.alerts_location_title.let { stringResource(it) }, stringResource(Res.string.alerts_location_rationale), stringResource(Res.string.alerts_location_allow), requestLocation)
                }
                if (notifications != true) {
                    Explanation(stringResource(Res.string.alerts_notifications_title), stringResource(Res.string.alerts_notifications_rationale), stringResource(Res.string.alerts_notifications_allow), requestNotifications)
                }
                if (locationPermission == LocationPermission.GRANTED && !background) {
                    Explanation(
                        stringResource(Res.string.alerts_background_title),
                        stringResource(Res.string.alerts_background_rationale, stringResource(viewModel.platform.backgroundOptionName)),
                        stringResource(Res.string.alerts_background_allow),
                        requestBackground,
                    )
                }
                if (outside) OutsideCoverage()
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Section(stringResource(Res.string.alerts_intensity))
                AlertThresholds.INTENSITIES.forEachIndexed { index, dbz ->
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected = intensity == dbz, onClick = { viewModel.setIntensity(dbz) }, role = Role.RadioButton)
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = intensity == dbz, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(INTENSITY_LABELS[index]))
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Section(stringResource(Res.string.alerts_ahead))
                var slider by remember { mutableFloatStateOf(ahead.toFloat()) }
                LaunchedEffect(ahead) { slider = ahead.toFloat() }
                Text(
                    stringResource(Res.string.alerts_ahead_value, slider.toInt()),
                    Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = slider,
                    onValueChange = { slider = AlertThresholds.clampAhead(kotlin.math.round(it).toInt()).toFloat() },
                    onValueChangeFinished = { viewModel.setAhead(slider.toInt()) },
                    valueRange = 5f..45f,
                    steps = AlertThresholds.AHEAD_MINUTES.size - 2,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(Res.string.alerts_details), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(Res.string.alerts_details_summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = details, onCheckedChange = viewModel::setDetails)
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Section(stringResource(Res.string.alerts_mute))
                mute?.let { MuteBanner(it, onUnmute = viewModel::unmute) }
                MuteChoices(viewModel, mute) { label, action ->
                    TextButton(onClick = action, Modifier.padding(horizontal = 8.dp)) { Text(label) }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = viewModel::sendTest) { Text(stringResource(Res.string.alerts_test)) }
                    Text(stringResource(Res.string.alerts_test_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    stringResource(Res.string.alerts_on_device),
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                stringResource(Res.string.alerts_disclaimer),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Alerts stay on outside the radar's coverage, but cannot fire; says so. Shared with the alerts screen. */
@Composable
internal fun OutsideCoverage() {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Text(
            stringResource(Res.string.alerts_outside_coverage),
            Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(title, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

/** Why a permission is needed, with the button that asks for it. */
@Composable
private fun Explanation(title: String, text: String, action: String, onAction: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}
