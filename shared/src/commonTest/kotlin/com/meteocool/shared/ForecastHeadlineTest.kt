package com.meteocool.shared

import com.meteocool.shared.forecast.ForecastHeadline
import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.forecast.RainIntensity
import kotlin.test.Test
import kotlin.test.assertEquals

class ForecastHeadlineTest {
    private val now = 1_800_000_000L

    /** Two observed frames up to now, then the nowcast every five minutes. */
    private fun forecast(vararg nowcast: Double) =
        RainForecast(now - 300, 300, listOf(0.0, 0.0) + nowcast.toList(), 2, RainForecast.DEFAULT_THRESHOLD)

    @Test
    fun `rain on its way says how strong and how soon`() {
        val headline = ForecastHeadline.of(forecast(0.0, 0.0, 0.0, 0.0, 35.0, 42.0, 30.0, 0.0, 0.0), now)
        assertEquals(ForecastHeadline.StartsIn(RainIntensity.VERY_HEAVY, 25), headline)
        assertEquals("Intense rain in 25 min", headline.text)
    }

    @Test
    fun `rain falling now is named by its peak`() {
        val raining = RainForecast(now - 300, 300, listOf(25.0, 32.0, 31.0, 0.0, 0.0), 2, 20.0)
        assertEquals(ForecastHeadline.RainingNow(RainIntensity.HEAVY), ForecastHeadline.of(raining, now))
    }

    @Test
    fun `no rain and no forecast are told apart`() {
        assertEquals(ForecastHeadline.Dry, ForecastHeadline.of(forecast(0.0, 0.0, 0.0), now))
        assertEquals(ForecastHeadline.Unavailable, ForecastHeadline.of(null, now))
        assertEquals(ForecastHeadline.Unavailable, ForecastHeadline.of(forecast(0.0, 0.0), now + 7200))
    }

    @Test
    fun `intensity levels follow the reflectivity bounds`() {
        assertEquals(null, RainIntensity.level(4.9))
        assertEquals(RainIntensity.LIGHT, RainIntensity.level(5.0))
        assertEquals(RainIntensity.RAIN, RainIntensity.level(20.0))
        assertEquals(RainIntensity.EXTREME, RainIntensity.level(55.0))
    }
}
