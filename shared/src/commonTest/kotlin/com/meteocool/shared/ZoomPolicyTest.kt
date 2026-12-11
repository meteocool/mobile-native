package com.meteocool.shared

import com.meteocool.shared.radar.FramePlan
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.TileAddress
import com.meteocool.shared.radar.ZoomPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ZoomPolicyTest {
    private val frame = RadarFrame(1, "dwd", 1, false, emptyList())

    @Test
    fun playbackIsCappedAtSeven() {
        assertEquals(7, ZoomPolicy.PLAYBACK_MAX_ZOOM)
        assertEquals(7, ZoomPolicy.maxZoom(frameDepth = 9, playing = true))
        assertEquals(9, ZoomPolicy.maxZoom(frameDepth = 9, playing = false))
    }

    @Test
    fun noCapKeepsTheFramesDepth() {
        assertEquals(9, ZoomPolicy.maxZoom(9, playing = true, cap = ZoomPolicy.NO_CAP))
        assertFalse(ZoomPolicy.needsDeep(9, viewZoom = 12.0, cap = ZoomPolicy.NO_CAP))
    }

    @Test
    fun aFrameShallowerThanTheCapKeepsItsDepth() {
        assertEquals(5, ZoomPolicy.maxZoom(5, playing = true))
        assertEquals(7, ZoomPolicy.maxZoom(7, playing = true))
        assertFalse(ZoomPolicy.needsDeep(frameDepth = 5, viewZoom = 11.0))
        assertFalse(ZoomPolicy.needsDeep(frameDepth = 7, viewZoom = 11.0))
    }

    @Test
    fun needsDeepOnlyPastTheCapAndForADeeperFrame() {
        assertFalse(ZoomPolicy.needsDeep(9, viewZoom = 6.0))
        assertFalse(ZoomPolicy.needsDeep(9, viewZoom = 7.0))
        assertFalse(ZoomPolicy.needsDeep(9, viewZoom = 7.49))
        assertTrue(ZoomPolicy.needsDeep(9, viewZoom = 7.5))
        assertTrue(ZoomPolicy.needsDeep(8, viewZoom = 9.0))
        assertFalse(ZoomPolicy.needsDeep(8, viewZoom = 9.0, cap = ZoomPolicy.NO_CAP))
    }

    @Test
    fun bothVariantsShareTheTilesAtSevenAndBelow() {
        val playback = FramePlan.of(frame, "classic", maxZoom = ZoomPolicy.maxZoom(9, playing = true))
        val deep = FramePlan.of(frame, "classic", maxZoom = ZoomPolicy.maxZoom(9, playing = false))
        assertEquals(7, playback.maxZoom)
        assertEquals(9, deep.maxZoom)
        assertNotEquals(playback.signature, deep.signature)

        val cologne7 = TileAddress(7, 67, 41)
        listOf(cologne7, cologne7.ancestor(6), cologne7.ancestor(3)).forEach {
            val capped = assertNotNull(playback.recipe(it.z, it.x, it.tmsY))
            val full = assertNotNull(deep.recipe(it.z, it.x, it.tmsY))
            assertEquals(capped.key, full.key)
        }
    }

    @Test
    fun theDeepVariantAddsOnlyTilesBeyondTheCap() {
        val playback = FramePlan.of(frame, "classic", maxZoom = ZoomPolicy.maxZoom(9, playing = true))
        val deep = FramePlan.of(frame, "classic", maxZoom = ZoomPolicy.maxZoom(9, playing = false))
        val z7 = TileAddress(7, 67, 41)
        val visible = listOf(z7, TileAddress(9, 268, 164), TileAddress(9, 269, 164), TileAddress(8, 134, 82))

        val added = ZoomPolicy.addedByDeep(playback, deep, visible)

        assertEquals(listOf(9, 9, 8), added.map { it.at.z })
        assertTrue(added.none { it.at == z7 })
        assertTrue(ZoomPolicy.addedByDeep(playback, deep, listOf(z7, z7.ancestor(5))).isEmpty())
    }

    @Test
    fun aFrameShallowerThanTheCapIsTheSameSourceCappedOrNot() {
        // An unindexed frame is read to z9, so a cap of 12 or none changes nothing.
        val plain = FramePlan.of(frame, "classic")
        val capped = FramePlan.of(frame, "classic", maxZoom = 12)
        val uncapped = FramePlan.of(frame, "classic", maxZoom = ZoomPolicy.NO_CAP)
        assertEquals(9, uncapped.maxZoom)
        assertEquals(plain.signature, capped.signature)
        assertEquals(plain.signature, uncapped.signature)
    }

    @Test
    fun addedByDeepRejectsAnotherFrameAndIgnoresDuplicates() {
        val playback = FramePlan.of(frame, "classic", maxZoom = ZoomPolicy.PLAYBACK_MAX_ZOOM)
        val deep = FramePlan.of(frame, "classic")
        val tile = TileAddress(9, 268, 164)
        assertEquals(1, ZoomPolicy.addedByDeep(playback, deep, listOf(tile, tile)).size)
        val other = FramePlan.of(RadarFrame(2, "dwd", 1, false, emptyList()), "classic")
        assertFailsWith<IllegalArgumentException> { ZoomPolicy.addedByDeep(playback, other, listOf(tile)) }
    }
}
