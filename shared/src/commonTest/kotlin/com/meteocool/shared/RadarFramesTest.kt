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
            "https://assets.meteocool.com/meteonowcast/wn-1600/{z}/{x}/{y}.png?mc_palette=classic",
            TileUrls.radar(frames[2].tileId, "classic", frames[2].bucket),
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
}
