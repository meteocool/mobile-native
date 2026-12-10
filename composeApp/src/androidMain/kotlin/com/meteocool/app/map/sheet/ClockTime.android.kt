package com.meteocool.app.map.sheet

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import java.text.DateFormat
import java.util.Date

actual fun clockTime(seconds: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(seconds * 1000))

actual fun utcOffsetSeconds(seconds: Long): Long = java.util.TimeZone.getDefault().getOffset(seconds * 1000) / 1000L

@Composable
actual fun is24HourClock(): Boolean = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
