package com.meteocool.app.map.sheet

import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.dateWithTimeIntervalSince1970

private val formatter = NSDateFormatter().apply {
    dateStyle = NSDateFormatterNoStyle
    timeStyle = NSDateFormatterShortStyle
}

actual fun clockTime(seconds: Long): String =
    formatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(seconds.toDouble()))
