package com.meteocool.app.map

import androidx.compose.ui.graphics.ImageBitmap
import com.meteocool.shared.radar.PreviewImage
import com.meteocool.shared.radar.PreviewPlan
import com.meteocool.shared.radar.RadarTrace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import org.maplibre.compose.layers.MutableLayerHandle
import org.maplibre.compose.map.MapState
import org.maplibre.compose.sources.ImageSourceHandle
import org.maplibre.compose.sources.MutableImageSourceHandle
import org.maplibre.compose.util.PositionQuad
import org.maplibre.compose.util.PreparedImage
import org.maplibre.spatialk.geojson.Position
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource

/**
 * The scrub preview layer: puts a preview image on it, or takes it away. Call on the main thread: [show] makes the
 * image's pixels off it ([build], on [background]) and keeps only the swap on it.
 *
 * The image is opaque as the palette makes it; the layer is drawn at the radar's [opacity], so a new opacity applies
 * to the image already up at once, with nothing rebuilt.
 *
 * The last call wins: a [show] whose image is still being built when another [show] or a [hide] comes, or whose
 * coroutine is cancelled meanwhile, puts nothing on the layer.
 */
internal class PreviewLayer<P>(
    private val target: Target<P>,
    private val build: (PreviewImage) -> P,
    private val background: CoroutineContext = Dispatchers.Default,
) {
    /** Where the images go: the map's preview source and layer ([MapPreviewTarget]), or a fake in tests. */
    interface Target<P> {
        fun setOpacity(opacity: Double)

        fun setImage(area: PreviewPlan.Area, pixels: P)

        fun clear()
    }

    /** The view as the map shows it now, for the store's [PreviewImage.fits]; null before the map is laid out. */
    var view: () -> PreviewPlan.View? = { null }

    /** The radar's opacity, which the layer is drawn at. */
    var opacity: Double = 0.9
        set(value) {
            if (field == value) return
            field = value
            target.setOpacity(value)
        }

    /** Counts the [show] and [hide] calls, so a [show] can tell whether it is still the last one. */
    private var calls = 0L

    /** Shows [image]; false when a later call, or a cancellation, came while it was being built and it shows nothing. */
    suspend fun show(image: PreviewImage): Boolean {
        val call = ++calls
        val start = TimeSource.Monotonic.markNow()
        // Expanding up to MAX_PIXELS indices to ARGB and making a bitmap of them is the costly part: not on the main thread.
        val pixels = withContext(background) { build(image) }
        if (call != calls) return false
        val built = start.elapsedNow()
        val swap = TimeSource.Monotonic.markNow()
        // A new style comes with the layer at its declared opacity: set it with every image.
        target.setOpacity(opacity)
        target.setImage(image.area, pixels)
        RadarTrace.line {
            "scrub-show px=${image.width}x${image.height} build_us=${built.inWholeMicroseconds} " +
                "main_us=${swap.elapsedNow().inWholeMicroseconds}"
        }
        return true
    }

    fun hide() {
        calls++
        target.clear()
    }
}

/** The map's preview source and layer ([MapStyle.PREVIEW_SOURCE], [MapStyle.PREVIEW_LAYER]); nothing before [map] is set. */
internal class MapPreviewTarget : PreviewLayer.Target<PreparedImage> {
    var map: MapState? = null

    override fun setOpacity(opacity: Double) {
        layer()?.setPaintProperty("raster-opacity", JsonPrimitive(opacity))
    }

    override fun setImage(area: PreviewPlan.Area, pixels: PreparedImage) {
        val handle = source() ?: return
        handle.setBounds(
            PositionQuad(
                Position(area.west, area.north),
                Position(area.east, area.north),
                Position(area.east, area.south),
                Position(area.west, area.south),
            ),
        )
        handle.setImage(pixels)
    }

    override fun clear() {
        source()?.setImage(blank)
    }

    private fun source(): MutableImageSourceHandle? =
        (map?.style?.sources?.get(MapStyle.PREVIEW_SOURCE) as? ImageSourceHandle)?.asMutable

    // Declared in the style JSON, not in Compose, so maplibre-compose lets its paint be set.
    private fun layer(): MutableLayerHandle? = map?.style?.layers?.get(MapStyle.PREVIEW_LAYER)?.asMutable

    private val blank by lazy { PreparedImage.fromBitmap(ImageBitmap(1, 1)) }

    companion object {
        /** The map's preview layer: images built opaque, drawn at the layer's opacity. */
        fun previewLayer(target: MapPreviewTarget): PreviewLayer<PreparedImage> =
            PreviewLayer(target, build = { PreparedImage.fromBitmap(previewBitmap(it.argb(), it.width, it.height)) })
    }
}
