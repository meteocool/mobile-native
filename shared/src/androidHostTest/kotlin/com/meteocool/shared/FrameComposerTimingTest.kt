package com.meteocool.shared

import com.meteocool.shared.radar.FrameComposer
import com.meteocool.shared.radar.FramePlan
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.TileAddress
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import com.meteocool.shared.radar.ValueTile
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/**
 * How long a tile of five parts takes to compose on the JVM, printed and not asserted (a limit would only make CI
 * flaky). The masks come from a cache, as the map's do once warm; the first, cold pass that fills it is printed too.
 */
class FrameComposerTimingTest {
    @Test
    fun aTileOfFiveParts() {
        val codes = listOf("ch", "fr", "nl", "be", "cz", "pl", "dk").associateBy { "$it-1" }
        val frame = RadarFrame(1, "dwd", 1, false, codes.keys.toList(), networkCodes = codes)
        val plan = FramePlan.of(frame, "classic")
        val z = 5
        val recipe = (0 until (1 shl z)).flatMap { x -> (0 until (1 shl z)).mapNotNull { y -> plan.recipe(z, x, y) } }
            .maxBy { it.parts.size }
        assertTrue(recipe.parts.size >= 5, "${recipe.parts.size} parts at most")
        val size = FrameComposer.TILE_SIZE
        var seed = 1L
        val tiles = recipe.parts.map {
            ValueTile(size, ByteArray(size * size) {
                seed = seed * 6364136223846793005L + 1442695040888963407L
                ((seed ushr 33) % 256).toByte()
            })
        }
        val masks = HashMap<Pair<TileCut.Piece, TileAddress>, TileMask>()
        fun mask(piece: TileCut.Piece, at: TileAddress, size: Int) = masks.getOrPut(piece to at) { piece.inside(at.z, at.x, at.tmsY, size) }

        val clock = TimeSource.Monotonic
        val cold = clock.markNow()
        FrameComposer.compose(recipe, tiles, ::mask)
        val coldMs = cold.elapsedNow().inWholeMicroseconds / 1000.0
        repeat(30) { FrameComposer.compose(recipe, tiles, ::mask) }
        val runs = (1..50).map {
            val mark = clock.markNow()
            FrameComposer.compose(recipe, tiles, ::mask)
            mark.elapsedNow().inWholeMicroseconds / 1000.0
        }.sorted()
        val pieces = recipe.parts.sumOf { (it.shape as? TileCut.Shape.Crossed)?.pieces?.size ?: 0 }
        println(
            "FrameComposer z${recipe.at.z}/${recipe.at.x}/${recipe.at.tmsY}: ${recipe.parts.size} parts, $pieces pieces, " +
                "cold (masks computed) ${coldMs} ms, warm median ${runs[runs.size / 2]} ms, p90 ${runs[runs.size * 9 / 10]} ms",
        )
    }
}
