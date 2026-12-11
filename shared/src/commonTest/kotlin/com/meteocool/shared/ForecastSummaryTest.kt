package com.meteocool.shared

import com.meteocool.shared.forecast.ForecastChart
import com.meteocool.shared.forecast.ForecastPlaces
import com.meteocool.shared.forecast.ForecastState
import com.meteocool.shared.forecast.ForecastSummary
import com.meteocool.shared.forecast.ForecastSummary.Duration
import com.meteocool.shared.forecast.ForecastSummary.Headline
import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.forecast.RainIntensity
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.timeline.RadarProduct
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForecastSummaryTest {
    private val now = 1_800_000_000L

    /** Two observed frames up to now, then the nowcast every five minutes. */
    private fun forecast(vararg nowcast: Double) =
        RainForecast(now - 300, 300, listOf(0.0, 0.0) + nowcast.toList(), 2, RainForecast.DEFAULT_THRESHOLD)

    @Test
    fun `approaching rain has a start and a duration and a peak`() {
        val summary = ForecastSummary.of(forecast(0.0, 0.0, 0.0, 0.0, 35.0, 42.0, 30.0, 0.0, 0.0, 0.0), now)
        assertEquals(Headline.StartsIn(RainIntensity.VERY_HEAVY, 25), summary.headline)
        assertEquals(Duration.Lasts(15), summary.duration)
        assertEquals(RainIntensity.millimetresPerHour(42.0), summary.peakMmPerHour)
    }

    @Test
    fun `falling rain says when it ends or that it goes on`() {
        val ends = RainForecast(now - 300, 300, listOf(25.0, 32.0, 31.0, 0.0, 0.0, 0.0), 2, 20.0)
        assertEquals(Headline.RainingNow(RainIntensity.HEAVY), ForecastSummary.of(ends, now).headline)
        assertEquals(Duration.EndsIn(10), ForecastSummary.of(ends, now).duration)
        val goesOn = RainForecast(now - 300, 300, listOf(25.0, 32.0, 31.0, 33.0), 2, 20.0)
        assertEquals(Duration.BeyondForecast, ForecastSummary.of(goesOn, now).duration)
    }

    @Test
    fun `dry names the end of the forecast`() {
        val dry = forecast(0.0, 0.0, 0.0)
        val summary = ForecastSummary.of(dry, now)
        assertEquals(Headline.Dry(dry.at(dry.dbz.lastIndex)), summary.headline)
        assertNull(summary.duration)
        assertNull(summary.peakMmPerHour)
    }

    @Test
    fun `the chart looks back half an hour and marks the live bar`() {
        val long = RainForecast(now - 3600, 300, List(13) { 0.0 } + List(12) { 10.0 }, 13, 20.0)
        val summary = ForecastSummary.of(long, now)
        assertEquals(now - 1800, summary.bars.first().time)
        assertEquals(6, summary.liveIndex)
        assertEquals(7, summary.firstForecastBar)
        assertEquals(listOf(-30, 0, 30, 60), summary.labels.map { it.minutes })
        assertEquals(summary.position(now), summary.nowPosition)
    }

    @Test
    fun `a time falls in the bar it starts in`() {
        val summary = ForecastSummary.of(forecast(0.0, 0.0, 0.0), now)
        assertEquals(0, summary.barOf(summary.bars[0].time - 999))
        assertEquals(1, summary.barOf(summary.bars[1].time + 100))
        assertEquals(summary.bars.lastIndex, summary.barOf(Long.MAX_VALUE))
    }

    @Test
    fun `bars take the map colour and the nowcast is fainter`() {
        val observed = assertNotNull(ForecastChart.barColour(40.0, "classic", forecast = false))
        val map = RadarLut.forPalette("classic")[RadarLut.byteOf(40.0)]
        assertEquals(map and 0xFFFFFF, observed and 0xFFFFFF)
        assertEquals(0xFF, observed ushr 24)
        val nowcast = assertNotNull(ForecastChart.barColour(40.0, "classic", forecast = true))
        assertEquals(184, nowcast ushr 24)
        assertNull(ForecastChart.barColour(0.0, "classic", false))
        assertNull(ForecastChart.barColour(null, "classic", false))
        assertNull(ForecastChart.barColour(Double.NaN, "classic", false))
    }

    @Test
    fun `bar height and touch position are clamped`() {
        assertEquals(1f, ForecastChart.barHeight(80.0))
        assertEquals(0f, ForecastChart.barHeight(-10.0))
        assertEquals(0, ForecastChart.barAt(-5f, 100f, 10))
        assertEquals(9, ForecastChart.barAt(100f, 100f, 10))
        assertEquals(4, ForecastChart.barAt(45f, 100f, 10))
        assertTrue(ForecastChart.legendToDbz("classic") > ForecastChart.LEGEND_FROM_DBZ)
    }

    @Test
    fun `column products are not reflectivity`() {
        assertTrue(ForecastChart.mapShowsReflectivity(RadarProduct.DEFAULT))
        assertTrue(ForecastChart.mapShowsReflectivity(RadarProduct("cappi2km")))
        assertTrue(!ForecastChart.mapShowsReflectivity(RadarProduct("echotop18")))
        assertTrue(!ForecastChart.mapShowsReflectivity(RadarProduct("vil")))
    }

    @Test
    fun `forecast state follows the location and the requests`() {
        val loaded = ForecastState.Loaded(forecast(0.0, 0.0, 0.0), now)
        assertEquals(ForecastState.NoLocation, ForecastState.forLocation(false, true, true, loaded))
        assertEquals(ForecastState.Locating, ForecastState.forLocation(true, false, true, loaded))
        assertEquals(ForecastState.Loading, ForecastState.forLocation(true, true, true, ForecastState.Locating))
        assertEquals(loaded, ForecastState.forLocation(true, true, true, loaded))

        // A place far away drops the old place's forecast, offline or not.
        assertEquals(ForecastState.Loading, ForecastState.forLocation(true, true, false, loaded))
        assertEquals(ForecastState.Loading, ForecastState.forLocation(true, true, false, loaded.failed(now)))

        val offline = loaded.failed(now + 60)
        assertEquals(ForecastState.Offline(loaded, now + 60), offline)
        assertEquals(offline, offline.failed(now + 120))
        assertEquals(loaded.forecast, offline.shownForecast)
        assertEquals(ForecastState.Offline(null, now), ForecastState.Loading.failed(now))
        assertEquals(ForecastState.Loaded(loaded.forecast, now + 180), offline.loaded(loaded.forecast, now + 180))
    }

    @Test
    fun `a short move keeps the chart while the new place loads`() {
        val loaded = ForecastState.Loaded(forecast(0.0, 0.0, 0.0), now)
        // A GPS fix drifting across the 100 m rounding grid used to drop to Loading: no summary, the plain slider.
        val drift = ForecastState.isNearby(53.550, 9.990, 53.5515, 9.992)
        assertTrue(drift)
        val state = ForecastState.forLocation(true, true, drift, loaded)
        assertEquals(loaded, state)
        assertNotNull(state.summary(now))
        // Still within a few kilometres, both ways; a city further it is not.
        assertTrue(ForecastState.isNearby(48.137, 11.575, 48.137, 11.640))
        assertTrue(ForecastState.isNearby(48.137, 11.575, 48.180, 11.575))
        assertTrue(!ForecastState.isNearby(48.137, 11.575, 48.537, 12.152))
    }

    @Test
    fun `fixes that drift on before a forecast arrives are measured from the shown place`() {
        val places = ForecastPlaces()
        val loaded = ForecastState.Loaded(forecast(0.0, 0.0, 0.0), now)
        assertEquals(ForecastState.Loading, places.moved(true, 48.137, 11.575, ForecastState.Loading))
        places.loaded(48.137, 11.575)
        // Each fix about 2 km on, and each cancels the fetch for the one before: none arrives.
        val first = places.moved(true, 48.137, 11.605, loaded)
        assertEquals(loaded, first)
        val failed = places.moved(true, 48.137, 11.635, first.failed(now + 30))
        assertEquals(ForecastState.Offline(loaded, now + 30), failed)
        // Over 5 km from where the forecast is for, though under 5 km from the fix before.
        assertEquals(ForecastState.Loading, places.moved(true, 48.137, 11.665, failed))
        // The old place no longer counts once its forecast is gone.
        assertEquals(ForecastState.Loading, places.moved(true, 48.137, 11.575, ForecastState.Loading))
        // A forecast arriving for the new place makes that the one to measure from.
        places.loaded(48.137, 11.665)
        assertEquals(loaded, places.moved(true, 48.137, 11.695, loaded))
    }

    @Test
    fun `a stale forecast has no summary`() {
        val state = ForecastState.Loaded(forecast(0.0, 0.0, 0.0), now)
        assertNotNull(state.summary(now))
        assertNull(state.summary(now + 7200))
        assertNull(ForecastState.Loading.summary(now))
    }
}
