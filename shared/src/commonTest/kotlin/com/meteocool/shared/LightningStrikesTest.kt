package com.meteocool.shared

import com.meteocool.shared.overlays.LightningStrikes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
