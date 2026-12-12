package com.meteocool.shared.radar

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

/**
 * Which coarse tiles of a radar frame to keep ready so that a scrub along the timeline can show a picture at once,
 * and how a coarse tile is cropped to the view it is shown in. Pure arithmetic: it fetches and draws nothing, and
 * the preloader's preview pass ([FramePreloader]) keeps these tiles of every frame, and [PreviewImage] makes one picture
 * of a frame's tiles over the [area] around the view, which a scrub shows.
 *
 * A preview is an ordinary composed tile [ZOOMS_UP] zooms above the one the frame is shown at, so it has no cache
 * key and no cut logic of its own: [ComposedFrame.recipe] answers both. The map is north up here; a rotated view
 * is covered by growing it by half its diagonal each way. Tile columns and rows are clamped to the world, not
 * wrapped: a view across the antimeridian keeps only the tiles on its own side.
 *
 * The Mercator helpers mirror [NetworkCoverage.tile]'s projection.
 */
object PreviewPlan {
    /** How many zooms above the shown one a preview is made: each step up is a quarter of the tiles, and of the detail. */
    const val ZOOMS_UP = 3

    /** How far past the view, as a fraction of its diagonal each way, tiles are kept: a small pan needs no new ones. */
    const val MARGIN = 0.5

    private const val HALF_WORLD = 20037508.342789244

    /** What the map shows: its centre, the camera [zoom] (MapLibre's, 512 dp wide world at zoom 0) and its size in dp. */
    data class View(val lon: Double, val lat: Double, val zoom: Double, val widthDp: Double, val heightDp: Double)

    /** A rectangle: [left] and [top] from the top left corner, y down. */
    data class Rect(val left: Double, val top: Double, val width: Double, val height: Double)

    /** A tile to keep and what it is made of, so the preloader doesn't ask [ComposedFrame.recipe] again. */
    data class Place(val at: TileAddress, val recipe: TileRecipe)

    /** Which part of a coarse tile ([source], in the tile's pixels) fills which part of the view ([dest], in dp). */
    data class Crop(val source: Rect, val dest: Rect)

    /**
     * The zoom [frame]'s previews are made at for [view]: [ZOOMS_UP] above the zoom the frame is drawn at (the view's
     * tile zoom, but no deeper than the frame is composed), and no coarser than the inputs that reach the view (grown by
     * [margin]) have tiles. [ComposedFrame.recipe] leaves out an input whose index starts deeper than the zoom asked
     * for, so a coarser preview would drop a network that the sharp frame then pops in; and the frame's own
     * [ComposedFrame.minZoom] is the lowest over all inputs, DWD's 0 among them, so it can't be used for this. Never
     * finer than the zoom shown. Null when no input reaches the view.
     */
    fun zoomFor(view: View, frame: ComposedFrame, margin: Double = MARGIN): Int? {
        val grown = grown(view, margin)
        val reaching = frame.inputs.filter { NetworkCoverage.reach(it.code)?.overlaps(grown) ?: true }
        if (reaching.isEmpty()) return null
        val shown = min(tileZoomOf(view.zoom), frame.maxZoom)
        // An input that starts deeper than the zoom shown doesn't draw there, so it can't hold the preview back.
        val deepest = reaching.map { it.index?.minZoom ?: 0 }.filter { it <= shown }.maxOrNull() ?: 0
        // Never finer than the zoom shown: a coarse view must not cost more tiles than the sharp one.
        return min(max(max(shown - ZOOMS_UP, deepest), 0), shown)
    }

    /**
     * The preview tiles to keep for [frame] in [view]: those at [zoomFor] that meet the view grown by [margin], and that
     * draw something (a tile [ComposedFrame.recipe] has no recipe for is answered blank without a request). Nearest
     * the view's centre first, so a preloader that stops early has the middle of the view.
     */
    fun places(view: View, frame: ComposedFrame, margin: Double = MARGIN): List<Place> {
        val z = zoomFor(view, frame, margin) ?: return emptyList()
        val grown = grown(view, margin)
        val n = 1 shl z
        val size = 2 * HALF_WORLD / n
        val x0 = floor((grown.minX + HALF_WORLD) / size).toInt().coerceIn(0, n - 1)
        val x1 = floor((grown.maxX + HALF_WORLD) / size).toInt().coerceIn(0, n - 1)
        val y0 = floor((grown.minY + HALF_WORLD) / size).toInt().coerceIn(0, n - 1)
        val y1 = floor((grown.maxY + HALF_WORLD) / size).toInt().coerceIn(0, n - 1)
        val centreX = mercatorX(view.lon)
        val centreY = mercatorY(view.lat)
        val found = ArrayList<Pair<Double, Place>>()
        for (x in x0..x1) for (y in y0..y1) {
            val recipe = frame.recipe(z, x, y) ?: continue
            val tile = NetworkCoverage.tile(z, x, y)
            val dx = (tile.minX + tile.maxX) / 2 - centreX
            val dy = (tile.minY + tile.maxY) / 2 - centreY
            found += (dx * dx + dy * dy) to Place(TileAddress(z, x, y), recipe)
        }
        return found.sortedWith(compareBy({ it.first }, { it.second.at.x }, { it.second.at.tmsY })).map { it.second }
    }

