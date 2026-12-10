package com.meteocool.shared

import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.settings.StoredAppSettings
import com.meteocool.shared.widget.WidgetConfig
import com.meteocool.shared.widget.WidgetConfigs
import com.meteocool.shared.widget.WidgetForecast
import com.meteocool.shared.widget.WidgetKind
import com.meteocool.shared.widget.WidgetMap
import com.meteocool.shared.widget.WidgetPlace
import com.meteocool.shared.widget.WidgetRange
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WidgetConfigTest {
    private val berlin = WidgetPlace("Berlin", 52.52, 13.405)

    @Test
    fun `a config survives the round trip`() {
        val config = WidgetConfig(WidgetKind.PLACES, listOf(WidgetPlace.CURRENT, berlin), WidgetRange.ALL, 8.0, 2, 26, false, 2)
        assertEquals(config, WidgetConfig.decode(WidgetConfig.encode(config)))
    }

    @Test
    fun `the defaults are the Android app's`() {
        val config = WidgetConfig(WidgetKind.FORECAST)
        assertEquals(listOf(WidgetPlace.CURRENT), config.places)
        assertEquals(WidgetRange.TWO_HOURS, config.range)
        assertEquals(9.5, config.zoom)
        assertEquals(1, config.overlay)
        assertNull(config.threshold)
        assertTrue(config.showMap)
        assertEquals(1, config.dialHours)
        assertTrue(config.valid())
    }

    @Test
    fun `out of range configs are rejected`() {
        val base = WidgetConfig(WidgetKind.PLACES)
        assertFalse(base.copy(places = emptyList()).valid())
        assertFalse(base.copy(places = List(7) { berlin }).valid())
        assertFalse(base.copy(zoom = 10.0).valid())
        assertFalse(base.copy(overlay = 3).valid())
        assertFalse(base.copy(threshold = 21).valid())
        assertFalse(base.copy(dialHours = 3).valid())
        assertFalse(base.copy(places = listOf(WidgetPlace("", 1.0, 1.0))).valid())
        assertFalse(base.copy(places = listOf(WidgetPlace("x".repeat(201), 1.0, 1.0))).valid())
        assertFalse(base.copy(places = listOf(WidgetPlace("Nowhere", 91.0, 0.0))).valid())
        assertFalse(base.copy(places = listOf(WidgetPlace("Half", 10.0, null))).valid())
        // Only the Places widget shows more than one place.
        assertFalse(WidgetConfig(WidgetKind.RADAR, listOf(berlin, berlin)).valid())
    }

    @Test
    fun `unreadable or invalid text decodes to null`() {
        assertNull(WidgetConfig.decode(""))
        assertNull(WidgetConfig.decode("{"))
        assertNull(WidgetConfig.decode("""{"kind":"RADAR","zoom":3.0}"""))
        assertNull(WidgetConfig.decode("""{"kind":"WEATHER"}"""))
    }

    @Test
    fun `configs are stored per widget id`() {
        val settings = StoredAppSettings(MapSettings())
        val radar = WidgetConfig(WidgetKind.RADAR, listOf(berlin))
        WidgetConfigs.save(settings, 7, radar)
        WidgetConfigs.save(settings, 8, WidgetConfig(WidgetKind.CLOCK))
        assertEquals(radar, WidgetConfigs.load(settings, 7))
        assertEquals(WidgetKind.CLOCK, WidgetConfigs.load(settings, 8)?.kind)
        WidgetConfigs.delete(settings, 7)
        assertNull(WidgetConfigs.load(settings, 7))
        assertFailsWith<IllegalArgumentException> { WidgetConfigs.save(settings, 9, radar.copy(zoom = 1.0)) }
    }

    @Test
    fun `the Places widget fits fewer rows when shorter or with larger text`() {
        assertEquals(6, WidgetConfigs.visiblePlaceCount(600, 1f))
        assertEquals(2, WidgetConfigs.visiblePlaceCount(240, 1f))
        assertEquals(1, WidgetConfigs.visiblePlaceCount(100, 1f))
        assertTrue(WidgetConfigs.visiblePlaceCount(400, 2f) < WidgetConfigs.visiblePlaceCount(400, 1f))
    }

    @Test
    fun `the threshold falls back to the app's intensity`() {
        assertEquals(26, WidgetConfig(WidgetKind.FORECAST, threshold = 26).thresholdOr(36))
        assertEquals(36, WidgetConfig(WidgetKind.FORECAST).thresholdOr(36))
        assertEquals(20, WidgetConfig(WidgetKind.FORECAST).thresholdOr(99))
    }

    @Test
    fun `the Radar widget chart is the next hour and only Radar and Forecast show a map`() {
        assertEquals(WidgetRange.HOUR, WidgetConfig(WidgetKind.RADAR, range = WidgetRange.ALL).chartRange)
        assertEquals(WidgetRange.ALL, WidgetConfig(WidgetKind.FORECAST, range = WidgetRange.ALL).chartRange)
        assertTrue(WidgetConfig(WidgetKind.RADAR).showsMap)
        assertTrue(WidgetConfig(WidgetKind.FORECAST).showsMap)
        assertFalse(WidgetConfig(WidgetKind.FORECAST, showMap = false).showsMap)
        assertFalse(WidgetConfig(WidgetKind.CLOCK).showsMap)
    }

    @Test
    fun `the map url asks the backend for a logo-free preview`() {
        assertEquals(
            "https://api.meteocool.com/v3/preview/og.png?latLonZ=52.5200,-13.4050,9.5&aspectRatio=wide&logo=false&colormap=classic",
            WidgetMap.url("https://api.meteocool.com", 52.52, -13.405, 9.5, true, "classic"),
        )
    }
}

