package com.meteocool.shared

import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.RadarFrames
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class RadarFramesTest {

    private fun frame(id: String, upstream: Long, source: String, encoding: String = "rvp6-u8") =
        """{"tile_id":"$id-raw","upstream_time":$upstream,"source":"$source","values":{"tile_id":"$id","encoding":"$encoding"}}"""

    private val json = """
        {
          "frames": {
            "1000": ${frame("dwd-1000", 1000, "observation")},
            "1300": ${frame("dwd-1300", 1300, "observation")},
            "1600": ${frame("wn-1600", 1300, "nowcast_phys")},
            "1900": ${frame("wn-1900", 1300, "nowcast_phys")},
            "2200": ${frame("echo-2200", 1300, "nowcast_phys", encoding = "echotop-u8")},
            "2500": null
          },
          "products": {
            "merged": {
              "1000": ${frame("m-1000", 1010, "observation")},
              "1300": ${frame("m-1300", 1310, "observation")}
            }
          }
        }
    """.trimIndent()

    @Test
    fun `observed steps are the merged composite forecast steps the nowcast after it`() {
        val frames = RadarFrames.parse(json).frames
        assertEquals(listOf(1000L, 1300L, 1600L, 1900L), frames.map { it.step })
        assertEquals(listOf("m-1000", "m-1300", "wn-1600", "wn-1900"), frames.map { it.tileId })
        assertEquals(listOf(false, false, true, true), frames.map { it.forecast })
        assertEquals(1310L, frames[1].upstreamTime)
    }

    @Test
    fun `the newest observation is the last merged step`() {
        val frames = RadarFrames.parse(json)
        assertEquals(1300L, frames.newestObservation)
        assertEquals("m-1300", frames.latest?.tileId)
    }

    @Test
    fun `a step between frames shows the one before it a step before all the first`() {
        val frames = RadarFrames.parse(json)
        assertEquals("m-1300", frames.at(1450)?.tileId)
        assertEquals("wn-1900", frames.at(9999)?.tileId)
        assertEquals("m-1000", frames.at(0)?.tileId)
    }

    @Test
    fun `nowcast steps that overlap the observations are dropped`() {
        val overlap = json.replace("\"1600\": ${frame("wn-1600", 1300, "nowcast_phys")}", "\"1300\": ${frame("wn-1300", 1300, "nowcast_phys")}")
        val frames = RadarFrames.parse(overlap).frames
        assertTrue(frames.none { it.tileId == "wn-1300" })
    }

    @Test
    fun `garbage is no frames`() {
        assertTrue(RadarFrames.parse("not json").frames.isEmpty())
        assertTrue(RadarFrames.parse("[]").frames.isEmpty())
        assertNull(RadarFrames.parse("{}").newestObservation)
    }

    @Test
    fun `a chart time snaps to the nearest frame within the frames`() {
        val frames = RadarFrames.parse(json)
        assertEquals(1000L, frames.snap(0))
        assertEquals(1000L, frames.snap(1149))
        assertEquals(1000L, frames.snap(1150))
        assertEquals(1300L, frames.snap(1151))
        assertEquals(1600L, frames.snap(1600))
        assertEquals(1900L, frames.snap(9999))
        assertNull(RadarFrames.EMPTY.snap(1000))
    }

    @Test
    fun `only times within the frames are drawable`() {
        val frames = RadarFrames.parse(json)
        assertTrue(frames.covers(1000) && frames.covers(1450) && frames.covers(1900))
        assertTrue(!frames.covers(999) && !frames.covers(1901))
        assertTrue(!RadarFrames.EMPTY.covers(1000))
    }

    @Test
    fun `nowcast tiles come from their own bucket`() {
        val frames = RadarFrames.parse(json).frames
        assertEquals(listOf("meteoradar", "meteoradar", "meteonowcast", "meteonowcast"), frames.map { it.bucket })
        assertEquals(
            "https://assets.meteocool.com/meteonowcast/wn-1600/{z}/{x}/{y}.png",
            TileUrls.value(frames[2].tileId, frames[2].bucket),
        )
    }

    @Test
    fun `an hx frame carries its own tile index and its networks'`() {
        val tiles = """{"5": {"x": 10, "y": 20, "w": 1, "h": 1, "bits": "gA=="}}"""
        val hx = """
            {
              "frames": {
                "1000": {"values": {"tile_id": "dwd-1000", "encoding": "rvp6-u8"}, "upstream_time": 1000, "source": "observation", "tiles": $tiles}
              },
              "networks": {
                "ch": {"1000": {"values": {"tile_id": "ch-1000", "encoding": "rvp6-u8"}, "upstream_time": 1000, "tiles": $tiles}},
                "fr": {"1000": {"values": {"tile_id": "fr-1000", "encoding": "rvp6-u8"}, "upstream_time": 1000}}
              }
            }
        """.trimIndent()
        val frame = RadarFrames.parse(hx, "hx").frames.single()
        assertEquals(listOf("ch-1000", "fr-1000"), frame.networkTileIds)
        assertEquals(setOf("dwd-1000", "ch-1000"), frame.indexes.keys)
        assertTrue(frame.indexes.getValue("ch-1000").has(5, 10, 20))
        assertEquals(mapOf("ch-1000" to "ch", "fr-1000" to "fr"), frame.networkCodes)
    }

    private fun steps(code: String, vararg steps: Long, source: String = "observation") =
        steps.joinToString(",", "{", "}") { "\"$it\": ${frame("$code-$it", it, source)}" }

    /** DWD observed at 1000 and 1300 and forecast from 1600 to 2500; the networks as each test says. */
    private fun hx(networks: String, nowcasts: String = "") = """
        {
          "frames": {
            "1000": ${frame("dwd-1000", 1000, "observation")},
            "1300": ${frame("dwd-1300", 1300, "observation")},
            "1600": ${frame("wn-1600", 1300, "nowcast_phys")},
            "1900": ${frame("wn-1900", 1300, "nowcast_phys")},
            "2200": ${frame("wn-2200", 1300, "nowcast_phys")},
            "2500": ${frame("wn-2500", 1300, "nowcast_phys")}
          },
          "networks": {$networks},
          "products": {$nowcasts}
        }
    """.trimIndent()

    private fun RadarFrames.networksAt(step: Long) = frames.single { it.step == step }.let { frame ->
        frame.networkTileIds.associateBy { frame.networkCodes.getValue(it) }
    }

    @Test
    fun `a network lagging the dwd step draws its newest step within ten minutes`() {
        val frames = RadarFrames.parse(
            hx(""" "ch": ${steps("ch", 1000, 1300)}, "fr": ${steps("fr", 1000)}, "pl": ${steps("pl", 600)} """),
            "hx", withForecast = false,
        )
        assertEquals(mapOf("ch" to "ch-1000", "fr" to "fr-1000", "pl" to "pl-600"), frames.networksAt(1000))
        // fr is one step late, pl 700 s: past the tolerance, so it is left out as before.
        assertEquals(mapOf("ch" to "ch-1300", "fr" to "fr-1000"), frames.networksAt(1300))
        assertEquals(600L, RadarFrames.NETWORK_LAG)
        assertTrue(frames.frames.all { it.networkBuckets.isEmpty() })
    }

    @Test
    fun `a step exactly ten minutes older is still inside the tolerance`() {
        val frames = RadarFrames.parse(hx(""" "pl": ${steps("pl", 700)} """), "hx", withForecast = false)
        assertEquals(mapOf("pl" to "pl-700"), frames.networksAt(1000))
        assertEquals(mapOf("pl" to "pl-700"), frames.networksAt(1300), "1300 - 700 is exactly NETWORK_LAG")
    }

    @Test
    fun `a null frame entry is skipped - in dwd's frames and in a network's`() {
        val json = hx(""" "ch": {"1000": ${frame("ch-1000", 1000, "observation")}, "1300": null} """)
            .replace(""""2500": ${frame("wn-2500", 1300, "nowcast_phys")}""", """"2500": null""")
        val frames = RadarFrames.parse(json, "hx", withForecast = true)
        assertEquals(listOf(1000L, 1300L, 1600L, 1900L, 2200L), frames.frames.map { it.step })
        assertEquals(mapOf("ch" to "ch-1000"), frames.networksAt(1300), "the null step falls back to the one before it")
    }

    @Test
    fun `forecast frames draw each network's own nowcast`() {
        val frames = RadarFrames.parse(
            hx(
                """ "ch": ${steps("ch", 1000, 1300)}, "fr": ${steps("fr", 1000)}, "dk": ${steps("dk", 1300)}, "no": ${steps("no", 1300)} """,
                """
                  "merged": {},
                  "nowcast_ch": ${steps("chn", 1600, 1900, 2200, 2500, source = "nowcast_phys")},
                  "nowcast_fr": ${steps("frn", 1000, 1300, 1600, source = "nowcast_phys")},
                  "nowcast_dk": ${steps("dkn", 1900, 2200, 2500, source = "nowcast_phys")}
                """,
            ),
            "hx",
        )
        assertEquals(listOf(1000L, 1300L, 1600L, 1900L, 2200L, 2500L), frames.frames.map { it.step })
        // ch's run starts with DWD's. fr's started a step earlier, so it ends earlier: its last step carries
        // on for ten minutes. dk's starts later: its observation fills in. no has no nowcast, so its observation
        // carries on for ten minutes and then it is left out.
        assertEquals(mapOf("ch" to "chn-1600", "fr" to "frn-1600", "dk" to "dk-1300", "no" to "no-1300"), frames.networksAt(1600))
        assertEquals(mapOf("ch" to "chn-1900", "fr" to "frn-1600", "dk" to "dkn-1900", "no" to "no-1300"), frames.networksAt(1900))
        assertEquals(mapOf("ch" to "chn-2200", "fr" to "frn-1600", "dk" to "dkn-2200"), frames.networksAt(2200))
        assertEquals(mapOf("ch" to "chn-2500", "dk" to "dkn-2500"), frames.networksAt(2500))
        // fr's nowcast steps at or before its last observation are not used: the observation is.
        assertEquals("fr-1000", frames.networksAt(1300)["fr"])

        val at1900 = frames.frames.single { it.step == 1900L }
        assertEquals(
            mapOf("chn-1900" to "meteonowcast", "frn-1600" to "meteonowcast", "dkn-1900" to "meteonowcast", "no-1300" to "meteoradar"),
            at1900.networkTileIds.associateWith { at1900.bucketOf(it) },
        )
        assertEquals("meteonowcast", at1900.bucketOf("wn-1900"))
        assertTrue(frames.frames.filter { !it.forecast }.all { f -> f.networkTileIds.all { f.bucketOf(it) == "meteoradar" } })
    }

    @Test
    fun `a past window carries no forecast and no network nowcast`() {
        val frames = RadarFrames.parse(
            hx(""" "ch": ${steps("ch", 1000, 1300)} """, """ "nowcast_ch": ${steps("chn", 1600, source = "nowcast_phys")} """),
            "hx", withForecast = false,
        )
        assertEquals(listOf(1000L, 1300L), frames.frames.map { it.step })
    }
}
