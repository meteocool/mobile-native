package com.meteocool.app.map.sheet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.meteocool.app.alerts.AlertKeys
import com.meteocool.app.map.MapSettings
import com.meteocool.app.map.layers.archiveLabel
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.sheet_alert_me
import com.meteocool.app.resources.sheet_archive
import com.meteocool.app.resources.sheet_collapse
import com.meteocool.app.resources.sheet_expand
import com.meteocool.app.resources.sheet_overlay_lightning
import com.meteocool.app.resources.sheet_overlay_mesocyclones
import com.meteocool.app.resources.sheet_overlay_motion
import com.meteocool.app.resources.sheet_overlay_storms
import com.meteocool.app.resources.sheet_share
import com.meteocool.shared.forecast.ForecastChart
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.SettingKey
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/**
 * The sheet over the bottom of the map. Collapsed, it says what the rain at the
 * reader's place does next; expanded, it adds the rain chart, which is also the
 * timeline's scrubber, the radar's colour scale and the overlay toggles. It
 * reads and drives the shared timeline; the map draws whatever that shows.
 */
@Composable
fun ForecastSheet(
    onRequestPermission: () -> Unit,
    /** Closes a past window for the live radar. */
    onGoLive: () -> Unit,
    /** Shares the map as it shows. */
    onShare: () -> Unit,
    /** Opens the archive picker; null while the archive is unknown or a past window shows. */
    onArchive: (() -> Unit)?,
    /** Turns rain alerts on and opens their settings, which ask for what they need. */
    onAlertMe: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ForecastSheetViewModel = koinViewModel(),
) {
    val timeline = viewModel.timeline
    val settings = viewModel.settings
    val frames by timeline.frames.collectAsState()
    val shown by timeline.shown.collectAsState()
    val playing by timeline.playing.collectAsState()
    val selected by timeline.selectedStep.collectAsState()
    val product by timeline.product.collectAsState()
    val archive by timeline.archive.collectAsState()
    val permission by viewModel.location.permission.collectAsState()
    val place by viewModel.place.collectAsState()
    val collapsed by settings.observe(SheetSettings.COLLAPSED).collectAsState()
    val palette by settings.observe(MapSettings.RADAR_PALETTE).collectAsState()
    val alertsOn by settings.observe(AlertKeys.ENABLED).collectAsState()

    val state = viewModel.state
    val now = viewModel.now
    val summary = remember(state, now) { state.summary(now) }
    val live = selected == null
    // With the chart as the scrubber, playback runs through the frames the chart can select: the
    // older look-back frames would only pin its needle to the left edge for a minute after a wrap.
    val chartShown = summary != null && archive == null
    val playFrom = summary?.bars?.firstOrNull()?.takeIf { chartShown }?.let { frames.snap(it.time) }
    DisposableEffect(timeline, playFrom) {
        timeline.setPlayFrom(playFrom)
        onDispose { timeline.setPlayFrom(null) }
    }
    val offsetMinutes = shown?.step?.let { step -> frames.newestObservation?.let { ((step - it) / 60).toInt() } }
    val setCollapsed = { value: Boolean -> settings[SheetSettings.COLLAPSED] = value }
    val toggleLabel = stringResource(if (collapsed) Res.string.sheet_expand else Res.string.sheet_collapse)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = toggleLabel) { setCollapsed(!collapsed) }
                    .pointerInput(Unit) {
                        var dragged = 0f
                        detectVerticalDragGestures(
                            onDragStart = { dragged = 0f },
                            onDragEnd = { if (dragged > 24f) setCollapsed(true) else if (dragged < -24f) setCollapsed(false) },
                        ) { change, amount ->
                            change.consume()
                            dragged += amount
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                DragHandle()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val window = archive
                    if (window == null) {
                        HeadlineBlock(state, summary, place, permission, onRequestPermission, viewModel::retry, Modifier.weight(1f))
                        LivePill(live, offsetMinutes, onBackToLive = { timeline.select(null) })
                    } else {
                        // A past window: the nowcast and the "+30 min" axis would speak of now, so neither shows.
                        ArchiveHeadline(window, Modifier.weight(1f))
                        LivePill(
                            live = false,
                            offsetMinutes = null,
                            onBackToLive = onGoLive,
                            label = shown?.step?.let { archiveLabel(it, withDay = false) },
                        )
                    }
                    PlayButton(playing, enabled = frames.frames.size > 1, onToggle = timeline::toggle)
                }
            }
            AnimatedVisibility(visible = !collapsed, enter = expandVertically(), exit = shrinkVertically()) {
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (chartShown) {
                        RainChart(summary, frames, shown?.step, live, palette, onSelect = timeline::select, onScrub = timeline::setScrubbing)
                    } else {
                        FrameSlider(frames, shown?.step, onSelect = timeline::select, onScrub = timeline::setScrubbing)
                    }
                    SheetLegend(ForecastChart.mapShowsReflectivity(product), palette)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OverlayChip(Res.string.sheet_overlay_storms, MapSettings.STORMS, settings)
                        OverlayChip(Res.string.sheet_overlay_mesocyclones, MapSettings.MESOCYCLONES, settings)
                        OverlayChip(Res.string.sheet_overlay_lightning, MapSettings.LIGHTNING, settings)
                        OverlayChip(Res.string.sheet_overlay_motion, MapSettings.MOTION, settings)
                    }
                    // As the Android app's sheet: share, the archive, and "Alert me here" for someone without alerts yet.
                    // Each as wide as its label, wrapping onto a second line where a translation is long.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SheetAction(Res.string.sheet_share, onShare)
                        if (onArchive != null) SheetAction(Res.string.sheet_archive, onArchive)
                        if (!alertsOn) SheetAction(Res.string.sheet_alert_me, onAlertMe)
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetAction(label: StringResource, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick) { Text(stringResource(label)) }
}

@Composable
private fun OverlayChip(label: StringResource, key: SettingKey<Boolean>, settings: AppSettings) {
    val selected by settings.observe(key).collectAsState()
    FilterChip(selected = selected, onClick = { settings[key] = !selected }, label = { Text(stringResource(label)) })
}
