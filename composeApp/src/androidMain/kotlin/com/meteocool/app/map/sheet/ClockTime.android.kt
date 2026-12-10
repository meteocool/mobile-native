package com.meteocool.app.map.sheet

import java.text.DateFormat
import java.util.Date

actual fun clockTime(seconds: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(seconds * 1000))
