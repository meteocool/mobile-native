package com.meteocool.shared

import com.meteocool.shared.forecast.ForecastHeadline
import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.forecast.RainIntensity
import com.meteocool.shared.widget.WidgetNowcast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WidgetNowcastTest {
    private val now = 1_800_000_000L
    private fun forecast(vararg values: Double?) = RainForecast(now, 300, values.toList(), 1, 20.0)

    @Test fun `no forecast is unavailable without bars`() {
        val n = WidgetNowcast.of(null, now)
        assertEquals(ForecastHeadline.Unavailable, n.headline)
        assertEquals(WidgetNowcast.Kind.UNAVAILABLE, n.kind)
        assertNull(n.updated)
        assertTrue(n.bars.isEmpty())
        assertNull(n.peakDbz)
    }

    @Test fun `bars start at the current step and dry steps are flat`() {
        val n = WidgetNowcast.of(forecast(0.0, 0.0, 35.0, 45.0, 0.0, 0.0), now + 310)
        assertEquals(now + 300, n.start)
        assertEquals(5, n.bars.size)
        assertEquals(0f, n.bars[0].height)
        assertNull(n.bars[0].level)
        assertEquals(RainIntensity.HEAVY, n.bars[1].level)
        assertTrue(n.bars[2].height > n.bars[1].height)
        assertEquals(45.0, n.peakDbz)
        assertEquals(WidgetNowcast.Kind.STARTS_IN, n.kind)
        assertEquals(RainIntensity.VERY_HEAVY, n.level)
        assertEquals(5, n.minutes)
    }

    @Test fun `a dry forecast has no peak and no level`() {
        val n = WidgetNowcast.of(forecast(0.0, 0.0, 0.0), now)
        assertEquals(ForecastHeadline.Dry, n.headline)
        assertNull(n.peakDbz)
        assertEquals(-1, n.level)
        assertEquals(-1, n.minutes)
    }

    @Test fun `bars stop after two hours`() {
        val n = WidgetNowcast.of(forecast(*Array(40) { 0.0 }), now)
        assertEquals(WidgetNowcast.MAX_BARS, n.bars.size)
    }

    @Test fun `bars carry their dbz and colour in the chosen palette`() {
        val n = WidgetNowcast.sample(1_800_000_000L)
        assertEquals(WidgetNowcast.Kind.STARTS_IN, n.kind)
        val colours = n.colours("classic")
        assertEquals(n.bars.size, colours.size)
        n.bars.zip(colours).forEach { (bar, colour) -> assertEquals(bar.level == null, colour == null) }
        assertTrue(!n.bars.first().forecast && n.bars.drop(1).all { it.forecast })
        assertTrue(n.bars.any { it.level != null })
    }

    @Test fun `bars at or barely above 0 dBZ get no palette colour`() {
        val colours = WidgetNowcast.of(forecast(0.0, 1.0, 35.0), now).colours("classic")
        assertNull(colours[0])
        assertNull(colours[1])
        assertTrue(colours[2] != null)
    }
}
