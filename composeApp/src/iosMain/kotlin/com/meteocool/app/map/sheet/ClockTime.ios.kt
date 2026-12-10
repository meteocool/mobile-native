package com.meteocool.app.map.sheet

import androidx.compose.runtime.Composable
import platform.Foundation.NSDate
import platform.Foundation.NSLocale
import platform.Foundation.currentLocale
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSTimeZone
import platform.Foundation.localTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970

private val formatter = NSDateFormatter().apply {
    dateStyle = NSDateFormatterNoStyle
    timeStyle = NSDateFormatterShortStyle
}

actual fun clockTime(seconds: Long): String =
    formatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(seconds.toDouble()))

// "j" is the locale's preferred hour; its pattern has an am/pm marker ("a") on a 12-hour clock.
@Composable
actual fun is24HourClock(): Boolean =
    NSDateFormatter.dateFormatFromTemplate("j", 0u, NSLocale.currentLocale)?.contains('a') != true

actual fun utcOffsetSeconds(seconds: Long): Long =
    NSTimeZone.localTimeZone.secondsFromGMTForDate(NSDate.dateWithTimeIntervalSince1970(seconds.toDouble()))
