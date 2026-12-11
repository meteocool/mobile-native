package com.meteocool.shared

import com.meteocool.shared.radar.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class LocalTimeTest {

    private val berlinWinter = 3600L
    private val newYork = -5 * 3600L

    @Test
    fun `a day starts at local midnight`() {
        // 2026-12-10 00:30 in Berlin is 2026-12-09 23:30 UTC.
        val t = Instant.parse("2026-12-09T23:30:00Z").epochSeconds
        assertEquals(Instant.parse("2026-12-09T23:00:00Z").epochSeconds, LocalTime.startOfDay(t, berlinWinter))
        assertEquals(30, LocalTime.minuteOfDay(t, berlinWinter))
        // The same moment is 18:30 the day before in New York.
        assertEquals(18 * 60 + 30, LocalTime.minuteOfDay(t, newYork))
        assertEquals(Instant.parse("2026-12-09T05:00:00Z").epochSeconds, LocalTime.startOfDay(t, newYork))
    }

    @Test
    fun `a local day becomes the date pickers utc midnight and a picked time a moment`() {
        val day = LocalTime.startOfDay(Instant.parse("2026-12-10T12:00:00Z").epochSeconds, berlinWinter)
        val picker = LocalTime.toPickerDate(day, berlinWinter)
        assertEquals(Instant.parse("2026-12-10T00:00:00Z").epochSeconds, picker)
        assertEquals(Instant.parse("2026-12-10T13:15:00Z").epochSeconds, LocalTime.at(picker, 14, 15) { berlinWinter })
    }

    @Test
    fun `a picked time on a daylight saving day uses the offset in force then`() {
        // Berlin goes to summer time at 01:00 UTC on 2026-03-29.
        val change = Instant.parse("2026-03-29T01:00:00Z").epochSeconds
        val berlin = { t: Long -> if (t < change) 3600L else 7200L }
        val picker = Instant.parse("2026-03-29T00:00:00Z").epochSeconds
        assertEquals(Instant.parse("2026-03-29T00:30:00Z").epochSeconds, LocalTime.at(picker, 1, 30, berlin))
        assertEquals(Instant.parse("2026-03-29T12:00:00Z").epochSeconds, LocalTime.at(picker, 14, 0, berlin))
    }
}
