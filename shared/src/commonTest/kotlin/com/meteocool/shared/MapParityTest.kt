package com.meteocool.shared

import com.meteocool.shared.radar.ColumnScales
import com.meteocool.shared.radar.ProductKind
import com.meteocool.shared.radar.RadarArchive
import com.meteocool.shared.radar.RadarFrames
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.RadarProducts
import com.meteocool.shared.share.MapLink
import com.meteocool.shared.stations.StationObservations
import com.meteocool.shared.stations.StationParameter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RadarProductsTest {

    @Test
    fun `the catalogue has the Android menu's products in its order`() {
        assertEquals(
            listOf(
                "hx", "merged", "dmax", "colmax", "echotop18", "echotop45", "echotop50", "vil",
                "cappi2km", "cappi3km", "cappi5km", "cappi8km",
            ),
            RadarProducts.ALL.map { it.id },
        )
        assertEquals(listOf(0, 0, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3), RadarProducts.ALL.map { it.group })
    }

    @Test
    fun `unknown names fall back to hx and retired ones to their successor`() {
        assertEquals("hx", RadarProducts.of("nonsense").id)
        assertEquals("hx", RadarProducts.of(null).id)
        assertEquals("cappi2km", RadarProducts.of("cappi1km").id)
        assertEquals(ProductKind.ECHO_TOP, RadarProducts.of("echotop45").kind)
    }

    @Test
    fun `column products get their fixed scale and reflectivity the chosen palette`() {
        assertEquals("classic", RadarProducts.palette(RadarProducts.of("colmax"), "classic"))
        assertEquals(ColumnScales.VIL_PALETTE, RadarProducts.palette(RadarProducts.of("vil"), "classic"))
        assertEquals(ColumnScales.ECHO_TOP_PALETTE, RadarProducts.paletteFor("height-250m-u8", "classic"))
        assertEquals("viridis", RadarProducts.paletteFor("rvp6-u8", "viridis"))
    }

    @Test
    fun `column scales interpolate between stops and clamp at the ends`() {
        val scale = ColumnScales.ECHO_TOP
        assertEquals(0x80414487.toInt(), scale.colourOf(-3.0))
        assertEquals(0xFFFDE725.toInt(), scale.colourOf(20.0))
        assertEquals(0xFF21918C.toInt(), scale.colourOf(6.0))
        // Halfway between #414487 (alpha 128) and #355f8d (alpha 255).
        assertEquals(0xC03B528A.toInt(), scale.colourOf(1.0))
    }

    @Test
    fun `a column table leaves no data transparent and is found by the radar lut`() {
        val table = RadarLut.forPalette(ColumnScales.VIL_PALETTE)
        assertEquals(0, table[0])
        assertEquals(0, table[255])
        // Byte 20 is 10 kg/m².
        assertEquals(0xFFCC4778.toInt(), table[20])
    }
}

class RadarFramesByProductTest {

    private fun frame(id: String, upstream: Long, source: String, encoding: String = "rvp6-u8") =
        """{"tile_id":"$id-raw","upstream_time":$upstream,"source":"$source","values":{"tile_id":"$id","encoding":"$encoding"}}"""

    private val json = """
        {
          "frames": {
            "1000": ${frame("dwd-1000", 1000, "observation")},
            "1300": ${frame("dwd-1300", 1300, "observation")},
            "1600": ${frame("wn-1600", 1300, "nowcast_phys")}
          },
          "networks": {
            "ch": { "1000": ${frame("ch-1000", 1000, "observation")}, "1300": ${frame("ch-1300", 1300, "observation")} },
            "fr": { "1300": ${frame("fr-1300", 1300, "observation")} }
          },
          "products": {
            "echotop18": {
              "1000": ${frame("et-1000", 1000, "observation", "height-250m-u8")},
              "1300": ${frame("et-1300", 1300, "observation", "height-250m-u8")}
            },
            "colmax": { "1300": ${frame("cm-1300", 1300, "observation")} }
          }
        }
    """.trimIndent()

    @Test
    fun `hx is DWD's observations with every network's composite at the same step and then the nowcast`() {
        val frames = RadarFrames.parse(json, "hx").frames
        assertEquals(listOf("dwd-1000", "dwd-1300", "wn-1600"), frames.map { it.tileId })
        assertEquals(listOf("ch-1000"), frames[0].networkTileIds)
        assertEquals(setOf("ch-1300", "fr-1300"), frames[1].networkTileIds.toSet())
        assertTrue(frames[2].forecast)
    }

    @Test
    fun `echo tops keep their own encoding and have no forecast`() {
        val frames = RadarFrames.parse(json, "echotop18").frames
        assertEquals(listOf("et-1000", "et-1300"), frames.map { it.tileId })
        assertTrue(frames.all { it.encoding == "height-250m-u8" && !it.forecast })
    }

    @Test
    fun `a past window leaves the nowcast out`() {
        val frames = RadarFrames.parse(json, "colmax", withForecast = false).frames
        assertEquals(listOf("cm-1300"), frames.map { it.tileId })
        assertEquals(listOf("cm-1300", "wn-1600"), RadarFrames.parse(json, "colmax").frames.map { it.tileId })
    }
}

