package com.meteocool.app.map

import androidx.compose.ui.graphics.ImageBitmap
import com.meteocool.shared.radar.PreviewImage
import com.meteocool.shared.radar.PreviewPlan
import com.meteocool.shared.radar.RadarTrace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.compose.map.MapState
import org.maplibre.compose.sources.ImageSourceHandle
import org.maplibre.compose.sources.MutableImageSourceHandle
import org.maplibre.compose.util.PositionQuad
import org.maplibre.compose.util.PreparedImage
import org.maplibre.spatialk.geojson.Position
import kotlin.time.TimeSource

/**
 * The map's scrub preview layer ([MapStyle.PREVIEW_SOURCE]): puts a preview image on it, or takes it away. Set up
 * before the map exists, so [map] and [view] are filled in once it does. Call on the main thread: [show] makes the
 * image's pixels off it and keeps only the swap on it.
 */
internal class PreviewLayer {
    var map: MapState? = null

    /** The view as the map shows it now, for the store's [PreviewImage.fits]; null before the map is laid out. */
    var view: () -> PreviewPlan.View? = { null }

    /** The radar's opacity, which the image carries in its alpha: the layer itself is drawn opaque. */
    var opacity: Double = 0.9

    suspend fun show(image: PreviewImage) {
        val opacity = opacity
        val start = TimeSource.Monotonic.markNow()
        // Expanding up to MAX_PIXELS indices to ARGB and making a bitmap of them is the costly part: not on the main thread.
        val pixels = withContext(Dispatchers.Default) {
            PreparedImage.fromBitmap(previewBitmap(image.argb(opacity), image.width, image.height))
        }
        val built = start.elapsedNow()
        val handle = handle() ?: return
        val swap = TimeSource.Monotonic.markNow()
        val area = image.area
        handle.setBounds(
            PositionQuad(
                Position(area.west, area.north),
                Position(area.east, area.north),
                Position(area.east, area.south),
                Position(area.west, area.south),
            ),
        )
        handle.setImage(pixels)
        RadarTrace.line {
            "scrub-show px=${image.width}x${image.height} build_us=${built.inWholeMicroseconds} " +
                "main_us=${swap.elapsedNow().inWholeMicroseconds}"
        }
    }

    fun hide() {
        handle()?.setImage(blank)
    }

    private fun handle(): MutableImageSourceHandle? =
        (map?.style?.sources?.get(MapStyle.PREVIEW_SOURCE) as? ImageSourceHandle)?.asMutable

    private val blank by lazy { PreparedImage.fromBitmap(ImageBitmap(1, 1)) }
}
