package com.meteocool.shared

import com.meteocool.shared.radar.ComposedFrame
import com.meteocool.shared.radar.FrameComposer
import com.meteocool.shared.radar.FramePlan
import com.meteocool.shared.radar.NetworkCoverage
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.RadarLayerPlan
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.TileAddress
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import com.meteocool.shared.radar.ValueTile
import com.meteocool.shared.radar.ZoomPolicy
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FrameComposerTest {
    private val half = 20037508.342789244

    private fun tileAt(z: Int, lon: Double, lat: Double): TileAddress {
        val x = lon / 180.0 * half
        val y = ln(tan(PI / 4 + lat * PI / 360.0)) / PI * half
        val n = 1 shl z
        return TileAddress(z, floor((x + half) / (2 * half) * n).toInt(), floor((y + half) / (2 * half) * n).toInt())
    }

    private val codes = mapOf("ch-1" to "ch", "fr-1" to "fr", "nl-1" to "nl", "be-1" to "be")
    private val frame = RadarFrame(1, "dwd", 1, false, codes.keys.toList(), networkCodes = codes)

    private fun mask(piece: TileCut.Piece, at: TileAddress, size: Int): TileMask = piece.inside(at.z, at.x, at.tmsY, size)

    /** Noise-like values from 1 to 254, different for every tile id and address. */
    private fun noise(tileId: String, at: TileAddress, size: Int): ByteArray {
        var state = (tileId.hashCode().toLong() shl 32) xor (at.z * 1_000_003L + at.x * 7919L + at.tmsY)
        return ByteArray(size * size) {
            state = state * 6364136223846793005L + 1442695040888963407L
            (1 + ((state ushr 33) % 254).toInt()).toByte()
        }
    }

    /**
     * A value tile as the servers would send it for [tileId]: a network measures across its whole tile, DWD measures
     * nothing beyond its reach, that is on a network's own ground outside its hole in DWD (a network's hole is its
     * ground within DWD's reach).
     */
    private fun tileOf(tileId: String, at: TileAddress, size: Int): ValueTile {
        val values = noise(tileId, at, size)
        if (tileId == "dwd") {
            val beyond = frame.networkCodes.values.map { code ->
                val ground = TileCut.Piece(code, keep = true).inside(at.z, at.x, at.tmsY, size)
                val hole = TileCut.Piece(code, keep = false).inside(at.z, at.x, at.tmsY, size)
                // Kept where the ground is and the hole isn't.
                TileCut.combine(size, listOf(TileCut.Piece(code, true) to ground, TileCut.Piece(code, false) to hole))
            }
            for (at2 in values.indices) {
                val row = at2 / size
                val column = at2 % size
                if (beyond.any { it == TileMask.Whole || (it is TileMask.Partial && it.keeps(column, row)) }) values[at2] = 0
            }
        }
        return ValueTile(size, values)
    }

    private fun paint(value: Byte, lut: IntArray): Int = RadarLut.paintPixel(-0x1000000 or ((value.toInt() and 0xFF) shl 16), lut)

    /** Draws [top] over [bottom], both 0xAARRGGBB with straight alpha, as a map draws one layer over another. */
    private fun over(bottom: Int, top: Int): Int {
        val ta = top ushr 24
        val ba = bottom ushr 24
        if (ta == 0) return bottom
        if (ba == 0 || ta == 255) return top
        val a = ta + ba * (255 - ta) / 255
        fun channel(shift: Int): Int {
            val t = (top shr shift) and 0xFF
            val b = (bottom shr shift) and 0xFF
            return (t * ta + b * ba * (255 - ta) / 255) / a
        }
        return (a shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /** Today's path: each layer's tile cut by its own [TileCut], painted, and drawn over the ones before it. */
    private fun layered(at: TileAddress, size: Int, lut: IntArray): IntArray {
        val canvas = IntArray(size * size)
        RadarLayerPlan.layers(listOf(frame), frame, "classic").forEach { layer ->
            val tile = tileOf(layer.tileId, at, size)
            tile.cut(layer.cut?.mask(at.z, at.x, at.tmsY, size) ?: TileMask.Whole)
            for (i in canvas.indices) canvas[i] = over(canvas[i], paint(tile.values[i], lut))
        }
        return canvas
    }

    @Test
    fun composingEqualsLayeringTheCutTiles() {
        val size = 256
        listOf("nws", "classic").forEach { palette ->
            val lut = RadarLut.forPalette(palette)
            val plan = FramePlan.of(frame, palette)
            listOf(
                tileAt(7, 7.59, 47.56), // Basel: Switzerland, France, Germany
                tileAt(7, 6.08, 50.78), // Aachen: the Netherlands, Belgium, Germany
                tileAt(7, 6.17, 51.37), // Venlo: the Netherlands and Germany
                tileAt(6, 6.5, 50.0), // the Ardennes and the Eifel at z6
            ).forEach { at ->
                val recipe = assertNotNull(plan.recipe(at.z, at.x, at.tmsY))
                assertTrue(recipe.parts.size >= 2, "$at has ${recipe.parts.size} parts")
                assertTrue(recipe.parts.any { it.shape is TileCut.Shape.Crossed }, "no border crosses $at")
                val tiles = recipe.parts.map { tileOf(it.input.tileId, it.from, size) }
                val values = FrameComposer.compose(recipe, tiles, ::mask).values
                val painted = IntArray(size * size) { paint(values[it], lut) }
                val expected = layered(at, size, lut)
                val wrong = painted.indices.count { painted[it] != expected[it] }
                assertEquals(0, wrong, "$palette $at: $wrong pixels differ")
            }
        }
    }

    @Test
    fun anAncestorIsEnlargedAndCutAtTheComposedZoom() {
        val size = 256
        // Live: Switzerland is read to z8, DWD to z9.
        val plan = FramePlan.of(frame, "classic", capNetworks = true)
        val at = tileAt(9, 7.62, 47.55) // the Rhine at Basel, where the Swiss border crosses
        val recipe = assertNotNull(plan.recipe(at.z, at.x, at.tmsY))
        val ch = recipe.parts.single { it.input.code == "ch" }
        assertEquals(TileAddress(8, at.x / 2, at.tmsY / 2), ch.from)
        assertIs<TileCut.Shape.Crossed>(ch.shape)
        val parent = tileOf("ch-1", ch.from, size)
        // Only the Swiss part arrives.
        val tiles = recipe.parts.map { if (it === ch) parent else null }
        val composed = FrameComposer.compose(recipe, tiles, ::mask)

        // The parent's quadrant: east half for an odd column, north (top) half for an odd TMS row.
        val left = if (at.x % 2 == 1) size / 2 else 0
        val top = if (at.tmsY % 2 == 1) 0 else size / 2
        val enlarged = ValueTile(size, ByteArray(size * size) {
            parent.values[(top + it / size / 2) * size + left + it % size / 2]
        })
        enlarged.cut(TileCut(keep = "ch").mask(at.z, at.x, at.tmsY, size))
        assertContentEquals(enlarged.values, composed.values)
    }

    private fun keys(plan: ComposedFrame, z: Int, from: TileAddress, to: TileAddress): Map<TileAddress, String?> =
        (from.x..to.x).flatMap { x -> (to.tmsY..from.tmsY).map { y -> TileAddress(z, x, y) } }
            .associateWith { plan.recipe(it.z, it.x, it.tmsY)?.key }

    @Test
    fun aLateNetworkChangesOnlyTheKeysOfTheTilesItTouches() {
        val early = RadarFrame(1, "dwd", 1, false, listOf("ch-1", "nl-1"), networkCodes = mapOf("ch-1" to "ch", "nl-1" to "nl"))
        val late = early.copy(networkTileIds = early.networkTileIds + "be-1", networkCodes = early.networkCodes + ("be-1" to "be"))
        val before = FramePlan.of(early, "classic")
        val after = FramePlan.of(late, "classic")
        assertNotEquals(before.signature, after.signature)

        val z = 7
        val northWest = tileAt(z, 1.0, 54.0)
        val southEast = tileAt(z, 12.0, 47.0)
        val a = keys(before, z, northWest, southEast)
        val b = keys(after, z, northWest, southEast)
        var touched = 0
        a.keys.forEach { at ->
            val ground = NetworkCoverage.keeps(NetworkCoverage.keep("be"), at.z, at.x, at.tmsY) &&
                TileCut(keep = "be").shape(at.z, at.x, at.tmsY) != TileCut.Shape.Settled(TileMask.Empty)
            val hole = TileCut(holes = listOf("be")).shape(at.z, at.x, at.tmsY) != TileCut.Shape.Settled(TileMask.Whole)
            val touches = ground || hole
            if (touches) touched++
            assertEquals(touches, a[at] != b[at], "$at: ${a[at]} -> ${b[at]}")
        }
        assertTrue(touched in 1 until a.size, "Belgium touches $touched of ${a.size} tiles")
    }

    @Test
    fun thePaletteIsInTheKeyAndTheMaxZoomIsNot() {
        val at = tileAt(6, 6.5, 50.0)
        fun key(plan: ComposedFrame, z: Int = at.z) = plan.recipe(z, at.x, at.tmsY)?.key
        assertNotEquals(key(FramePlan.of(frame, "classic")), key(FramePlan.of(frame, "nws")))
        assertNotEquals(FramePlan.of(frame, "classic").signature, FramePlan.of(frame, "nws").signature)

        val seven = FramePlan.of(frame, "classic", maxZoom = ZoomPolicy.PLAYBACK_MAX_ZOOM)
        val nine = FramePlan.of(frame, "classic")
        assertEquals(7, seven.maxZoom)
        assertEquals(9, nine.maxZoom)
        assertNotEquals(seven.signature, nine.signature)
        assertEquals(key(nine), assertNotNull(key(seven)))
        // Past its max zoom the frame has no tiles: the map enlarges the deepest ones.
        assertNull(seven.recipe(8, at.x * 2, at.tmsY * 2))
        assertTrue(assertNotNull(key(nine)).startsWith("c1/classic/6/"))
    }

    @Test
    fun aTileOfOneUncutPartPassesThrough() {
        val hamburg = tileAt(7, 10.0, 53.55)
        val plan = FramePlan.of(frame, "classic")
        val recipe = assertNotNull(plan.recipe(hamburg.z, hamburg.x, hamburg.tmsY))
        assertTrue(recipe.passThrough)
        assertEquals("c1/classic/7/${hamburg.x}/${hamburg.tmsY}/dwd@7", recipe.key)
        // Deeper than an input's max zoom it is read from the ancestor: not a pass-through any more.
        val capped = FramePlan.of(frame.copy(networkTileIds = emptyList(), networkCodes = emptyMap()), "classic")
            .copy(inputs = listOf(plan.inputs.first().copy(maxZoom = 6)))
        assertTrue(!assertNotNull(capped.recipe(hamburg.z, hamburg.x, hamburg.tmsY)).passThrough)
        // A forecast frame has DWD's tiles only.
        val forecast = FramePlan.of(RadarFrame(2, "nowcast", 1, true), "classic")
        assertTrue(assertNotNull(forecast.recipe(hamburg.z, hamburg.x, hamburg.tmsY)).passThrough)
        // A Swiss tile far from any border has the Swiss part only, and DWD's hole takes the rest.
        val bern = tileAt(9, 7.45, 46.95)
        val swiss = assertNotNull(plan.recipe(bern.z, bern.x, bern.tmsY))
        assertEquals(listOf("ch-1"), swiss.parts.map { it.input.tileId })
        // Far from every network only DWD draws.
        assertEquals(listOf("dwd"), plan.recipe(5, 0, 16)?.parts?.map { it.input.tileId })
    }

    @Test
    fun aSmallerPartIsEnlargedToTheLargestPartsSize() {
        val plan = FramePlan.of(frame, "classic")
        val at = tileAt(7, 6.08, 50.78) // Aachen
        val recipe = assertNotNull(plan.recipe(at.z, at.x, at.tmsY))
        // DWD at 512 px, the networks at 256 px, as their servers send them.
        val mixed = recipe.parts.map { tileOf(it.input.tileId, it.from, if (it.input.code == null) 512 else 256) }
        val composed = FrameComposer.composeAll(recipe, mixed, ::mask)
        assertEquals(0, composed.skipped)
        assertEquals(512, composed.tile.size)
        // The same as composing with each small tile enlarged beforehand.
        val enlarged = mixed.map { tile ->
            if (tile.size == 512) tile else ValueTile(512, ByteArray(512 * 512) { tile.values[(it / 512 / 2) * 256 + it % 512 / 2] })
        }
        assertContentEquals(FrameComposer.compose(recipe, enlarged, ::mask).values, composed.tile.values)
    }

    @Test
    fun aPartThatCantBeSizedIsLeftOutNotThrown() {
        val plan = FramePlan.of(frame, "classic")
        val at = tileAt(7, 6.08, 50.78)
        val recipe = assertNotNull(plan.recipe(at.z, at.x, at.tmsY))
        // 300 px doesn't divide 512 px: that part is left out, the others are composed.
        val odd = recipe.parts.mapIndexed { i, it -> tileOf(it.input.tileId, it.from, if (i == 0) 512 else 300) }
        val composed = FrameComposer.composeAll(recipe, odd, ::mask)
        assertEquals(recipe.parts.size - 1, composed.skipped)
        val alone = FrameComposer.compose(recipe, odd.mapIndexed { i, it -> if (i == 0) it else null }, ::mask)
        assertContentEquals(alone.values, composed.tile.values)

        // An ancestor of 2 px can't be enlarged 4x: left out, and the tile is empty rather than an exception.
        val live = FramePlan.of(frame, "classic", capNetworks = true)
        val basel = tileAt(9, 7.62, 47.55)
        val deep = assertNotNull(live.recipe(basel.z, basel.x, basel.tmsY))
        val tiny = deep.parts.map { if (it.from.z < basel.z) ValueTile(1, byteArrayOf(9)) else null }
        val result = FrameComposer.composeAll(deep, tiny, ::mask)
        assertTrue(result.skipped >= 1)
        assertTrue(result.tile.values.all { it.toInt() == 0 })
    }
}
