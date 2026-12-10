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
import com.meteocool.app.resources.map_archive_pick_date
import com.meteocool.app.resources.map_archive_pick_time
import com.meteocool.app.resources.map_cancel
import com.meteocool.app.resources.map_next
import com.meteocool.app.resources.map_show
import com.meteocool.app.alerts.formatDateTime
import com.meteocool.app.map.MapViewModel
import com.meteocool.app.map.sheet.clockTime
import com.meteocool.app.map.sheet.utcOffsetSeconds
import com.meteocool.shared.radar.LocalTime
import com.meteocool.shared.radar.RadarArchive
import com.meteocool.shared.share.MapLink
import org.jetbrains.compose.resources.stringResource

/**
 * Picks a moment in the radar archive: the day, then the time, both in the
 * device's time zone as on Android, each kept inside [coverage]; the time
 * starts at the current time of day. [onPick] gets unix seconds.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchivePicker(coverage: RadarArchive.Coverage, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    // The local midnight of the picked day, in unix seconds.
    var day by remember { mutableStateOf<Long?>(null) }
    val pickedDay = day
    if (pickedDay == null) {
        // The date picker counts days as UTC midnights of the calendar date.
        fun pickerDate(seconds: Long): Long {
            val offset = utcOffsetSeconds(seconds)
            return LocalTime.toPickerDate(LocalTime.startOfDay(seconds, offset), offset) * 1000
        }
        val firstDay = pickerDate(coverage.since)
        val lastDay = pickerDate(coverage.until)
        val state = rememberDatePickerState(
            initialSelectedDateMillis = lastDay,
            yearRange = (MapLink.frameLink(coverage.since).take(4).toInt())..(MapLink.frameLink(coverage.until).take(4).toInt() + 1),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in firstDay..lastDay
            },
        )
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(
                    onClick = {
                        val utcMidnight = state.selectedDateMillis?.div(1000) ?: return@TextButton
                        day = LocalTime.fromPickerDate(utcMidnight, utcOffsetSeconds(utcMidnight))
                    },
                    enabled = state.selectedDateMillis != null,
                ) {
                    Text(stringResource(Res.string.map_next))
                }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.map_cancel)) } },
        ) {
            DatePicker(state, title = { Text(stringResource(Res.string.map_archive_pick_date), Modifier.padding(start = 24.dp, top = 16.dp)) })
        }
    } else {
        val now = remember { MapViewModel.nowSeconds() }
        val minute = remember { LocalTime.minuteOfDay(now, utcOffsetSeconds(now)) }
        val state = rememberTimePickerState(initialHour = minute / 60, initialMinute = minute % 60, is24Hour = is24HourClock())
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(Res.string.map_archive_pick_time)) },
            text = { TimePicker(state) },
            confirmButton = {
                TextButton(onClick = { onPick(LocalTime.at(pickedDay, state.hour, state.minute)) }) {
                    Text(stringResource(Res.string.map_show))
                }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.map_cancel)) } },
        )
    }
}

/** Whether the device's clock shows 24 hours, read off its own short time format. */
private fun is24HourClock(): Boolean = clockTime(13 * 3600L - utcOffsetSeconds(13 * 3600L)).contains("13")

/** A moment of the archive in the device's time zone: day and time, or only the clock. */
internal fun archiveLabel(seconds: Long, withDay: Boolean = true): String =
    if (withDay) formatDateTime(seconds) else clockTime(seconds)
