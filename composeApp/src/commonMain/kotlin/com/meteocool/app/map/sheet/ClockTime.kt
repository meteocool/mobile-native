package com.meteocool.app.map.sheet

/** [seconds] (unix) as a wall-clock time in the device's locale and 12/24-hour setting, e.g. "14:05". */
expect fun clockTime(seconds: Long): String
