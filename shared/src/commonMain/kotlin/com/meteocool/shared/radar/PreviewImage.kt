package com.meteocool.shared.radar

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * One picture of a radar frame around the view, made from its preview tiles ([PreviewPlan.places]) so that a scrub
 * can show the frame with a single image swap instead of mounting a source and waiting for its tiles.
 *
 * It covers [area] ([PreviewPlan.area]: the view grown by [PreviewPlan.MARGIN]) at the preview tiles' own resolution,
 * Germany at z6 on a phone being about 240 x 240 pixels. Kept as palette [indices] and an ARGB [palette] of at most
 * 256 colours, entry 0 transparent, so it costs [bytes] rather than four bytes a pixel until it is shown.
 *
 * It is made for the frame with [signature] and for the view it was made in, and serves another view only while
 * [fits] says so: the view is still inside [area], and the camera is less than a zoom level from where it was.
 */
class PreviewImage(
    val signature: String,
    val zoom: Double,
    val area: PreviewPlan.Area,
    val width: Int,
    val height: Int,
    val indices: ByteArray,
    val palette: IntArray,
    /** How many of the tiles' colours past the 256th were drawn as the last one ([build]): 0 for nearly every frame. */
    val lostColours: Int = 0,
) {
    /** What it costs kept: a byte a pixel and four a colour. */
    val bytes: Long get() = indices.size.toLong() + 4L * palette.size

    /** Whether this picture can be shown for [signature]'s frame in [view]. */
    fun fits(signature: String, view: PreviewPlan.View): Boolean =
        signature == this.signature && abs(view.zoom - zoom) < 1.0 && PreviewPlan.covers(area, view)

    /** The colours as ARGB, row by row, each colour's alpha times [opacity]: what the platform makes a bitmap of. */
    fun argb(opacity: Double = 1.0): IntArray {
        val colours = IntArray(palette.size) { i ->
            val c = palette[i]
            val alpha = ((c ushr 24) * opacity).toInt().coerceIn(0, 255)
            (alpha shl 24) or (c and 0xFFFFFF)
        }
        return IntArray(indices.size) { colours[indices[it].toInt() and 0xFF] }
    }

    companion object {
        /**
         * The most pixels a picture has: the size the L6 spike measured a swap at (256 x 512, 0.5 ms a `setImage`).
         * A view whose preview zoom is close to the zoom shown would otherwise make one several times that.
         */
        const val MAX_PIXELS = 256 * 512

        /**
         * The picture of [signature]'s frame for [view] from its preview tiles at zoom [z]: for each tile of
         * [PreviewPlan.places] its decoded picture, or null for a tile with nothing in it. A place missing from [tiles]
         * is drawn transparent too, as the map draws a tile with no recipe. Sampled nearest, at the tiles' own
         * resolution (at most [MAX_PIXELS]); colours past the 256th take the last one. Null when [view] has no area.
         */
        fun build(
            signature: String,
            view: PreviewPlan.View,
            z: Int,
            tiles: Map<TileAddress, IndexedPng.Image?>,
            margin: Double = PreviewPlan.MARGIN,
        ): PreviewImage? {
            val area = PreviewPlan.area(view, margin)
            val box = area.box
            val boxWidth = box.maxX - box.minX
            val boxHeight = box.maxY - box.minY
            if (boxWidth <= 0 || boxHeight <= 0) return null
            val n = 1 shl z
            val tileMetres = 2 * HALF_WORLD / n
            val native = FrameComposer.TILE_SIZE / tileMetres
            val scale = minOf(native, sqrt(MAX_PIXELS / (boxWidth * boxHeight)))
            val width = max(1, floor(boxWidth * scale).toInt())
            val height = max(1, floor(boxHeight * scale).toInt())
            val perX = boxWidth / width
            val perY = boxHeight / height

            val palette = IntArray(256)
            var colours = 1
            var lost = 0
            val merged = HashMap<Int, Int>()
            // Per tile, its palette entries' merged index; -1 until seen.
            val maps = HashMap<TileAddress, IntArray>()
            val indices = ByteArray(width * height)
            for (row in 0 until height) {
                val y = box.maxY - (row + 0.5) * perY
                val tmsY = floor((y + HALF_WORLD) / tileMetres).toInt().coerceIn(0, n - 1)
                for (column in 0 until width) {
                    val x = box.minX + (column + 0.5) * perX
                    val tx = floor((x + HALF_WORLD) / tileMetres).toInt().coerceIn(0, n - 1)
                    val at = TileAddress(z, tx, tmsY)
                    val image = tiles[at] ?: continue
                    val tile = NetworkCoverage.tile(z, tx, tmsY)
                    val px = ((x - tile.minX) / tileMetres * image.width).toInt().coerceIn(0, image.width - 1)
                    val py = ((tile.maxY - y) / tileMetres * image.height).toInt().coerceIn(0, image.height - 1)
                    val entry = image.indices[py * image.width + px].toInt() and 0xFF
                    val map = maps.getOrPut(at) { IntArray(image.palette.size) { -1 } }
                    var index = map[entry]
                    if (index < 0) {
                        val colour = image.palette[entry]
                        index = when {
                            colour ushr 24 == 0 -> 0
                            else -> merged.getOrPut(colour) {
                                if (colours < palette.size) {
                                    palette[colours] = colour
                                    colours++
                                } else {
                                    lost++
                                    palette.size - 1
                                }
                            }
                        }
                        map[entry] = index
                    }
                    indices[row * width + column] = index.toByte()
                }
            }
            return PreviewImage(signature, view.zoom, area, width, height, indices, palette.copyOf(colours), lost)
        }

        private const val HALF_WORLD = 20037508.342789244
    }
}
