package com.meteocool.shared.radar

/**
 * Local calendar arithmetic for the archive picker, from a UTC offset in
 * seconds. Pure, so the picker's conversions are tested once.
 */
object LocalTime {
    private const val DAY = 86_400L

    /** Midnight of [seconds]' local day, as unix seconds. */
    fun startOfDay(seconds: Long, offset: Long): Long = (seconds + offset).floorDiv(DAY) * DAY - offset

    /** Minutes since local midnight of [seconds]. */
    fun minuteOfDay(seconds: Long, offset: Long): Int = ((seconds + offset).mod(DAY) / 60).toInt()

    /** The moment [hour]:[minute] local time on the local day that starts at [dayStart]. */
    fun at(dayStart: Long, hour: Int, minute: Int): Long = dayStart + hour * 3600L + minute * 60L

    /**
     * A local day as UTC midnight of the same calendar date, which is how a
     * date picker counts days, and back.
     */
    fun toPickerDate(dayStart: Long, offset: Long): Long = dayStart + offset

    fun fromPickerDate(utcMidnight: Long, offset: Long): Long = utcMidnight - offset
}
