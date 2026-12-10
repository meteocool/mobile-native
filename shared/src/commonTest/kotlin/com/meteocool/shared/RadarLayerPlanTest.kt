package com.meteocool.shared

import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.ColumnScales
import com.meteocool.shared.radar.NetworkCoverage
import com.meteocool.shared.radar.ProductKind
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.RadarLayerPlan
import com.meteocool.shared.radar.TileIndex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RadarLayerPlanTest {
    private fun frame(step: Long, tileId: String, networks: List<String> = emptyList(), forecast: Boolean = false, encoding: String? = null) =
        if (encoding == null) RadarFrame(step, tileId, step, forecast, networks)
        else RadarFrame(step, tileId, step, forecast, networks, encoding)

    private fun assertUnique(layers: List<RadarLayerPlan.TileLayer>) =
        assertEquals(layers.map { it.id }.distinct(), layers.map { it.id })

    @Test
    fun aNetworkTileListedUnderTwoStepsIsOneLayer() {
        // As the live answer had it: Estonia's composite under two steps, both frames loaded.
        val shared = "b070fa86-d62e-42a2-9af3-e9a0bd0683e4"
        val earlier = frame(1_800_000_000, "a", listOf("ch-1", shared))
        val later = frame(1_800_000_300, "b", listOf("ch-2", shared))
        val layers = RadarLayerPlan.layers(listOf(earlier, later), shown = later, palette = "classic")
        assertUnique(layers)
        assertEquals(listOf("ch-1", shared, "a", "ch-2", "b"), layers.map { it.tileId })
        // Shown with the later frame, and still under its own tile.
        assertEquals(setOf(shared, "ch-2", "b"), layers.filter { it.visible }.map { it.tileId }.toSet())
    }

    @Test
    fun aSharedTileIsHiddenWhenNeitherFrameIsShown() {
        val layers = RadarLayerPlan.layers(
            listOf(frame(1, "a", listOf("n")), frame(2, "b", listOf("n")), frame(3, "c")),
            shown = frame(3, "c"),
            palette = "classic",
        )
        assertUnique(layers)
        assertEquals(listOf("c"), layers.filter { it.visible }.map { it.tileId })
    }

    @Test
    fun aFrameLoadedTwiceIsOneLayer() {
        val a = frame(1, "a")
        val layers = RadarLayerPlan.layers(listOf(a, frame(2, "b"), a), shown = a, palette = "classic")
        assertUnique(layers)
        assertEquals(listOf("a", "b"), layers.map { it.tileId })
    }

    @Test
    fun aTileUnderTwoPalettesIsTwoLayers() {
        // A column product keeps its own scale, so the same tile id may meet another palette.
        val echo = frame(1, "t", encoding = ProductKind.ECHO_TOP.encoding)
        val layers = RadarLayerPlan.layers(listOf(echo, frame(2, "t")), shown = null, palette = "classic")
        assertUnique(layers)
        assertEquals(listOf(ColumnScales.ECHO_TOP_PALETTE, "classic"), layers.map { it.palette })
    }

    @Test
    fun aNowcastFrameKeepsItsBucket() {
        val layers = RadarLayerPlan.layers(listOf(frame(1, "n", forecast = true)), shown = null, palette = "classic")
        assertEquals(TileUrls.NOWCAST_BUCKET, layers.single().bucket)
        assertEquals("radar-classic-n", layers.single().id)
    }

    @Test
    fun eachLayerCarriesTheIndexOfItsOwnTile() {
        val own = TileIndex(mapOf(5 to TileIndex.Rows(0, 0, 1, 1, "gA==")))
        val ch = TileIndex(mapOf(8 to TileIndex.Rows(1, 1, 1, 1, "gA==")))
        val shown = RadarFrame(1, "a", 1, false, listOf("ch", "fr"), indexes = mapOf("a" to own, "ch" to ch))
        val layers = RadarLayerPlan.layers(listOf(shown), shown, palette = "classic").associateBy { it.tileId }
        assertEquals(own, layers.getValue("a").index)
        assertEquals(ch, layers.getValue("ch").index)
        assertNull(layers.getValue("fr").index)
    }

    @Test
    fun theHeldFrameStaysVisibleUnderTheShownOne() {
        val before = frame(1, "a", listOf("n1"))
        val next = frame(2, "b", listOf("n2"))
        val other = frame(3, "c")
        val layers = RadarLayerPlan.layers(listOf(other, before, next), shown = next, palette = "classic", held = before)
        assertEquals(setOf("n1", "a", "n2", "b"), layers.filter { it.visible }.map { it.tileId }.toSet())
        // The shown frame, loaded last, is drawn on top.
        assertEquals("b", layers.last().tileId)
    }

    @Test
    fun theHeldFrameIsHiddenOnceNoFrameIsShown() {
        // An archive opening or closing empties the frames: the last live frame must not linger.
        val before = frame(1, "a", listOf("n1"))
        val layers = RadarLayerPlan.layers(listOf(before), shown = null, palette = "classic", held = before)
        assertEquals(emptyList(), layers.filter { it.visible }.map { it.tileId })
    }

    @Test
    fun aLiveCapLimitsTheZoomAndIsPartOfTheLayerId() {
        val deep = TileIndex(mapOf(3 to TileIndex.Rows(0, 0, 8, 8, ""), 9 to TileIndex.Rows(0, 0, 512, 512, "")))
        val frame = RadarFrame(1, "dwd", 1, false, listOf("ch-1"), indexes = mapOf("dwd" to deep), networkCodes = mapOf("ch-1" to "ch"))
        val live = RadarLayerPlan.layers(listOf(frame), frame, "classic", cap = 7)
        assertEquals(listOf(7, 7), live.map { it.maxZoom })
        assertEquals(listOf("radar-classic-ch-1-z7", "radar-classic-dwd-z7"), live.map { it.id })
        assertFalse(live.last().has(8, 0, 0))
        // An archive keeps the index's depth and the plain id.
        val archive = RadarLayerPlan.layers(listOf(frame), frame, "classic")
        assertEquals(listOf(null, 9), archive.map { it.maxZoom })
        assertEquals("radar-classic-dwd", archive.last().id)
    }

    @Test
    fun aNetworkLayerIsKeptToItsCoverage() {
        val frame = RadarFrame(1, "dwd", 1, false, listOf("ch-1", "xx-1"), networkCodes = mapOf("ch-1" to "ch", "xx-1" to "xx"))
        val (ch, unknown, dwd) = RadarLayerPlan.layers(listOf(frame), frame, "classic", cap = 7)
        assertEquals(NetworkCoverage.keep("ch"), ch.keep)
        assertEquals(NetworkCoverage.extent("ch"), ch.extent)
        // Zurich's z7 tile is Switzerland's; one over Hamburg is not.
        assertTrue(ch.has(7, 67, 83))
        assertFalse(ch.has(7, 67, 86))
        assertNull(unknown.keep)
        assertNull(dwd.keep)
        assertTrue(dwd.has(7, 67, 86))
    }
}
