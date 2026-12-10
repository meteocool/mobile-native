package com.meteocool.shared.radar

import com.meteocool.shared.asObjectOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlin.io.encoding.Base64
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh

/**
 * Which tiles a radar frame has, as the timeseries publishes it with each frame (`tiles`).
 *
 * The backend writes no tile that would be fully transparent, so most tiles inside a
 * composite's rectangle do not exist, and a network's composite covers only its own
 * country. Asking for those costs a round trip each, and MapLibre walks up to the parent
 * zoom on every refusal. With the index the app answers them itself and never asks.
 *
 * Per zoom level: the rectangle the tiles fall in and one bit per tile of it. XYZ x,
 * TMS y (the numbering the tile URLs use), row major from the rectangle's corner, most
 * significant bit first, base64. The same layout core decodes in `src/lib/tileIndex.ts`.
 */
data class TileIndex(val levels: Map<Int, Rows>) {
    data class Rows(val x: Int, val y: Int, val w: Int, val h: Int, val bits: String) {
        // Null when the bits can't be read, or are too few for the rectangle.
        private val bytes: ByteArray? by lazy {
            runCatching { Base64.decode(bits) }.getOrNull()?.takeIf { it.size * 8 >= w * h }
        }

        fun has(x: Int, tmsY: Int): Boolean {
            val column = x - this.x
            val row = tmsY - y
            if (column < 0 || row < 0 || column >= w || row >= h) return false
            // An index that can't be read rules nothing out: ask for the tile rather than blank the level.
            val bytes = bytes ?: return true
            val at = row * w + column
            val byte = bytes[at shr 3].toInt()
            return byte and (0x80 shr (at and 7)) != 0
        }
    }

    /** The coarsest zoom the frame is tiled at, or null with no levels. */
    val minZoom: Int? get() = levels.keys.minOrNull()

    /** The deepest zoom the frame is tiled at; past it the map overzooms. Null with no levels. */
    val maxZoom: Int? get() = levels.keys.maxOrNull()

    /**
     * Whether the frame has the tile [z]/[x]/[tmsY]. True for a zoom the index says
     * nothing about, because then the only way to know is to ask.
     */
    fun has(z: Int, x: Int, tmsY: Int): Boolean = levels[z]?.has(x, tmsY) ?: true

    /**
     * The area the frame's tiles cover, west, south, east, north in degrees: the
     * deepest level's rectangle, the tightest one. Null with no levels.
     */
    fun bounds(): Bounds? {
        val z = maxZoom ?: return null
        val rows = levels.getValue(z)
        val n = 1 shl z
        return Bounds(
            west = lon(rows.x, n),
            south = lat(rows.y, n),
            east = lon(rows.x + rows.w, n),
            north = lat(rows.y + rows.h, n),
        )
    }

    data class Bounds(val west: Double, val south: Double, val east: Double, val north: Double)

    companion object {
        /** The index of a frame's `tiles` object, or null when it carries none. */
        fun parse(tiles: JsonObject?): TileIndex? {
            tiles ?: return null
            val levels = tiles.entries.mapNotNull { (key, value) ->
                val z = key.toIntOrNull() ?: return@mapNotNull null
                val o = value.asObjectOrNull() ?: return@mapNotNull null
                fun int(name: String) = (o[name] as? JsonPrimitive)?.intOrNull
                val bits = (o["bits"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
                z to Rows(int("x") ?: return@mapNotNull null, int("y") ?: return@mapNotNull null,
                    int("w") ?: return@mapNotNull null, int("h") ?: return@mapNotNull null, bits)
            }.toMap()
            return if (levels.isEmpty()) null else TileIndex(levels)
        }

        private fun lon(x: Int, n: Int): Double = x.toDouble() / n * 360.0 - 180.0

        // A TMS row counts from the south, so its edge is the XYZ edge of n - row.
        private fun lat(tmsY: Int, n: Int): Double {
            val y = 1.0 - tmsY.toDouble() / n
            return atan(sinh(PI * (1 - 2 * y))) * 180.0 / PI
        }
    }
}
