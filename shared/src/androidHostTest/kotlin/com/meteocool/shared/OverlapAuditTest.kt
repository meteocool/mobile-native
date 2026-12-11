package com.meteocool.shared

import com.meteocool.shared.radar.NetworkCoverage
import com.meteocool.shared.radar.NetworkPolygons
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A composed tile has one value per pixel, where today's layers would blend two networks that both keep it. So no
 * two networks' exclusive grounds may share a pixel: this counts them over every tile from z3 to z9 where two such
 * grounds can meet (on the JVM only, it takes a few seconds).
 */
class OverlapAuditTest {
    private val half = 20037508.342789244
    private val size = 512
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
                        TileCut.Piece(codes[i], keep = true).inside(z, x, y, size),
                        TileCut.Piece(codes[j], keep = true).inside(z, x, y, size),
                    )
                    if (both > 0) found += "${codes[i]}/${codes[j]} z$z/$x/$y: $both px"
                }
            }
        }
        assertEquals(known, found.toSet())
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
