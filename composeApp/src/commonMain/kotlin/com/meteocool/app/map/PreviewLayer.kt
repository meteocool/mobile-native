package com.meteocool.app.map

import androidx.compose.ui.graphics.ImageBitmap
import com.meteocool.shared.radar.PreviewImage
import com.meteocool.shared.radar.PreviewPlan
import org.maplibre.compose.map.MapState
import org.maplibre.compose.sources.ImageSourceHandle
import org.maplibre.compose.util.PositionQuad
import org.maplibre.compose.util.PreparedImage
import org.maplibre.spatialk.geojson.Position

/**
 * The map's scrub preview layer ([MapStyle.PREVIEW_SOURCE]): puts a preview image on it, or takes it away. Set up
 * before the map exists, so [map] and [view] are filled in once it does. Call on the main thread.
 */
internal class PreviewLayer {
    var map: MapState? = null

    /** The view as the map shows it now, for the store's [PreviewImage.fits]; null before the map is laid out. */
    var view: () -> PreviewPlan.View? = { null }

    /** The radar's opacity, which the image carries in its alpha: the layer itself is drawn opaque. */
    var opacity: Double = 0.9

    fun show(image: PreviewImage?) {
        val handle = (map?.style?.sources?.get(MapStyle.PREVIEW_SOURCE) as? ImageSourceHandle)?.asMutable ?: return
        if (image == null) {
            handle.setImage(blank)
            return
        }
        val area = image.area
        handle.setBounds(
            PositionQuad(
                Position(area.west, area.north),
                Position(area.east, area.north),
                Position(area.east, area.south),
                Position(area.west, area.south),
            ),
        )
        handle.setImage(PreparedImage.fromBitmap(previewBitmap(image.argb(opacity), image.width, image.height)))
    }

    private val blank by lazy { PreparedImage.fromBitmap(ImageBitmap(1, 1)) }
}