class RadarArchiveTest {

    private val coverage = RadarArchive.Coverage(1_795_413_600, 1_796_903_700)

    @Test
    fun `coverage is read and put on the grid`() {
        val parsed = RadarArchive.parseCoverage("""{"since":1795413601,"until":1796903799,"step_seconds":300}""")
        assertEquals(RadarArchive.Coverage(1_795_413_600, 1_796_903_700), parsed)
        assertNull(RadarArchive.parseCoverage("""{"since":5}"""))
        assertNull(RadarArchive.parseCoverage("not json"))
    }

    @Test
    fun `a window reaches ninety minutes either side of the picked moment`() {
        val picked = 1_796_000_123L
        val window = RadarArchive.window(picked, coverage)!!
        assertEquals(1_796_000_100L, window.anchor)
        assertEquals(window.anchor - 5400, window.start)
        assertEquals(window.anchor + 5400, window.end)
    }

    @Test
    fun `a window is cut at the archive's ends`() {
        val window = RadarArchive.window(coverage.until + 10_000, coverage)!!
        assertEquals(coverage.until, window.anchor)
        assertEquals(coverage.until, window.end)
        val early = RadarArchive.window(0, coverage)!!
        assertEquals(coverage.since, early.start)
    }
}

class StationObservationsTest {

    private val json = """
        {"type":"FeatureCollection","features":[
          {"type":"Feature","geometry":{"type":"Point","coordinates":[8.0,50.0]},
           "properties":{"temperature_c":-0.04,"wind_speed_m_s":5.0,"wind_direction_deg":270,"name":"A"}},
          {"type":"Feature","geometry":{"type":"Point","coordinates":[9.0,51.0]},
           "properties":{"temperature_c":12.35,"name":"B"}}
        ]}
    """.trimIndent()

    private fun features(geoJson: String?) = Json.parseToJsonElement(geoJson!!).jsonObject["features"]!!.jsonArray

    @Test
    fun `stations are labelled with the chosen value`() {
        val out = features(StationObservations.geoJson(json, StationParameter.TEMPERATURE))
        assertEquals(2, out.size)
        val labels = out.map { it.jsonObject["properties"]!!.jsonObject["label"]!!.jsonPrimitive.content }
        assertEquals(listOf("0.0°", "12.4°"), labels)
    }

    @Test
    fun `wind needs a direction and is written in knots`() {
        val out = features(StationObservations.geoJson(json, StationParameter.WIND))
        assertEquals(1, out.size)
        val props = out[0].jsonObject["properties"]!!.jsonObject
        assertEquals("10 kn", props["label"]!!.jsonPrimitive.content)
        assertEquals("270", props["rotation"]!!.jsonPrimitive.content.substringBefore('.'))
    }

    @Test
    fun `numbers follow the reader's decimal separator and never read minus zero`() {
        assertEquals("-3,5°", StationObservations.label(StationParameter.TEMPERATURE, -3.46, decimalComma = true))
        assertEquals("1013.2", StationObservations.label(StationParameter.PRESSURE, 1013.24))
        assertEquals("87 %", StationObservations.label(StationParameter.HUMIDITY, 86.6))
    }

    @Test
    fun `parameters are found by name`() {
        assertEquals(StationParameter.GUSTS, StationParameter.of("gusts"))
        assertEquals(StationParameter.WIND, StationParameter.of("other"))
        assertTrue(StationParameter.GUSTS.isWind)
        assertFalse(StationParameter.PRESSURE.isWind)
    }
}

class MapLinkTest {

    @Test
    fun `times are written as the web app's links spell them`() {
        assertEquals("20261210T1158Z", MapLink.frameLink(1_796_903_880))
        assertEquals("19700101T0000Z", MapLink.frameLink(0))
        assertEquals("20240229T2359Z", MapLink.frameLink(1_709_251_140))
    }

    @Test
    fun `a link carries the view and product and overlays and when it was shared`() {
        val url = MapLink.url(
            view = MapLink.View(51.0, 10.4, 5.0),
            product = "hx",
            overlays = mapOf(MapLink.Overlay.CELLS to true, MapLink.Overlay.STATIONS to false),
            stationParameter = "wind",
            window = null,
            time = null,
            nowSeconds = 1_796_903_899,
        )
        assertEquals(
            "https://app.meteocool.com/?latLonZ=51,10.4,5&overlays=cells,-stations&product=hx&shared=20261210T1158Z",
            url,
        )
    }

    @Test
    fun `a past window and the station value go into the link when they show`() {
        val url = MapLink.url(
            view = MapLink.View(48.123456, 11.5, 7.25),
            product = "vil",
            overlays = mapOf(MapLink.Overlay.STATIONS to true),
            stationParameter = "temperature",
            window = RadarArchive.Window(0, 600, 300),
            time = 300,
            nowSeconds = 0,
            language = "de",
        )
        assertEquals(
            "https://app.meteocool.com/?share_lang=de&latLonZ=48.12346,11.5,7.25&overlays=stations&product=vil" +
                "&stationParameter=temperature&from=19700101T0000Z&to=19700101T0010Z&t=19700101T0005Z&shared=19700101T0000Z",
            url,
        )
    }
}
