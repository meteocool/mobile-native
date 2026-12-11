package com.meteocool.app.map.sheet

import androidx.compose.runtime.Composable

/** [seconds] (unix) as a wall-clock time in the device's locale and 12/24-hour setting, e.g. "14:05". */
expect fun clockTime(seconds: Long): String

/** The device's offset from UTC at [seconds] (unix), in seconds, daylight saving included. */
expect fun utcOffsetSeconds(seconds: Long): Long

/** Whether the device's clock shows 24 hours: the system setting on Android, the locale's hour format on iOS. */
@Composable
expect fun is24HourClock(): Boolean
