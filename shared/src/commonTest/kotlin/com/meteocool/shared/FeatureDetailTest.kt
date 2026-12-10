package com.meteocool.shared

import com.meteocool.shared.map.FeatureDetail
import com.meteocool.shared.overlays.OverlayGeoJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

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