    /** Whether the tile at [z]/[x]/[tmsY] meets [view] grown by [margin], as the tiles [places] keeps do. */
    fun reaches(view: View, z: Int, x: Int, tmsY: Int, margin: Double = MARGIN): Boolean =
        NetworkCoverage.tile(z, x, tmsY).overlaps(grown(view, margin))

    /**
     * The part of tile [at] (a square of [size] pixels) that lies in [view], and where it goes in the view. Null when
     * the tile is outside it. The view is the exact one, without [MARGIN], clipped to the tile: the tile may be larger
     * than the view (a preview is) or smaller (then [Crop.source] is the whole tile and [Crop.dest] a part of the view).
     */
    fun crop(view: View, at: TileAddress, size: Int = FrameComposer.TILE_SIZE): Crop? {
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

    /**
     * The part of the world a preview image for [view] covers ([PreviewImage]): the view grown by [margin] as [places]
     * grows it, so the tiles [places] keeps fill it, clamped to the Web Mercator world. Corners in degrees.
     */
    class Area internal constructor(internal val box: NetworkCoverage.Box) {
        val west: Double get() = lonOf(box.minX)
        val east: Double get() = lonOf(box.maxX)
        val south: Double get() = latOf(box.minY)
        val north: Double get() = latOf(box.maxY)

        override fun equals(other: Any?): Boolean = other is Area && other.box == box
        override fun hashCode(): Int = box.hashCode()
        override fun toString(): String = "Area(w=$west s=$south e=$east n=$north)"
    }

    fun area(view: View, margin: Double = MARGIN): Area = Area(clamped(grown(view, margin)))

    /**
     * Whether [area] still covers [view] whichever way it is turned (the view grown by half its diagonal), so a
     * preview made for it can be shown in [view]. Only the position is checked; the zoom is the caller's.
     */
    fun covers(area: Area, view: View): Boolean {
        val seen = clamped(grown(view, 0.0))
        val box = area.box
        return seen.minX >= box.minX && seen.maxX <= box.maxX && seen.minY >= box.minY && seen.maxY <= box.maxY
    }

    private fun clamped(box: NetworkCoverage.Box) = NetworkCoverage.Box(
        box.minX.coerceIn(-HALF_WORLD, HALF_WORLD),
        box.minY.coerceIn(-HALF_WORLD, HALF_WORLD),
        box.maxX.coerceIn(-HALF_WORLD, HALF_WORLD),
        box.maxY.coerceIn(-HALF_WORLD, HALF_WORLD),
    )

    /** The view grown by [margin] of its diagonal each way: whichever way it is turned, it is inside. */
    private fun grown(view: View, margin: Double): NetworkCoverage.Box {
        val half = hypot(view.widthDp, view.heightDp) * (0.5 + margin)
        return box(view, half, half)
    }

    private fun box(view: View, halfWidthDp: Double, halfHeightDp: Double): NetworkCoverage.Box {
        val perDp = metresPerDp(view.zoom)
        val x = mercatorX(view.lon)
        val y = mercatorY(view.lat)
        return NetworkCoverage.Box(x - halfWidthDp * perDp, y - halfHeightDp * perDp, x + halfWidthDp * perDp, y + halfHeightDp * perDp)
    }

    private fun metresPerDp(zoom: Double): Double = 2 * HALF_WORLD / (512.0 * 2.0.pow(zoom))

    private fun mercatorX(lon: Double): Double = lon / 180.0 * HALF_WORLD

    private fun lonOf(x: Double): Double = x / HALF_WORLD * 180.0

    private fun latOf(y: Double): Double = atan(sinh(y / HALF_WORLD * PI)) * 180.0 / PI

    private fun mercatorY(lat: Double): Double {
        val clamped = lat.coerceIn(-85.05, 85.05) * PI / 180.0
        return ln(tan(PI / 4 + clamped / 2)) / PI * HALF_WORLD
    }
}
