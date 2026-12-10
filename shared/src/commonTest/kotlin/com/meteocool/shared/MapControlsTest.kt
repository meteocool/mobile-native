package com.meteocool.shared

import com.meteocool.shared.map.FeatureDetail
import com.meteocool.shared.map.Locate
import com.meteocool.shared.map.LocateState
import com.meteocool.shared.map.LocateStep
import com.meteocool.shared.overlays.LightningStrikes
import com.meteocool.shared.overlays.OverlayGeoJson
import com.meteocool.shared.radar.LocalTime
import com.meteocool.shared.radar.RadarClock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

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

class LocateTest {

    @Test
    fun `a press goes off active tracking and back off`() {
        assertEquals(LocateStep(LocateState.ACTIVE, focus = true), Locate.press(LocateState.OFF, permitted = true))
        assertEquals(LocateStep(LocateState.TRACKING, focus = true, zoom = true), Locate.press(LocateState.ACTIVE, permitted = true))
        assertEquals(LocateStep(LocateState.OFF), Locate.press(LocateState.TRACKING, permitted = true))
    }

    @Test
    fun `without permission the press asks for it first`() {
        assertEquals(LocateStep(LocateState.OFF, requestPermission = true), Locate.press(LocateState.OFF, permitted = false))
        assertEquals(LocateState.OFF, Locate.initial(permitted = false))
        assertEquals(LocateState.ACTIVE, Locate.initial(permitted = true))
    }

    @Test
    fun `moving the map by hand stops following only`() {
        assertEquals(LocateState.ACTIVE, Locate.gesture(LocateState.TRACKING))
        assertEquals(LocateState.ACTIVE, Locate.gesture(LocateState.ACTIVE))
        assertEquals(LocateState.OFF, Locate.gesture(LocateState.OFF))
    }
}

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
    fun `picked times and the date pickers utc midnight round trip`() {
        val day = LocalTime.startOfDay(Instant.parse("2026-12-10T12:00:00Z").epochSeconds, berlinWinter)
        assertEquals(Instant.parse("2026-12-10T13:15:00Z").epochSeconds, LocalTime.at(day, 14, 15))
        val picker = LocalTime.toPickerDate(day, berlinWinter)
        assertEquals(Instant.parse("2026-12-10T00:00:00Z").epochSeconds, picker)
        assertEquals(day, LocalTime.fromPickerDate(picker, berlinWinter))
    }
}

class FeatureDetailTest {

    private fun props(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test
    fun `a storm cell carries severity hail echo motion and last seen`() {
        val detail = FeatureDetail.of(
            "storm-cells",
            props("""{"severity":2,"hail":true,"peak_dbz":57.6,"speed_kmh":41.2,"heading_deg":-90,"last_seen":1800}"""),
        )
        assertEquals(FeatureDetail.Storm(2, true, 58, 41, 270, 1800), detail)
        assertEquals(FeatureDetail.Storm(0, false, null, null, null, null), FeatureDetail.of("storm-cells", JsonObject(emptyMap())))
    }

    @Test
    fun `stations and lightning are read from their own layers`() {
        assertEquals(FeatureDetail.Station("Berlin", "12.4°"), FeatureDetail.of("station-labels", props("""{"label":"12.4°","name":"Berlin"}""")))
        assertNull(FeatureDetail.of("station-arrows", props("""{"name":"Berlin"}""")))
        assertEquals(FeatureDetail.Lightning(1_796_000_000), FeatureDetail.of("lightning", props("""{"time_wall":"1796000000.4"}""")))
        assertEquals(FeatureDetail.Lightning(1_796_000_000), FeatureDetail.of("lightning", props("""{"time_wall":1796000000}""")))
        assertEquals(FeatureDetail.Lightning(1_796_000_000), FeatureDetail.of("lightning-recent", props("""{"time_wall":1796000000}""")))
        assertNull(FeatureDetail.of("radar", props("""{"severity":2}""")))
    }

    @Test
    fun `storm cells keep what a tap shows`() {
        val now = Instant.parse("2026-12-10T09:30:00Z").epochSeconds
        val storms = """
            {"type":"FeatureCollection","features":[
              {"type":"Feature","geometry":{"type":"Point","coordinates":[5.86,53.28]},
               "properties":{"id":"a","last_seen":"2026-12-10T09:20:00Z","severity":2,"peak_dbz":55.5,"speed_kmh":30,"heading_deg":45}}
            ]}
        """.trimIndent()
        val cell = Json.parseToJsonElement(OverlayGeoJson.storms(storms, now)).jsonObject.getValue("features").jsonArray
            .single().jsonObject.getValue("properties").jsonObject
        assertEquals(now - 600, cell.getValue("last_seen").jsonPrimitive.long)
        assertEquals(FeatureDetail.Storm(2, false, 56, 30, 45, now - 600), FeatureDetail.of("storm-cells", cell))
    }
}

class LightningStrikesTest {

    @Test
    fun `strikes in projected metres become points in degrees with seconds`() {
        // Berlin, 13.4 E 52.52 N, in EPSG:3857.
        val json = """{"strikes":[{"lat":6894699.8,"lon":1491681.0,"time_wall":1796000000400},{"lat":1.0}]}"""
        val features = Json.parseToJsonElement(LightningStrikes.geoJson(json)!!).jsonObject.getValue("features").jsonArray
        val strike = features.single().jsonObject
        val (lon, lat) = strike.getValue("geometry").jsonObject.getValue("coordinates").jsonArray.map { it.jsonPrimitive.double }
        assertEquals(13.4, lon, 0.001)
        assertEquals(52.52, lat, 0.001)
        assertEquals(1_796_000_000, strike.getValue("properties").jsonObject.getValue("time_wall").jsonPrimitive.long)
    }

    @Test
    fun `degrees pass through and a broken answer is null`() {
        val json = """{"strikes":[{"lat":48.1,"lon":11.6,"time_wall":1796000000}]}"""
        val coordinates = Json.parseToJsonElement(LightningStrikes.geoJson(json)!!).jsonObject.getValue("features").jsonArray
            .single().jsonObject.getValue("geometry").jsonObject.getValue("coordinates").jsonArray.map { it.jsonPrimitive.double }
        assertEquals(listOf(11.6, 48.1), coordinates)
        assertNull(LightningStrikes.geoJson("<html>"))
    }

    @Test
    fun `the baseline is the newest tile strike but at most the api window back`() {
        val now = 1_796_000_000L
        assertEquals(now - 600, LightningStrikes.baseline(now - 600, now))
        assertEquals(now - LightningStrikes.MAX_BACK_SECONDS, LightningStrikes.baseline(now - 7200, now))
        assertEquals(now - LightningStrikes.MAX_BACK_SECONDS, LightningStrikes.baseline(null, now))
    }
}
