package com.meteocool.shared

import com.meteocool.shared.radar.FrameComposer
import com.meteocool.shared.radar.FramePlan
import com.meteocool.shared.radar.NetworkCoverage
import com.meteocool.shared.radar.NetworkPolygons
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.TileAddress
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import com.meteocool.shared.radar.ValueTile
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A composed tile has one value per pixel, and the fallback gives each pixel one owner: the network whose exclusive
 * ground it is on, else DWD. So no two networks' exclusive grounds may share a pixel: [noTwoNetworksKeepThePixel]
 * counts them over every tile from z3 to z9 where two such grounds can meet. And [everyComposedPixelFollowsTheFallback]
 * checks the laying rules on the composed values of real border tiles; the geometry of the bands is checked by
 * TileCutTest's reach test. On the JVM only, they take a few seconds.
 */
class OverlapAuditTest {
    private val half = 20037508.342789244
    private val size = 512
    private val noData: Byte = -1
    private val codes = listOf("ch", "fr", "cz", "pl", "be", "sk", "lt", "ee", "ie", "hr", "dk", "nl", "fi", "se", "no", "us")

    /**
     * In the open Baltic at 20.38° E 58.26° N, core's own Finnish and Swedish edges share a vertex and part by about
     * a centimetre, and one z9 pixel centre lands between them. Core blends it too.
     */
    private val known = setOf("fi/se z9/284/358: 1 px")

    @Test
    fun noTwoNetworksKeepThePixel() {
        val found = mutableListOf<String>()
        for (i in codes.indices) for (j in i + 1 until codes.size) {
            val a = NetworkPolygons.exclusive(codes[i]) ?: continue
            val b = NetworkPolygons.exclusive(codes[j]) ?: continue
            if (!a.box.overlaps(b.box)) continue
            val box = NetworkCoverage.Box(
                maxOf(a.box.minX, b.box.minX), maxOf(a.box.minY, b.box.minY),
                minOf(a.box.maxX, b.box.maxX), minOf(a.box.maxY, b.box.maxY),
            )
            for (z in 3..9) {
                val tile = 2 * half / (1 shl z)
                fun at(m: Double) = floor((m + half) / tile).toInt().coerceIn(0, (1 shl z) - 1)
                for (x in at(box.minX)..at(box.maxX)) for (y in at(box.minY)..at(box.maxY)) {
                    val ground = NetworkCoverage.tile(z, x, y)
                    if (a.cover(ground) == NetworkPolygons.Cover.OUTSIDE || b.cover(ground) == NetworkPolygons.Cover.OUTSIDE) continue
                    val both = both(
                        TileCut.Piece(codes[i], TileCut.Piece.Kind.GROUND).inside(z, x, y, size),
                        TileCut.Piece(codes[j], TileCut.Piece.Kind.GROUND).inside(z, x, y, size),
                    )
                    if (both > 0) found += "${codes[i]}/${codes[j]} z$z/$x/$y: $both px"
                }
            }
        }
        assertEquals(known, found.toSet())
    }

    @Test
    fun everyComposedPixelFollowsTheFallback() {
        val frame = RadarFrame(1, "dwd", 1, false, codes.map { "$it-1" }, networkCodes = codes.associateBy { "$it-1" })
        val plan = FramePlan.of(frame, "classic")
        var filled = 0
        var onGround = 0
        listOf(
            tileAt(7, 6.08, 50.78), // Aachen: nl, be
            tileAt(7, 7.59, 47.56), // Basel: ch, fr
            tileAt(7, 14.55, 52.35), // Frankfurt (Oder): pl
            tileAt(8, 9.43, 54.78), // Flensburg: dk
            tileAt(8, 12.4, 50.1), // the Bavarian-Czech border: cz
            tileAt(8, 7.75, 48.58), // Strasbourg: fr
            tileAt(6, 10.0, 51.0), // all of Germany, with a bit of every neighbour
        ).forEach { at ->
            val recipe = assertNotNull(plan.recipe(at.z, at.x, at.tmsY))
            val tiles = recipe.parts.map { ValueTile(size, noise(it.input.tileId, size)) }
            val out = FrameComposer.compose(recipe, tiles) { piece, a, s -> piece.inside(a.z, a.x, a.tmsY, s) }.values
            val networks = recipe.parts.drop(1).mapIndexed { i, part ->
                val code = assertNotNull(part.input.code)
                Triple(
                    tiles[i + 1].values,
                    TileCut.Piece(code, TileCut.Piece.Kind.GROUND).inside(at.z, at.x, at.tmsY, size),
                    TileCut.Piece(code, TileCut.Piece.Kind.REACH).inside(at.z, at.x, at.tmsY, size),
                )
            }
            val dwd = tiles.first().values
            for (p in out.indices) {
                val row = p / size
                val column = p % size
                fun set(v: Byte) = v != 0.toByte() && v != noData
                val own = networks.firstOrNull { (_, ground, _) -> keeps(ground, column, row) }
                val reaching = networks.filter { (_, _, reach) -> keeps(reach, column, row) }.map { it.first[p] }.filter(::set)
                val expected: List<Byte> = when {
                    own != null && set(own.first[p]) -> listOf(own.first[p])
                    set(dwd[p]) -> listOf(dwd[p])
                    reaching.isNotEmpty() -> reaching
                    else -> listOf(0)
                }
                assertTrue(out[p] in expected, "$at pixel $column,$row is ${out[p]}, expected one of $expected")
                if (own != null) onGround++
                if (!set(dwd[p]) && out[p] != 0.toByte()) filled++
            }
        }
        assertTrue(onGround > 0 && filled > 0, "$onGround pixels on a network's ground, $filled filled in")
    }

    private fun tileAt(z: Int, lon: Double, lat: Double): TileAddress {
        val x = lon / 180.0 * half
        val y = ln(tan(PI / 4 + lat * PI / 360.0)) / PI * half
        val n = 1 shl z
        return TileAddress(z, floor((x + half) / (2 * half) * n).toInt(), floor((y + half) / (2 * half) * n).toInt())
    }

    /** Values 0 (a third), 255 (one in twenty) and 1 to 254, different for every tile id. */
    private fun noise(tileId: String, size: Int): ByteArray {
        var state = tileId.hashCode().toLong() * 2862933555777941757L + 3037000493L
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

    private fun keeps(mask: TileMask, column: Int, row: Int): Boolean = when (mask) {
        TileMask.Whole -> true
        TileMask.Empty -> false
        is TileMask.Partial -> mask.keeps(column, row)
    }

    private fun both(a: TileMask, b: TileMask): Int = when {
        a == TileMask.Empty || b == TileMask.Empty -> 0
        a == TileMask.Whole && b == TileMask.Whole -> size * size
        a == TileMask.Whole -> count(b)
        b == TileMask.Whole -> count(a)
        else -> {
            val x = (a as TileMask.Partial).bits
            val y = (b as TileMask.Partial).bits
            x.indices.sumOf { (x[it] and y[it]).countOneBits() }
        }
    }

    private fun count(m: TileMask): Int = (m as TileMask.Partial).bits.sumOf { it.countOneBits() }
}
