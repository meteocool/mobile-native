package com.meteocool.app.alerts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meteocool.app.links.AppLinks
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.alerts_cancel
import com.meteocool.app.resources.alerts_clear_confirm
import com.meteocool.app.resources.alerts_clear_history
import com.meteocool.app.resources.alerts_day_today
import com.meteocool.app.resources.alerts_day_yesterday
import com.meteocool.app.resources.alerts_empty
import com.meteocool.app.resources.alerts_empty_heavy
import com.meteocool.app.resources.alerts_enable_summary
import com.meteocool.app.resources.alerts_filter_all
import com.meteocool.app.resources.alerts_filter_heavy
import com.meteocool.app.resources.alerts_held_back
import com.meteocool.app.resources.alerts_mute
import com.meteocool.app.resources.alerts_mute_day
import com.meteocool.app.resources.alerts_mute_rain
import com.meteocool.app.resources.alerts_mute_week
import com.meteocool.app.resources.alerts_muted_rain
import com.meteocool.app.resources.alerts_muted_until
import com.meteocool.app.resources.alerts_off_title
import com.meteocool.app.resources.alerts_ok
import com.meteocool.app.resources.alerts_settings
import com.meteocool.app.resources.alerts_stale_place
import com.meteocool.app.resources.alerts_test_label
import com.meteocool.app.resources.alerts_title
import com.meteocool.app.resources.alerts_turn_on
import com.meteocool.app.resources.alerts_unmute
import com.meteocool.app.resources.alerts_unseen
import com.meteocool.app.resources.ic_alerts_mute
import com.meteocool.app.resources.ic_nav_settings
import com.meteocool.shared.alerts.AlertIntensity
import com.meteocool.shared.alerts.AlertMute
import com.meteocool.shared.alerts.ReceivedAlert
import com.meteocool.shared.share.AlertLink
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * The Alerts tab: the alert history, the mute, and the way to the alert settings.
 * [openSettings] comes from the forecast sheet's "Alert me here": alerts are turned
 * on as the tab's own "Turn on" does, and the settings shown, once.
 */
