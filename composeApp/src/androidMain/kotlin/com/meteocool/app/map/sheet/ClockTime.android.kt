package com.meteocool.app.map.sheet

import java.text.DateFormat
import java.util.Date

actual fun clockTime(seconds: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(seconds * 1000))

actual fun utcOffsetSeconds(seconds: Long): Long = java.util.TimeZone.getDefault().getOffset(seconds * 1000) / 1000L
