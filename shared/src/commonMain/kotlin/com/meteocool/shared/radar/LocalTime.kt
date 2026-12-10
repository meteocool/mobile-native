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

    /**
     * The moment [hour]:[minute] local time on the calendar date [pickerDate]
     * (its UTC midnight, as a date picker gives it). [offsetAt] is the time
     * zone's offset at a moment, so a daylight saving change that day is
     * respected: the wall time is converted with the offset in force then,
     * not the one at midnight.
     */
    fun at(pickerDate: Long, hour: Int, minute: Int, offsetAt: (Long) -> Long): Long {
        val wall = pickerDate + hour * 3600L + minute * 60L
        return wall - offsetAt(wall - offsetAt(wall))
    }

    /**
     * A local day as UTC midnight of the same calendar date, which is how a
     * date picker counts days.
     */
    fun toPickerDate(dayStart: Long, offset: Long): Long = dayStart + offset
}