@Composable
fun AlertsScreen(modifier: Modifier = Modifier, openSettings: Boolean = false, onSettingsOpened: () -> Unit = {}) {
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val viewModel = koinViewModel<AlertsViewModel>()
    // The coverage notice may stem from a check at another place; look again on opening.
    LaunchedEffect(Unit) { viewModel.refreshCoverage() }
    LaunchedEffect(openSettings) {
        if (!openSettings) return@LaunchedEffect
        viewModel.setEnabled(true)
        showSettings = true
        onSettingsOpened()
    }
    AlertsBackHandler(enabled = showSettings) { showSettings = false }
    Box(modifier.fillMaxSize()) {
        if (showSettings) AlertsSettings(onBack = { showSettings = false }) else AlertHistoryList(onSettings = { showSettings = true })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlertHistoryList(onSettings: () -> Unit) {
    val viewModel = koinViewModel<AlertsViewModel>()
    val list by viewModel.list.collectAsStateWithLifecycle()
    val heavyOnly by viewModel.heavyOnly.collectAsStateWithLifecycle()
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val mute by viewModel.mute.collectAsStateWithLifecycle()
    val stalePlace by viewModel.stalePlace.collectAsStateWithLifecycle()
    val outside by viewModel.outsideCoverage.collectAsStateWithLifecycle()
    // "New" marks what was unseen when the tab opened; the badge clears right away.
    val seenAtOpen = remember { viewModel.seenUntil.value }
    var showHeld by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(list) { viewModel.markSeen() }
    DisposableEffect(Unit) { onDispose { viewModel.markSeen() } }
    MuteMessage(viewModel)

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(Res.string.alerts_title)) },
            // The shell's Scaffold already pads for the status bar.
            windowInsets = WindowInsets(0),
            actions = {
                if (enabled) MuteMenu(viewModel, mute)
                IconButton(onClick = onSettings) {
                    Icon(painterResource(Res.drawable.ic_nav_settings), stringResource(Res.string.alerts_settings))
                }
            },
        )
        LazyColumn(Modifier.fillMaxSize()) {
            if (!enabled) {
                item {
                    Card(Modifier.fillMaxWidth().padding(16.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(Res.string.alerts_off_title), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(Res.string.alerts_enable_summary), style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = { viewModel.setEnabled(true); onSettings() }) { Text(stringResource(Res.string.alerts_turn_on)) }
                        }
                    }
                }
            }
            mute?.let { current ->
                item { MuteBanner(current, onUnmute = viewModel::unmute) }
            }
            if (outside) item { OutsideCoverage() }
            stalePlace?.let { lastAt ->
                item {
                    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clickable(onClick = onSettings)) {
                        Text(
                            stringResource(Res.string.alerts_stale_place, formatDateTime(lastAt)),
                            Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !heavyOnly, onClick = { viewModel.setHeavyOnly(false) }, label = { Text(stringResource(Res.string.alerts_filter_all)) })
                    FilterChip(selected = heavyOnly, onClick = { viewModel.setHeavyOnly(true) }, label = { Text(stringResource(Res.string.alerts_filter_heavy)) })
                }
            }
            if (list.isEmpty) {
                item {
                    Text(
                        stringResource(if (heavyOnly) Res.string.alerts_empty_heavy else Res.string.alerts_empty),
                        Modifier.padding(24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (list.heldBack.isNotEmpty()) {
                item {
                    Text(
                        stringResource(Res.string.alerts_held_back, list.heldBack.size),
                        Modifier.fillMaxWidth().clickable { showHeld = !showHeld }.padding(horizontal = 16.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (showHeld) items(list.heldBack, key = { "held-" + it.id }) { AlertRow(it, unseen = false, Modifier.alpha(0.6f)) }
            }
            list.days.forEach { day ->
                item(key = "day-${day.day}") { DayHeader(day.day, day.alerts.first().received) }
                items(day.alerts, key = { it.id }) { AlertRow(it, unseen = it.received > seenAtOpen && !it.muted) }
            }
            if (!list.isEmpty) {
                item {
                    TextButton(onClick = { confirmClear = true }, Modifier.padding(8.dp)) { Text(stringResource(Res.string.alerts_clear_history)) }
                }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            text = { Text(stringResource(Res.string.alerts_clear_confirm)) },
            confirmButton = { TextButton(onClick = { viewModel.clear(); confirmClear = false }) { Text(stringResource(Res.string.alerts_clear_history)) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(Res.string.alerts_cancel)) } },
        )
    }
}

@Composable
private fun DayHeader(day: Long, sample: Long) {
    val today = localDay(AlertRepository.nowMillis())
    val label = when (day) {
        today -> stringResource(Res.string.alerts_day_today)
        today - 1 -> stringResource(Res.string.alerts_day_yesterday)
        else -> formatDate(sample)
    }
    Text(label, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun AlertRow(alert: ReceivedAlert, unseen: Boolean, modifier: Modifier = Modifier) {
    // Where the alert has a place and the radar still has its moment, a tap shows it on the map.
    val links = koinInject<AppLinks>()
    val link = remember(alert) { AlertLink.url(alert, AlertRepository.nowMillis()) }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().then(if (link != null) Modifier.clickable { links.open(link) } else Modifier).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 6.dp).size(12.dp).background(intensityColor(alert.dbz), CircleShape))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(alert.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
                    if (alert.test) Label(stringResource(Res.string.alerts_test_label), MaterialTheme.colorScheme.secondaryContainer)
                    if (unseen) Label(stringResource(Res.string.alerts_unseen), MaterialTheme.colorScheme.primaryContainer)
                }
                Text(alert.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            Text(formatClock(alert.received / 1000), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(Modifier.padding(start = 40.dp))
    }
}

@Composable
private fun Label(text: String, color: Color) {
    Surface(color = color, shape = MaterialTheme.shapes.small) {
        Text(text, Modifier.padding(horizontal = 6.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall)
    }
}

private fun intensityColor(dbz: Double?): Color = when (AlertIntensity.of(dbz)) {
    AlertIntensity.HEAVY -> Color(0xFFD32F2F)
    AlertIntensity.MODERATE -> Color(0xFFF9A825)
    AlertIntensity.LIGHT -> Color(0xFF1E88E5)
    AlertIntensity.UNKNOWN -> Color(0xFF90A4AE)
}

@Composable
internal fun MuteBanner(mute: AlertMute, onUnmute: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(Res.drawable.ic_alerts_mute), null)
            Spacer(Modifier.width(12.dp))
            Text(muteText(mute), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onUnmute) { Text(stringResource(Res.string.alerts_unmute)) }
        }
    }
}

@Composable
internal fun muteText(mute: AlertMute): String =
    if (mute.length == AlertMute.Length.RAIN) stringResource(Res.string.alerts_muted_rain, formatClock(mute.until))
    else stringResource(Res.string.alerts_muted_until, formatDateTime(mute.until))

@Composable
private fun MuteMenu(viewModel: AlertsViewModel, mute: AlertMute?) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(painterResource(Res.drawable.ic_alerts_mute), stringResource(Res.string.alerts_mute)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MuteChoices(viewModel, mute, onChosen = { open = false }) { label, action ->
                DropdownMenuItem(text = { Text(label) }, onClick = action)
            }
        }
    }
}

/** The mute choices, drawn by [item]: one day, one week, until the rain is over, or unmute. */
@Composable
internal fun MuteChoices(
    viewModel: AlertsViewModel,
    mute: AlertMute?,
    onChosen: () -> Unit = {},
    item: @Composable (String, () -> Unit) -> Unit,
) {
    item(stringResource(Res.string.alerts_mute_day)) { viewModel.muteFor(1); onChosen() }
    item(stringResource(Res.string.alerts_mute_week)) { viewModel.muteFor(7); onChosen() }
    item(stringResource(Res.string.alerts_mute_rain)) { viewModel.muteUntilRainOver(); onChosen() }
    if (mute != null) item(stringResource(Res.string.alerts_unmute)) { viewModel.unmute(); onChosen() }
}

/** Why a mute could not be set, as a dialog. */
@Composable
internal fun MuteMessage(viewModel: AlertsViewModel) {
    val message by viewModel.message.collectAsStateWithLifecycle()
    message?.let {
        AlertDialog(
            onDismissRequest = viewModel::dismissMessage,
            text = { Text(stringResource(it)) },
            confirmButton = { TextButton(onClick = viewModel::dismissMessage) { Text(stringResource(Res.string.alerts_ok)) } },
        )
    }
}
