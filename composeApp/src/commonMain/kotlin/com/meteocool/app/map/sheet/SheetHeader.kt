package com.meteocool.app.map.sheet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.map.layers.archiveLabel
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.sheet_allow_location
import com.meteocool.app.resources.sheet_archive_span
import com.meteocool.app.resources.sheet_archive_title
import com.meteocool.app.resources.sheet_checking
import com.meteocool.app.resources.sheet_location_pending
import com.meteocool.app.resources.sheet_no_location
import com.meteocool.app.resources.sheet_offline
import com.meteocool.app.resources.sheet_retry
import com.meteocool.app.resources.sheet_unavailable
import com.meteocool.app.resources.sheet_your_location
import com.meteocool.shared.forecast.ForecastState
import com.meteocool.shared.forecast.ForecastSummary
import com.meteocool.shared.radar.RadarArchive
import org.jetbrains.compose.resources.stringResource

/** The grip at the top of the sheet. */
@Composable
internal fun DragHandle(modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(top = 8.dp, bottom = 4.dp)
            .size(width = 32.dp, height = 4.dp)
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(2.dp)),
    )
}

/**
 * The headline and the line under it, for every state the forecast can be in:
 * no location, locating, loading, a forecast, offline.
 */
@Composable
internal fun HeadlineBlock(
    state: ForecastState,
    summary: ForecastSummary?,
    place: String?,
    permission: LocationPermission,
    onRequestPermission: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val titleStyle = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        when {
            state == ForecastState.NoLocation -> {
                Text(stringResource(Res.string.sheet_no_location), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (permission != LocationPermission.GRANTED) {
                    TextButton(onClick = onRequestPermission, modifier = Modifier.height(36.dp)) {
                        Text(stringResource(Res.string.sheet_allow_location))
                    }
                }
            }
            state == ForecastState.Locating -> Title(stringResource(Res.string.sheet_location_pending), titleStyle)
            state == ForecastState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Box(Modifier.width(10.dp))
                Title(stringResource(Res.string.sheet_checking), titleStyle)
            }
            summary != null -> {
                Title(SheetTexts.headline(summary.headline), titleStyle)
                SubLine(subLine(summary, place, (state as? ForecastState.Offline)?.since), retry = onRetry.takeIf { state is ForecastState.Offline })
            }
            else -> {
                Title(stringResource(Res.string.sheet_unavailable), titleStyle)
                val since = (state as? ForecastState.Offline)?.since
                if (since != null) SubLine(stringResource(Res.string.sheet_offline, clockTime(since)), retry = onRetry)
            }
        }
    }
}

/**
 * The headline while a past [window] is open: the nowcast speaks of now, so the
 * sheet names the archive and the span it shows instead.
 */
@Composable
internal fun ArchiveHeadline(window: RadarArchive.Window, modifier: Modifier = Modifier) {
    val titleStyle = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Title(stringResource(Res.string.sheet_archive_title), titleStyle)
        SubLine(stringResource(Res.string.sheet_archive_span, archiveLabel(window.start), archiveLabel(window.end, withDay = false)), retry = null)
    }
}

@Composable
private fun Title(text: String, style: androidx.compose.ui.text.TextStyle) {
    Text(text, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun SubLine(text: String, retry: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (retry != null) {
            TextButton(onClick = retry, modifier = Modifier.height(32.dp)) { Text(stringResource(Res.string.sheet_retry)) }
        }
    }
}

/** "Berlin · lasts 15 min · peak 3.2 mm/h" ("Your location" without a name), and when the requests fail, since when. */
@Composable
private fun subLine(summary: ForecastSummary, place: String?, offlineSince: Long?): String = listOfNotNull(
    place ?: stringResource(Res.string.sheet_your_location),
    summary.duration?.let { SheetTexts.duration(it) },
    summary.peakMmPerHour?.let { SheetTexts.peak(it) },
    offlineSince?.let { stringResource(Res.string.sheet_offline, clockTime(it)) },
).joinToString(" · ")
