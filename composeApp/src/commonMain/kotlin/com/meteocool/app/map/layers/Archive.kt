package com.meteocool.app.map.layers

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.map_archive_leave
import com.meteocool.app.resources.map_archive_pick_date
import com.meteocool.app.resources.map_archive_pick_time
import com.meteocool.app.resources.map_archive_span
import com.meteocool.app.resources.map_cancel
import com.meteocool.app.resources.map_next
import com.meteocool.app.resources.map_show
import com.meteocool.shared.radar.RadarArchive
import com.meteocool.shared.share.MapLink
import org.jetbrains.compose.resources.stringResource

private const val DAY_MS = 86_400_000L

/**
 * Picks a moment in the radar archive: the day, then the time (UTC, as the
 * archive's grid), each kept inside [coverage]. [onPick] gets unix seconds.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchivePicker(coverage: RadarArchive.Coverage, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    var day by remember { mutableStateOf<Long?>(null) }
    val pickedDay = day
    if (pickedDay == null) {
        val firstDay = coverage.since * 1000 / DAY_MS * DAY_MS
        val lastDay = coverage.until * 1000 / DAY_MS * DAY_MS
        val state = rememberDatePickerState(
            initialSelectedDateMillis = lastDay,
            yearRange = (MapLink.frameLink(coverage.since).take(4).toInt())..(MapLink.frameLink(coverage.until).take(4).toInt()),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in firstDay..lastDay
            },
        )
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = { day = state.selectedDateMillis?.div(1000) }, enabled = state.selectedDateMillis != null) {
                    Text(stringResource(Res.string.map_next))
                }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.map_cancel)) } },
        ) {
            DatePicker(state, title = { Text(stringResource(Res.string.map_archive_pick_date), Modifier.padding(start = 24.dp, top = 16.dp)) })
        }
    } else {
        val state = rememberTimePickerState(initialHour = 12, initialMinute = 0, is24Hour = true)
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(Res.string.map_archive_pick_time)) },
            text = { TimePicker(state) },
            confirmButton = {
                TextButton(onClick = { onPick(pickedDay + state.hour * 3600L + state.minute * 60L) }) {
                    Text(stringResource(Res.string.map_show))
                }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.map_cancel)) } },
        )
    }
}

/** "Archive · from – to" over the map while a past window shows, with the way back to live. */
@Composable
fun ArchiveBanner(window: RadarArchive.Window, onLive: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shadowElevation = 4.dp,
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.map_archive_span, utcLabel(window.start), utcLabel(window.end, withDay = false)),
                style = MaterialTheme.typography.labelLarge,
            )
            TextButton(onClick = onLive) { Text(stringResource(Res.string.map_archive_leave)) }
        }
    }
}

/** A time on the archive's UTC grid: "2026-12-10 11:55 UTC", or only the clock. */
internal fun utcLabel(seconds: Long, withDay: Boolean = true): String {
    val s = MapLink.frameLink(seconds)
    val clock = "${s.substring(9, 11)}:${s.substring(11, 13)} UTC"
    return if (withDay) "${s.substring(0, 4)}-${s.substring(4, 6)}-${s.substring(6, 8)} $clock" else clock
}
