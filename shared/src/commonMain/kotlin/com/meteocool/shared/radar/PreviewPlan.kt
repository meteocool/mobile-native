package com.meteocool.shared.radar

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan

/**
 * Which coarse tiles of a radar frame to keep ready so that a scrub along the timeline can show a picture at once,
 * and how a coarse tile is cropped to the view it is shown in. Pure arithmetic: it fetches and draws nothing, and
 * it is not wired to the map yet (L4.1 reads it in the preloader's preview pass, L4.2 shows the result).
 *
 * A preview is an ordinary composed tile [ZOOMS_UP] zooms above the one the frame is shown at, so it has no cache
 * key and no cut logic of its own: [ComposedFrame.recipe] answers both. The map is north up here, as in
 * [NetworkCoverage.inView]; a rotated view is covered by taking its longer side both ways.
 */
object PreviewPlan {
    /** How many zooms above the shown one a preview is made: each step up is a quarter of the tiles, and of the detail. */
    const val ZOOMS_UP = 3

    /** The side of a tile, in pixels: our raster sources have 512 px tiles. */
    const val TILE_SIZE = 512

    /** How far past the view, as a fraction of its longer side each way, tiles are kept: a small pan needs no new ones. */
    const val MARGIN = 0.5

    private const val HALF_WORLD = 20037508.342789244

    /** What the map shows: its centre, the camera [zoom] (MapLibre's, 512 dp wide world at zoom 0) and its size in dp. */
    data class View(val lon: Double, val lat: Double, val zoom: Double, val widthDp: Double, val heightDp: Double)

    /** A rectangle: [left] and [top] from the top left corner, y down. */
    data class Rect(val left: Double, val top: Double, val width: Double, val height: Double)

    /** Which part of a coarse tile ([source], in the tile's pixels) fills which part of the view ([dest], in dp). */
    data class Crop(val source: Rect, val dest: Rect)

    /**
     * The zoom [frame]'s previews are made at for [view]: [ZOOMS_UP] above the zoom the frame is drawn at (the view's
     * tile zoom, but no deeper than the frame is composed), and no coarser than the frame has tiles ([ComposedFrame.minZoom];
     * above it there is nothing to ask for). Null when the frame's minimum is deeper than its maximum.
     */
    fun zoomFor(view: View, frame: ComposedFrame): Int? {
        val shown = min(tileZoomOf(view.zoom), frame.maxZoom)
        val zoom = max(max(shown - ZOOMS_UP, frame.minZoom), 0)
        return if (zoom > frame.maxZoom) null else zoom
    }

    /**
     * The preview tiles to keep for [frame] in [view]: those at [zoomFor] that meet the view grown by [margin], and that
     * draw something (a tile [ComposedFrame.recipe] has no recipe for is answered blank without a request). Nearest
     * the view's centre first, so a preloader that stops early has the middle of the view.
     */
    fun places(view: View, frame: ComposedFrame, margin: Double = MARGIN): List<TileAddress> {
        val z = zoomFor(view, frame) ?: return emptyList()
        val grown = box(view, (0.5 + margin) * max(view.widthDp, view.heightDp), (0.5 + margin) * max(view.widthDp, view.heightDp))
        val n = 1 shl z
        val size = 2 * HALF_WORLD / n
        val x0 = floor((grown.minX + HALF_WORLD) / size).toInt().coerceIn(0, n - 1)
        val x1 = floor((grown.maxX + HALF_WORLD) / size).toInt().coerceIn(0, n - 1)
        val y0 = floor((grown.minY + HALF_WORLD) / size).toInt().coerceIn(0, n - 1)
        val y1 = floor((grown.maxY + HALF_WORLD) / size).toInt().coerceIn(0, n - 1)
        val centreX = mercatorX(view.lon)
        val centreY = mercatorY(view.lat)
        val found = ArrayList<Pair<Double, TileAddress>>()
        for (x in x0..x1) for (y in y0..y1) {
            if (frame.recipe(z, x, y) == null) continue
            val tile = NetworkCoverage.tile(z, x, y)
            val dx = (tile.minX + tile.maxX) / 2 - centreX
            val dy = (tile.minY + tile.maxY) / 2 - centreY
            found += (dx * dx + dy * dy) to TileAddress(z, x, y)
        }
        return found.sortedWith(compareBy({ it.first }, { it.second.x }, { it.second.tmsY })).map { it.second }
    }

    /**
     * The part of tile [at] (a square of [size] pixels) that lies in [view], and where it goes in the view. Null when
     * the tile is outside it. The view is the exact one, without [MARGIN], clipped to the tile: the tile may be larger
     * than the view (a preview is) or smaller (then [Crop.source] is the whole tile and [Crop.dest] a part of the view).
     */
    fun crop(view: View, at: TileAddress, size: Int = TILE_SIZE): Crop? {
        val seen = box(view, view.widthDp / 2, view.heightDp / 2)
        val tile = NetworkCoverage.tile(at.z, at.x, at.tmsY)
        val minX = max(seen.minX, tile.minX)
        val maxX = min(seen.maxX, tile.maxX)
        val minY = max(seen.minY, tile.minY)
        val maxY = min(seen.maxY, tile.maxY)
        if (minX >= maxX || minY >= maxY) return null
        val perPixel = (tile.maxX - tile.minX) / size
        val perDp = metresPerDp(view.zoom)
        // Pixels and dp both count from the top left, so y runs from the northern edge down.
        val source = Rect((minX - tile.minX) / perPixel, (tile.maxY - maxY) / perPixel, (maxX - minX) / perPixel, (maxY - minY) / perPixel)
        val dest = Rect((minX - seen.minX) / perDp, (seen.maxY - maxY) / perDp, (maxX - minX) / perDp, (maxY - minY) / perDp)
        return Crop(source, dest)
    }

    private fun box(view: View, halfWidthDp: Double, halfHeightDp: Double): NetworkCoverage.Box {
        val perDp = metresPerDp(view.zoom)
        val x = mercatorX(view.lon)
        val y = mercatorY(view.lat)
        return NetworkCoverage.Box(x - halfWidthDp * perDp, y - halfHeightDp * perDp, x + halfWidthDp * perDp, y + halfHeightDp * perDp)
    }

    private fun metresPerDp(zoom: Double): Double = 2 * HALF_WORLD / (512.0 * 2.0.pow(zoom))

    private fun mercatorX(lon: Double): Double = lon / 180.0 * HALF_WORLD

    private fun mercatorY(lat: Double): Double {
        val clamped = lat.coerceIn(-85.05, 85.05) * PI / 180.0
        return ln(tan(PI / 4 + clamped / 2)) / PI * HALF_WORLD
    }
}