class WidgetForecastTest {
    // Six observed steps (the last at 1500), then 24 forecast steps.
    private val start = 1_000_000_200L - 5 * 300

    private fun forecast(dbz: (Int) -> Double?, observed: Int = 6) =
        RainForecast(start, 300, List(30, dbz), observed, threshold = 20.0)

    private val now = start + 5 * 300 + 60

    @Test
    fun `dry through the forecast's end`() {
        val f = WidgetForecast.of(forecast({ 0.0 }), now, WidgetRange.TWO_HOURS, 1)!!
        assertEquals(WidgetForecast.Summary.DryThrough(start + 29 * 300), f.summary)
        assertEquals(start + 5 * 300, f.asOf)
    }

    @Test
    fun `rain on its way names its start`() {
        val f = WidgetForecast.of(forecast({ if (it >= 10) 30.0 else 0.0 }), now, WidgetRange.TWO_HOURS, 1)!!
        assertEquals(WidgetForecast.Summary.RainFrom(start + 10 * 300), f.summary)
    }

    @Test
    fun `rain now names its end or none within the forecast`() {
        val ending = WidgetForecast.of(forecast({ if (it < 12) 30.0 else 0.0 }), now, WidgetRange.TWO_HOURS, 1)!!
        assertTrue(ending.summary is WidgetForecast.Summary.RainUntil)
        assertTrue((ending.summary as WidgetForecast.Summary.RainUntil).end != null)
        val lasting = WidgetForecast.of(forecast({ 30.0 }), now, WidgetRange.TWO_HOURS, 1)!!
        assertEquals(WidgetForecast.Summary.RainUntil(null), lasting.summary)
    }

    @Test
    fun `no forecast or a stale one is unavailable`() {
        assertNull(WidgetForecast.of(null, now, WidgetRange.HOUR, 1))
        assertNull(WidgetForecast.of(forecast({ 0.0 }), now + 3 * 3600, WidgetRange.HOUR, 1))
    }

    @Test
    fun `the chart covers the range around the newest observation`() {
        val f = forecast({ it.toDouble() })
        val hour = WidgetForecast.of(f, now, WidgetRange.HOUR, 1)!!
        assertEquals(12, hour.chart.size)
        assertEquals(6.0, hour.chart.first().dbz)
        assertTrue(hour.chart.all { it.forecast })
        val around = WidgetForecast.of(f, now, WidgetRange.AROUND_NOW, 1)!!
        assertEquals(0.0, around.chart.first().dbz)
        assertEquals(24, around.chart.size)
        assertFalse(around.chart.first().forecast)
        // ALL runs out where the forecast does.
        assertEquals(30, WidgetForecast.of(f, now, WidgetRange.ALL, 1)!!.chart.size)
    }

    @Test
    fun `steps at or above the threshold are strong`() {
        val f = WidgetForecast.of(forecast({ if (it % 2 == 0) 25.0 else 15.0 }), now, WidgetRange.HOUR, 1)!!
        assertEquals(f.chart.map { it.dbz == 25.0 }, f.chart.map { it.strong })
    }

    @Test
    fun `the dial has twelve steps an hour and pads past the forecast`() {
        val f = forecast({ 30.0 })
        assertEquals(12, WidgetForecast.of(f, now, WidgetRange.HOUR, 1)!!.dial.size)
        val two = WidgetForecast.of(f, now, WidgetRange.HOUR, 2)!!.dial
        assertEquals(24, two.size)
        assertEquals(start + 5 * 300, two.first().time)
        assertTrue(two.all { it.dbz != null })
        val short = RainForecast(start, 300, List(12) { 30.0 }, 6, 20.0)
        val padded = WidgetForecast.of(short, now, WidgetRange.HOUR, 2)!!.dial
        assertEquals(24, padded.size)
        assertNull(padded.last().dbz)
    }

    @Test
    fun `the sample shows rain on its way`() {
        assertTrue(WidgetForecast.sample(1_000_000_000L).summary is WidgetForecast.Summary.RainFrom)
    }

    @Test
    fun `the sample works for every range the gallery shows`() {
        for (range in com.meteocool.shared.widget.WidgetRange.entries) {
            val sample = WidgetForecast.sample(1_000_000_000L, range)
            assertTrue(sample.chart.isNotEmpty(), "$range")
            assertTrue(sample.summary is WidgetForecast.Summary.RainFrom, "$range")
        }
    }
}

class PlaceSearchTest {
    @Test
    fun `a label joins the parts without blanks or repeats`() {
        assertEquals("Berlin, Germany", com.meteocool.shared.widget.PlaceSearch.label("Berlin", " ", "Berlin", null, "Germany", fallback = "x"))
        assertEquals("query", com.meteocool.shared.widget.PlaceSearch.label(null, "", fallback = "query"))
        assertEquals(WidgetPlace.MAX_NAME, com.meteocool.shared.widget.PlaceSearch.label("y".repeat(300), fallback = "x").length)
    }

    @Test
    fun `coordinates name the hemisphere`() {
        assertEquals("52.52, 13.41", com.meteocool.shared.widget.PlaceSearch.coordinates(52.52, 13.406))
        assertEquals("-33.87, 151.21", com.meteocool.shared.widget.PlaceSearch.coordinates(-33.8688, 151.2093))
        assertEquals("40.71, -74.01", com.meteocool.shared.widget.PlaceSearch.coordinates(40.7128, -74.006))
    }
}
