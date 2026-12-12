package com.meteocool.app.map

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

/** [MapStyle]: the scrub preview's layer. */
class MapStyleTest {
    @Test
    fun `the preview layer's opacity changes at once, with no transition`() {
        for (baseMap in BaseMap.entries) {
            val style = Json.parseToJsonElement(MapStyle.json(dark = false, language = "de", baseMap = baseMap)).jsonObject
            val layer = style.getValue("layers").jsonArray.single {
                it.jsonObject["id"]?.jsonPrimitive?.content == MapStyle.PREVIEW_LAYER
            }.jsonObject
            val transition = layer.getValue("paint").jsonObject.getValue("raster-opacity-transition").jsonObject
            assertEquals(0, transition.getValue("duration").jsonPrimitive.int, baseMap.name)
            assertEquals(0, transition.getValue("delay").jsonPrimitive.int, baseMap.name)
        }
    }
}
