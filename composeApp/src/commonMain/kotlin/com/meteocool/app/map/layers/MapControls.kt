package com.meteocool.app.map.layers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import com.meteocool.app.map.sheet.clockTime
import com.meteocool.app.resources.ic_map_feature_bell
import com.meteocool.app.resources.ic_map_history
import com.meteocool.app.resources.ic_map_layer
import com.meteocool.app.resources.ic_map_location_active
import com.meteocool.app.resources.ic_map_location_off
import com.meteocool.app.resources.ic_map_location_tracking
import com.meteocool.app.resources.ic_map_notifications_off
import com.meteocool.app.resources.ic_map_share
import com.meteocool.app.resources.map_age_hours
import com.meteocool.app.resources.map_age_in
import com.meteocool.app.resources.map_age_minutes
import com.meteocool.app.resources.map_age_now
import com.meteocool.app.resources.map_location
import com.meteocool.app.resources.map_location_active
import com.meteocool.app.resources.map_location_off
import com.meteocool.app.resources.map_location_tracking
import com.meteocool.app.resources.map_mute
import com.meteocool.app.resources.map_radar_archive
import com.meteocool.app.resources.map_radar_forecast
import com.meteocool.app.resources.map_radar_live
import com.meteocool.app.resources.map_radar_outdated
import com.meteocool.app.resources.map_unmute
import com.meteocool.shared.map.LocateState
import com.meteocool.shared.radar.RadarClock
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meteocool.app.map.MapStyle
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.map_archive_open_description
import com.meteocool.app.resources.map_layers
import com.meteocool.app.resources.map_share_title
import org.jetbrains.compose.resources.stringResource

/** The map's round icon buttons, top right: layers, the archive (when it is known), share, mute (while alerts are on) and locate. */
@Composable
fun MapButtons(
    onLayers: () -> Unit,
    onArchive: (() -> Unit)?,
    onShare: () -> Unit,
    locate: LocateState,
    onLocate: () -> Unit,
    muted: Boolean?,
    onMute: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    fun tap(action: () -> Unit): () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
        action()
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.End) {
        MapIconButton(Res.drawable.ic_map_layer, stringResource(Res.string.map_layers), tap(onLayers))
        if (onArchive != null) MapIconButton(Res.drawable.ic_map_history, stringResource(Res.string.map_archive_open_description), tap(onArchive))
        MapIconButton(Res.drawable.ic_map_share, stringResource(Res.string.map_share_title), tap(onShare))
        if (muted != null) {
            MapIconButton(
                if (muted) Res.drawable.ic_map_notifications_off else Res.drawable.ic_map_feature_bell,
                stringResource(if (muted) Res.string.map_unmute else Res.string.map_mute),
                tap(onMute),
                highlighted = muted,
            )
        }
        val state = stringResource(
            when (locate) {
                LocateState.OFF -> Res.string.map_location_off
                LocateState.ACTIVE -> Res.string.map_location_active
                LocateState.TRACKING -> Res.string.map_location_tracking
            },
        )
        MapIconButton(
            when (locate) {
                LocateState.OFF -> Res.drawable.ic_map_location_off
                LocateState.ACTIVE -> Res.drawable.ic_map_location_active
                LocateState.TRACKING -> Res.drawable.ic_map_location_tracking
            },
            stringResource(Res.string.map_location),
            tap(onLocate),
            highlighted = locate != LocateState.OFF,
            stateDescription = state,
        )
    }
}

/** A round button with an icon; [description] is what a screen reader says. */
@Composable
private fun MapIconButton(
    icon: DrawableResource,
    description: String,
    onClick: () -> Unit,
    highlighted: Boolean = false,
    stateDescription: String? = null,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(48.dp).semantics {
            contentDescription = description
            role = Role.Button
            if (stateDescription != null) this.stateDescription = stateDescription
        },
        shape = CircleShape,
        color = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        shadowElevation = 3.dp,
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp)) }
    }
}

/**
 * The radar's time and age, top left, as Android's radar chip: "Radar 14:05 ·
 * 3 min ago", amber with "outdated" when the newest frame is old; the past
 * window's day and time in the archive.
 */
@Composable
fun RadarChip(chip: RadarClock.Chip?, archive: Boolean, modifier: Modifier = Modifier) {
    chip ?: return
    val amber = Color(0xFFE8A200)
    val dot = when {
        archive -> MaterialTheme.colorScheme.secondary
        chip.kind == RadarClock.Kind.LIVE -> Color(0xFF2F9E44)
        chip.kind == RadarClock.Kind.OUTDATED -> amber
        chip.kind == RadarClock.Kind.FORECAST -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    val text = if (archive) {
        stringResource(Res.string.map_radar_archive, archiveLabel(chip.time))
    } else {
        val clock = clockTime(chip.time)
        val age = ageText(chip.age)
        stringResource(
            when (chip.kind) {
                RadarClock.Kind.FORECAST -> Res.string.map_radar_forecast
                RadarClock.Kind.OUTDATED -> Res.string.map_radar_outdated
                else -> Res.string.map_radar_live
            },
            clock,
            age,
        )
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 2.dp,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(dot, CircleShape))
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = if (!archive && chip.kind == RadarClock.Kind.OUTDATED) amber else Color.Unspecified,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

/** "just now", "3 min ago", "2 h ago" or "in 5 min". */
@Composable
fun ageText(age: RadarClock.Age): String = when (age) {
    RadarClock.Age.JustNow -> stringResource(Res.string.map_age_now)
    is RadarClock.Age.MinutesAgo -> stringResource(Res.string.map_age_minutes, age.minutes.toInt())
    is RadarClock.Age.HoursAgo -> stringResource(Res.string.map_age_hours, age.hours.toInt())
    is RadarClock.Age.InMinutes -> stringResource(Res.string.map_age_in, age.minutes.toInt())
}

/** The radar product on show, top left; a tap opens the layers. */
@Composable
fun ProductChip(product: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.widthIn(max = 260.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 2.dp,
    ) {
        Text(
            stringResource(productName(product)),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

/** Who the map's data comes from, as the licences ask, in small print on the map. */
@Composable
fun Attribution(modifier: Modifier = Modifier) {
    // One line by default, the full credits on a tap.
    var open by remember { mutableStateOf(false) }
    Surface(
        onClick = { open = !open },
        modifier = modifier,
        color = Color.White.copy(alpha = 0.7f),
        shape = RoundedCornerShape(4.dp),
    ) {
        Text(
            MapStyle.ATTRIBUTION,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 11.sp),
            color = Color(0xFF1B1E23),
            maxLines = if (open) 6 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
}
