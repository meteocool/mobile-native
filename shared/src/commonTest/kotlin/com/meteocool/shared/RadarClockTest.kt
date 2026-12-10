package com.meteocool.shared

import com.meteocool.shared.radar.RadarClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RadarClockTest {

    @Test
    fun `ages read as just now minutes hours or minutes ahead`() {
        assertEquals(RadarClock.Age.JustNow, RadarClock.age(1000, 1059))
        assertEquals(RadarClock.Age.MinutesAgo(3), RadarClock.age(1000, 1000 + 3 * 60 + 10))
        assertEquals(RadarClock.Age.HoursAgo(2), RadarClock.age(0, 2 * 3600 + 59 * 60))
        assertEquals(RadarClock.Age.InMinutes(5), RadarClock.age(1300, 1000))
    }

    @Test
    fun `the chip is live outdated after fifteen minutes past or forecast`() {
        val newest = 10_000L
        assertNull(RadarClock.chip(null, null, newest))
        assertEquals(RadarClock.Kind.LIVE, RadarClock.chip(newest, null, newest + 600)!!.kind)
        assertEquals(RadarClock.Kind.OUTDATED, RadarClock.chip(newest, null, newest + 901)!!.kind)
        assertEquals(RadarClock.Kind.PAST, RadarClock.chip(newest, newest - 300, newest + 60)!!.kind)
        val forecast = RadarClock.chip(newest, newest + 900, newest + 60)!!
        assertEquals(RadarClock.Kind.FORECAST, forecast.kind)
        assertEquals(newest + 900, forecast.time)
    }
}
