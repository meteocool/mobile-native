package com.meteocool.shared

import com.meteocool.shared.radar.ComposedFrame
import com.meteocool.shared.radar.FrameComposer
import com.meteocool.shared.radar.FrameInput
import com.meteocool.shared.radar.FramePlan
import com.meteocool.shared.radar.NetworkCoverage
import com.meteocool.shared.radar.Part
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.TileAddress
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import com.meteocool.shared.radar.TileRecipe
import com.meteocool.shared.radar.ValueTile
import com.meteocool.shared.radar.ZoomPolicy
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    /**
     * Noise-like values for every tile id and address: about a third are 0 ("nothing"), one in twenty 255 ("no data")
     * and the rest from 1 to 254. Zeros are what the fallback looks for, so every kind has to be there.
     */
    private fun noise(tileId: String, at: TileAddress, size: Int): ByteArray {
        var state = (tileId.hashCode().toLong() shl 32) xor (at.z * 1_000_003L + at.x * 7919L + at.tmsY)
        return ByteArray(size * size) {
            state = state * 6364136223846793005L + 1442695040888963407L
            val draw = ((state ushr 33) % 1000).toInt()
            when {
                draw < 330 -> 0
                draw < 380 -> -1
                else -> 1 + draw % 254
            }.toByte()
        }
    }

    private fun tileOf(tileId: String, at: TileAddress, size: Int) = ValueTile(size, noise(tileId, at, size))

    private fun keeps(mask: TileMask, column: Int, row: Int, size: Int): Boolean = when (mask) {
        TileMask.Whole -> true
        TileMask.Empty -> false
        is TileMask.Partial -> {
            assertEquals(size, mask.size)
            mask.keeps(column, row)
        }
    }

    /**
     * The fallback rule one pixel at a time, from the masks alone: each part in order lays its value (not 0, not 255)
     * over what is there where its over mask keeps the pixel, and where its under mask does and nothing is there.
     * Parts at the tile's own zoom only.
     */
    private fun reference(recipe: TileRecipe, tiles: List<ValueTile?>, size: Int): ByteArray {
        val out = ByteArray(size * size)
        recipe.parts.forEachIndexed { i, part ->
            val tile = tiles[i] ?: return@forEachIndexed
            val settled = when (val shape = part.shape) {
                is TileCut.Shape.Settled -> shape
                is TileCut.Shape.Crossed -> TileCut.combine(size, shape.pieces.map { it to mask(it, recipe.at, size) })
            }
            for (row in 0 until size) for (column in 0 until size) {
                val at = row * size + column
                val v = tile.values[at]
                if (v == 0.toByte() || v == (-1).toByte()) continue
                if (keeps(settled.over, column, row, size)) {
                    out[at] = v
                } else if (out[at] == 0.toByte() && keeps(settled.under, column, row, size)) {
                    out[at] = v
                }
            }
        }
        return out
    }

    @Test
    fun composingFollowsTheFallbackRuleAtEveryBorder() {
        val size = 256
        val plan = FramePlan.of(frame, "classic")
        listOf(
            tileAt(7, 7.59, 47.56), // Basel: Switzerland, France, Germany
            tileAt(7, 6.08, 50.78), // Aachen: the Netherlands, Belgium, Germany
            tileAt(7, 6.17, 51.37), // Venlo: the Netherlands and Germany
            tileAt(6, 6.5, 50.0), // the Ardennes and the Eifel at z6
        ).forEach { at ->
            val recipe = assertNotNull(plan.recipe(at.z, at.x, at.tmsY))
            assertTrue(recipe.parts.size >= 3, "$at has ${recipe.parts.size} parts")
            assertEquals("dwd", recipe.parts.first().input.tileId)
            assertTrue(recipe.parts.any { it.shape is TileCut.Shape.Crossed }, "no border crosses $at")
            val tiles = recipe.parts.map { tileOf(it.input.tileId, it.from, size) }
            val composed = FrameComposer.compose(recipe, tiles, ::mask).values
            val expected = reference(recipe, tiles, size)
            val wrong = composed.indices.count { composed[it] != expected[it] }
            assertEquals(0, wrong, "$at: $wrong pixels differ")
            // The fallback fills pixels no radar of their own ground has a value for: more rain than DWD alone shows.
            val dwd = tiles.first().values
            assertTrue(composed.indices.any { dwd[it] == 0.toByte() && composed[it] != 0.toByte() }, "nothing is filled in at $at")
        }
    }

    private fun input(tileId: String, code: String?) = FrameInput(tileId, "bucket", code, null, 9, null)

    private val dwdInput = input("dwd", null)

    /** One row of eight pixels repeated eight times: the tile is 8 px, so a test reads its first row. */
    private fun rows(vararg values: Int): ValueTile {
        require(values.size == 8)
        return ValueTile(8, ByteArray(64) { values[it % 8].toByte() })
    }

    private fun maskOf(columns: IntRange): TileMask {
        val bits = LongArray(1)
        for (row in 0 until 8) for (column in columns) bits[0] = bits[0] or (1L shl (row * 8 + column))
        return TileMask.Partial(8, bits)
    }

    /** A network's masks on the 8 px tile: its ground, and its reach (the ground and the band past it). */
    private fun settled(ground: IntRange, reach: IntRange) = TileCut.Shape.Settled(maskOf(ground), maskOf(reach))

    private fun recipeOf(vararg parts: Pair<FrameInput, TileCut.Shape>): TileRecipe {
        val at = TileAddress(7, 1, 1)
        return TileRecipe("classic", at, parts.map { (input, shape) -> Part(input, at, shape) })
    }

    private val whole = TileCut.Shape.Settled(TileMask.Whole, TileMask.Whole)

    private fun composed(recipe: TileRecipe, vararg tiles: ValueTile?): List<Int> {
        val out = FrameComposer.compose(recipe, tiles.toList(), ::mask).values
        return (0 until 8).map { out[it].toInt() and 0xFF }
    }

    /** Columns 0-2 are the network's ground, 3-5 the band past it, 6-7 beyond it. */
    private val pl = input("pl-1", "pl")
    private val onGround = settled(0..2, 0..5)

    @Test
    fun aNetworksValueWinsOnItsGroundAndDwdFillsWhereItIsZero() {
        val recipe = recipeOf(dwdInput to whole, pl to onGround)
        val out = composed(recipe, rows(4, 5, 5, 0, 0, 0, 0, 0), rows(9, 0, 0, 0, 0, 0, 0, 0))
        // 9 beats DWD's 4; the network's 0 leaves DWD's 5 on its ground.
        assertEquals(listOf(9, 5, 5, 0, 0, 0, 0, 0), out)
    }

    @Test
    fun inDwdsGroundWithinTheBandDwdWinsAndTheNetworkFillsWhereDwdIsZero() {
        val recipe = recipeOf(dwdInput to whole, pl to onGround)
        val out = composed(recipe, rows(0, 0, 0, 5, 0, 5, 0, 0), rows(0, 0, 0, 7, 7, 7, 0, 0))
        // Column 3 and 5: DWD's 5 stays. Column 4: DWD has nothing and the network fills in.
        assertEquals(listOf(0, 0, 0, 5, 7, 5, 0, 0), out)
    }

    @Test
    fun beyondTheBandTheNetworkAddsNothing() {
        val recipe = recipeOf(dwdInput to whole, pl to onGround)
        val out = composed(recipe, rows(0, 0, 0, 0, 0, 0, 0, 0), rows(7, 7, 7, 7, 7, 7, 7, 7))
        assertEquals(listOf(7, 7, 7, 7, 7, 7, 0, 0), out)
    }

    @Test
    fun aMissingNetworkTileShowsDwd() {
        val recipe = recipeOf(dwdInput to whole, pl to onGround)
        val dwd = rows(1, 2, 3, 4, 5, 6, 7, 8)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8), composed(recipe, dwd, null))
    }

    @Test
    fun aNetworkAloneFillsItsGroundAndItsBand() {
        val recipe = recipeOf(pl to onGround)
        assertEquals(listOf(7, 7, 7, 7, 7, 7, 0, 0), composed(recipe, rows(7, 7, 7, 7, 7, 7, 7, 7)))
    }

    @Test
    fun twoNetworksFallBackOnEachOtherWhicheverIsLaidFirst() {
        // A has columns 0-3 and reaches to 5, B has 4-7 and reaches back to 2.
        val a = input("a-1", "ch") to settled(0..3, 0..5)
        val b = input("b-1", "fr") to settled(4..7, 2..7)
        val aTile = rows(0, 3, 0, 3, 3, 3, 3, 3)
        val bTile = rows(2, 2, 2, 2, 0, 2, 0, 2)
        val expected = listOf(0, 3, 2, 3, 3, 2, 0, 2)
        assertEquals(expected, composed(recipeOf(dwdInput to whole, a, b), rows(0, 0, 0, 0, 0, 0, 0, 0), aTile, bTile))
        assertEquals(expected, composed(recipeOf(dwdInput to whole, b, a), rows(0, 0, 0, 0, 0, 0, 0, 0), bTile, aTile))
    }

    @Test
    fun aNetworksValueOnItsGroundBeatsWhatAnotherNetworkFilledIn() {
        val a = input("a-1", "ch") to settled(0..3, 0..5)
        val b = input("b-1", "fr") to settled(4..7, 2..7)
        // A reaches column 4, which is B's ground: A's 3 is laid under there, and B's 2 replaces it.
        val out = composed(recipeOf(dwdInput to whole, a, b), rows(0, 0, 0, 0, 0, 0, 0, 0), rows(3, 3, 3, 3, 3, 3, 0, 0), rows(0, 0, 0, 0, 2, 0, 2, 2))
        assertEquals(listOf(3, 3, 3, 3, 2, 3, 2, 2), out)
    }

    @Test
    fun noDataNeverOverwritesAndNeverFills() {
        val recipe = recipeOf(dwdInput to whole, pl to onGround)
        // The network's 255 on its ground leaves DWD's 5, and in its band leaves nothing.
        assertEquals(listOf(5, 0, 0, 0, 0, 0, 0, 0), composed(recipe, rows(5, 0, 0, 0, 0, 0, 0, 0), rows(255, 255, 255, 255, 255, 255, 255, 255)))
        // DWD's own 255 is not laid: the network fills there.
        assertEquals(listOf(7, 7, 7, 7, 7, 7, 0, 0), composed(recipe, rows(255, 255, 255, 255, 255, 255, 255, 255), rows(7, 7, 7, 7, 7, 7, 7, 7)))
    }

    @Test
    fun anEmptyPartLaysNothing() {
        val empty = TileCut.Shape.Settled(TileMask.Empty, TileMask.Empty)
        val recipe = recipeOf(dwdInput to whole, pl to empty)
        assertEquals(listOf(1, 1, 1, 1, 1, 1, 1, 1), composed(recipe, rows(1, 1, 1, 1, 1, 1, 1, 1), rows(9, 9, 9, 9, 9, 9, 9, 9)))
    }

    @Test
    fun rainJustWestOfThePolishBorderShowsWhereDwdIsDry() {
        // z6 x 34 around Frankfurt (Oder): Germany's radar is dry along the Oder, Poland's sees rain across the border.
        val size = 512
        val frankfurt = tileAt(6, 14.55, 52.35)
        val plan = FramePlan.of(RadarFrame(1, "dwd", 1, false, listOf("pl-1"), networkCodes = mapOf("pl-1" to "pl")), "classic")
        val recipe = assertNotNull(plan.recipe(frankfurt.z, frankfurt.x, frankfurt.tmsY))
        assertEquals(listOf("dwd", "pl-1"), recipe.parts.map { it.input.tileId })
        val rain = ValueTile(size, ByteArray(size * size) { 40 })
        val dry = ValueTile(size, ByteArray(size * size))
        val box = NetworkCoverage.tile(frankfurt.z, frankfurt.x, frankfurt.tmsY)
        fun valueAt(out: ValueTile, lon: Double, lat: Double): Int {
            val x = lon / 180.0 * half
            val y = ln(tan(PI / 4 + lat * PI / 360.0)) / PI * half
            val column = ((x - box.minX) / (box.maxX - box.minX) * size).toInt()
            val row = ((box.maxY - y) / (box.maxY - box.minY) * size).toInt()
            return out.values[row * size + column].toInt()
        }

        val withoutDwd = FrameComposer.compose(recipe, listOf(dry, rain), ::mask)
        assertEquals(40, valueAt(withoutDwd, 15.5, 52.35), "in Poland")
        assertEquals(40, valueAt(withoutDwd, 14.2, 52.35), "25 km into Germany: the old cut ended the rain at the border")
        assertEquals(0, valueAt(withoutDwd, 12.5, 52.35), "130 km into Germany")

        // Where Germany's radar sees rain too, it is the one shown, up to the border.
        val germanRain = ValueTile(size, ByteArray(size * size) { 20 })
        val withDwd = FrameComposer.compose(recipe, listOf(germanRain, rain), ::mask)
        assertEquals(40, valueAt(withDwd, 15.5, 52.35))
        assertEquals(20, valueAt(withDwd, 14.2, 52.35))
        assertEquals(20, valueAt(withDwd, 12.5, 52.35))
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
        // Alone, the Swiss tile is laid over its ground and under its band, that is wherever its reach has the pixel.
        val settled = TileCut(keep = "ch").mask(at.z, at.x, at.tmsY, size)
        val expected = ByteArray(size * size) {
            val v = enlarged.values[it]
            val laid = keeps(settled.over, it % size, it / size, size) || keeps(settled.under, it % size, it / size, size)
            if (laid && v != 0.toByte() && v != (-1).toByte()) v else 0
        }
        assertContentEquals(expected, composed.values)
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
            val touches = NetworkCoverage.keeps(NetworkCoverage.reach("be"), at.z, at.x, at.tmsY) &&
                TileCut(keep = "be").shape(at.z, at.x, at.tmsY) != TileCut.Shape.Settled(TileMask.Empty, TileMask.Empty)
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
        assertTrue(assertNotNull(key(nine)).startsWith("c2/classic/6/"))
    }

    @Test
    fun aTileOfOneUncutPartPassesThrough() {
        val hamburg = tileAt(7, 10.0, 53.55)
        val plan = FramePlan.of(frame, "classic")
        val recipe = assertNotNull(plan.recipe(hamburg.z, hamburg.x, hamburg.tmsY))
        assertTrue(recipe.passThrough)
        assertEquals("c2/classic/7/${hamburg.x}/${hamburg.tmsY}/dwd@7", recipe.key)
        // Deeper than an input's max zoom it is read from the ancestor: not a pass-through any more.
        val capped = FramePlan.of(frame.copy(networkTileIds = emptyList(), networkCodes = emptyMap()), "classic")
            .copy(inputs = listOf(plan.inputs.first().copy(maxZoom = 6)))
        assertTrue(!assertNotNull(capped.recipe(hamburg.z, hamburg.x, hamburg.tmsY)).passThrough)
        // A forecast frame has DWD's tiles only.
        val forecast = FramePlan.of(RadarFrame(2, "nowcast", 1, true), "classic")
        assertTrue(assertNotNull(forecast.recipe(hamburg.z, hamburg.x, hamburg.tmsY)).passThrough)
        // A Swiss tile far from any border has DWD's part and the Swiss part laid whole.
        val bern = tileAt(9, 9.53, 46.85) // Chur, far from the French border
        val swiss = assertNotNull(plan.recipe(bern.z, bern.x, bern.tmsY))
        assertEquals(listOf("dwd", "ch-1"), swiss.parts.map { it.input.tileId })
        assertEquals(whole, swiss.parts.last().shape)
        assertFalse(swiss.passThrough)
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
