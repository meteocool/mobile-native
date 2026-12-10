package com.meteocool.app.map.sheet

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.map.MapSettings
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.sheet_allow_location
import com.meteocool.app.resources.sheet_location_denied
import com.meteocool.app.resources.sheet_location_pending
import com.meteocool.app.resources.sheet_minutes_ago
import com.meteocool.app.resources.sheet_minutes_ahead
import com.meteocool.app.resources.sheet_now
import com.meteocool.app.resources.sheet_overlay_lightning
import com.meteocool.app.resources.sheet_overlay_mesocyclones
import com.meteocool.app.resources.sheet_overlay_motion
import com.meteocool.app.resources.sheet_overlay_storms
import com.meteocool.app.resources.sheet_pause
import com.meteocool.app.resources.sheet_play
import com.meteocool.shared.forecast.ForecastHeadline
import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.SettingKey
import com.meteocool.shared.timeline.TimelineState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * The sheet over the bottom of the map: the rain forecast for the device's
 * place, the timeline player, and the overlay toggles. It reads and drives the
 * shared [TimelineState]; the map draws whatever the timeline shows.
 */
@Composable
fun ForecastSheet(
    timeline: TimelineState,
    forecast: RainForecast?,
    now: Long,
    permission: LocationPermission,
    hasLocation: Boolean,
    onRequestPermission: () -> Unit,
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    val frames by timeline.frames.collectAsState()
    val shown by timeline.shown.collectAsState()
    val playing by timeline.playing.collectAsState()
    val list = frames.frames

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Headline(forecast, now, permission, hasLocation, onRequestPermission)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val playLabel = stringResource(if (playing) Res.string.sheet_pause else Res.string.sheet_play)
                FilledIconButton(
                    onClick = timeline::toggle,
                    enabled = list.isNotEmpty(),
                    modifier = Modifier.semantics { contentDescription = playLabel },
                ) {
                    Text(if (playing) "❚❚" else "▶")
                }
                val index = list.indexOfFirst { it.step == shown?.step }.coerceAtLeast(0)
                Slider(
                    value = index.toFloat(),
                    onValueChange = { timeline.select(list.getOrNull(it.roundToInt())?.step) },
                    valueRange = 0f..(list.size - 1).coerceAtLeast(1).toFloat(),
                    enabled = list.size > 1,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stepLabel(shown, frames.newestObservation),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.width(64.dp),
                )
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OverlayChip(Res.string.sheet_overlay_storms, MapSettings.STORMS, settings)
                OverlayChip(Res.string.sheet_overlay_mesocyclones, MapSettings.MESOCYCLONES, settings)
                OverlayChip(Res.string.sheet_overlay_lightning, MapSettings.LIGHTNING, settings)
                OverlayChip(Res.string.sheet_overlay_motion, MapSettings.MOTION, settings)
            }
        }
    }
}

@Composable
private fun Headline(
    forecast: RainForecast?,
    now: Long,
    permission: LocationPermission,
    hasLocation: Boolean,
    onRequestPermission: () -> Unit,
) {
    val style = MaterialTheme.typography.titleMedium
    when {
        hasLocation -> Text(ForecastHeadline.of(forecast, now).text, style = style, fontWeight = FontWeight.SemiBold)
        permission == LocationPermission.GRANTED ->
            Text(stringResource(Res.string.sheet_location_pending), style = style, fontWeight = FontWeight.SemiBold)
        else -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.sheet_location_denied),
                style = style,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRequestPermission) { Text(stringResource(Res.string.sheet_allow_location)) }
        }
    }
}

@Composable
private fun OverlayChip(label: StringResource, key: SettingKey<Boolean>, settings: AppSettings) {
    val selected by settings.observe(key).collectAsState()
    FilterChip(selected = selected, onClick = { settings[key] = !selected }, label = { Text(stringResource(label)) })
}

/** The frame's time relative to the newest observation: "now", "−15 min", "+30 min". */
@Composable
private fun stepLabel(frame: RadarFrame?, newest: Long?): String {
    if (frame == null || newest == null) return "–"
    val minutes = ((frame.step - newest) / 60).toInt()
    return when {
        minutes == 0 -> stringResource(Res.string.sheet_now)
        minutes > 0 -> stringResource(Res.string.sheet_minutes_ahead, minutes)
        else -> stringResource(Res.string.sheet_minutes_ago, -minutes)
    }
}
