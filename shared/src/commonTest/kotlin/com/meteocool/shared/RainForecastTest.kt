package com.meteocool.shared

import com.meteocool.shared.forecast.RainForecast
import kotlin.test.*

class RainForecastTest {
    private val now = 1_800_000_000L
    private fun forecast(vararg values: Double?) = RainForecast(now, 300, values.toList(), 1, 20.0)

    @Test fun `missing and stale observations never mean dry`() {
        assertEquals(RainForecast.Phase.Unavailable, forecast(null, 0.0, 0.0).phase(now))
        assertEquals(RainForecast.Phase.Unavailable, forecast(0.0, null, 0.0).phase(now))
        assertEquals(RainForecast.Phase.Unavailable, forecast(0.0, 0.0, 0.0).phase(now + 3600))
        assertEquals(RainForecast.Phase.Unavailable, forecast(0.0, 0.0).copy(observed = 0).phase(now))
        assertEquals(RainForecast.Phase.Unavailable, forecast(0.0, Double.NaN).phase(now))
        assertEquals(RainForecast.Phase.Unavailable, forecast(0.0, 0.0).phase(now - 300))
    }

    @Test fun `a drizzle dip does not split one rain`() {
        val f = forecast(24.0, 13.0, 24.0, 0.0, 0.0)
        assertEquals(RainForecast.Phase.Raining(now + 900), f.phase(now))
        assertEquals(RainForecast.Phase.Approaching(now + 300, now + 600), forecast(0.0, 24.0, 0.0, 0.0).phase(now))
        assertEquals(RainForecast.Phase.Dry, forecast(0.0, 0.0, 0.0).phase(now))
    }

    @Test fun `a series without any reflectivity lies outside radar coverage`() {
        assertTrue(forecast(null, null, null).outsideCoverage)
        assertFalse(forecast(null, -32.5, null).outsideCoverage)
        assertFalse(forecast(0.0, 0.0).outsideCoverage)
        assertFalse(forecast().outsideCoverage)
        // Shaped like a real response outside coverage (New York, Dec 2026): full frames with tiles and
        // values but no dbz, the observations first, then the nowcast, then empty padding frames.
        fun frame(time: Long, source: String) = "\"$time\":" + """{"processed_time":${time + 180},"upstream_time":${time + 60},""" +
            """"tile_id":"t$time","source":"$source","filename":"scratch;live_composite/ch/$time.tif",""" +
            """"tiles":{"3":{"x":4,"y":5,"w":1,"h":1,"bits":"gA=="},"8":{"x":130,"y":163,"w":7,"h":6,"bits":"COHz/8EA"}},""" +
            """"values":{"tile_id":"t$time","encoding":"rvp6-u8"},"dbz":null}"""
        val frames = listOf(frame(now, "observation"), frame(now + 300, "observation"), frame(now + 600, "nowcast_phys"),
            frame(now + 900, "nowcast_phys"), "\"${now + 1200}\":null", "\"${now + 1500}\":null")
        val outside = RainForecast.fromTimeseries("""{"frames":{${frames.joinToString(",")}},"products":[],"replay":false}""", 20.0)!!
        assertEquals(4, outside.dbz.size)
        assertEquals(2, outside.observed)
        assertTrue(outside.outsideCoverage)
    }

    @Test fun `continuing rain has no invented end`() {
        assertEquals(RainForecast.Phase.Raining(null), forecast(25.0, 24.0, 24.0).phase(now))
    }

    @Test fun `parser sorts times and rejects irregular or malformed frames`() {
        val good = """{"frames":{"1800000300":{"dbz":0,"source":"forecast"},"1800000000":{"dbz":24,"source":"observation"}}}"""
        val parsed = RainForecast.fromTimeseries(good, 20.0)!!
        assertEquals(listOf(24.0, 0.0), parsed.dbz)
        assertEquals(1, parsed.observed)
        assertNull(RainForecast.fromTimeseries("{}", 20.0))
        assertNull(RainForecast.fromTimeseries(good.replace("1800000300", "wrong"), 20.0))
        assertNull(RainForecast.fromTimeseries(good.replace("\"dbz\":24", "\"dbz\":\"dry\""), 20.0))
    }

    @Test fun `empty frames past the horizon end the series empty frames inside it do not`() {
        fun frame(time: Long, body: String) = "\"$time\":$body"
        val observation = frame(now, """{"dbz":0,"source":"observation"}""")
        val rain = frame(now + 300, """{"dbz":24,"source":"nowcast_phys"}""")
        val dry = frame(now + 600, """{"dbz":0,"source":"nowcast_phys"}""")
        val padded = RainForecast.fromTimeseries(
            """{"frames":{$observation,$rain,$dry,${frame(now + 900, "null")},${frame(now + 1200, "null")}}}""", 20.0)!!
        assertEquals(listOf(0.0, 24.0, 0.0), padded.dbz)
        assertEquals(1, padded.observed)
        assertEquals(RainForecast.Phase.Approaching(now + 300, null), padded.phase(now))

        val gap = RainForecast.fromTimeseries(
            """{"frames":{$observation,${frame(now + 300, "null")},$dry}}""", 20.0)!!
        assertEquals(RainForecast.Phase.Unavailable, gap.phase(now))
        assertNull(RainForecast.fromTimeseries("""{"frames":{$observation,${frame(now + 300, "null")}}}""", 20.0))
    }
}
