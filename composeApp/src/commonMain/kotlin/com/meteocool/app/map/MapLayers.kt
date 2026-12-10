package com.meteocool.app.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.meteocool.app.core.location.LatLon
import com.meteocool.shared.api.LightningLayer
import com.meteocool.shared.api.MotionLayer
import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.overlays.OverlayGeoJson
import com.meteocool.shared.radar.RadarFrame
import kotlinx.serialization.json.JsonPrimitive
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.layers.Layer
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.TileScheme
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.sources.rememberRasterTileSource
import org.maplibre.compose.sources.rememberVectorTileSource
import org.maplibre.compose.style.TransitionOptions
import kotlin.time.Duration.Companion.milliseconds

/** The colour table radar tiles are painted with; the app has no setting for it yet. */
const val RADAR_PALETTE = "classic"

/**
 * One raster layer per frame in [loaded], only [shown] visible. Frames that were
 * shown recently stay loaded (hidden), so stepping back and forth through the
 * timeline does not fetch their tiles again.
 */
@Composable
fun RadarLayers(loaded: List<RadarFrame>, shown: RadarFrame?, palette: String = RADAR_PALETTE) {
    loaded.forEach { frame ->
        key(frame.tileId, palette) {
            val source = rememberRasterTileSource(listOf(TileUrls.radar(frame.tileId, palette, frame.bucket)), tileSize = 512) {
                scheme = TileScheme.Tms
                minZoom = 3
                maxZoom = 9
            }
            Layer(id = "radar-$palette-${frame.tileId}", type = "raster", source = source) {
                paint("raster-opacity", js(if (frame.tileId == shown?.tileId) 0.9 else 0.0))
                paint("raster-fade-duration", js(0))
                paintTransition("raster-opacity", TransitionOptions(duration = 200.milliseconds))
            }
        }
    }
}

/** Storm cells, coloured by severity, with the path each one took. */
@Composable
fun StormLayers(geoJson: String) {
    key(geoJson) {
        val source = rememberGeoJsonSource(GeoJsonData.JsonString(geoJson))
        val severityColour = listOf("match", listOf("to-number", listOf("get", "severity"))) +
            OverlayGeoJson.SEVERITY_COLOURS.flatMapIndexed { i, c -> listOf(i, c) } +
            OverlayGeoJson.SEVERITY_COLOURS[0]
        val opacity = listOf("coalesce", listOf("to-number", listOf("get", "opacity")), 1)
        val hail = listOf("to-boolean", listOf("coalesce", listOf("get", "hail"), false))
        Layer(id = "storm-paths", type = "line", source = source) {
            root("filter", js(listOf("==", listOf("get", "kind"), "path")))
            layout("line-cap", js("round"))
            paint("line-color", js(severityColour))
            paint("line-width", js(listOf("+", 2, listOf("to-number", listOf("get", "severity")))))
            paint("line-opacity", js(opacity))
        }
        Layer(id = "storm-cells", type = "circle", source = source) {
            root("filter", js(listOf("==", listOf("get", "kind"), "cell")))
            paint("circle-radius", js(listOf("+", 6, listOf("*", 2, listOf("to-number", listOf("get", "severity"))))))
            paint("circle-color", js(severityColour))
            paint("circle-opacity", js(opacity))
            paint("circle-stroke-color", js(listOf("case", hail, "#e03131", "#ffffff")))
            paint("circle-stroke-width", js(listOf("case", hail, 3, 1.5)))
            paint("circle-stroke-opacity", js(opacity))
        }
    }
}

/** Mesocyclones and meteocool's own rotation signatures, as rings. */
@Composable
fun MesocycloneLayer(geoJson: String) {
    key(geoJson) {
        val source = rememberGeoJsonSource(GeoJsonData.JsonString(geoJson))
        Layer(id = "mesocyclones", type = "circle", source = source) {
            paint("circle-radius", js(listOf("to-number", listOf("get", "radius"))))
            paint("circle-color", js("rgba(0,0,0,0)"))
            paint("circle-stroke-width", js(2.5))
            paint("circle-stroke-color", js(listOf("case", listOf("==", listOf("get", "kind"), "meso"), "#e03131", "rgb(200,10,40)")))
        }
    }
}

/** Lightning strikes as crosses, white when fresh and darkening with age; grey after two hours. */
@Composable
fun LightningLayer(layer: LightningLayer, nowSeconds: Long) {
    key(layer.tileId) {
        val source = rememberVectorTileSource(tiles = listOf(TileUrls.lightning(layer.tileId))) { maxZoom = 9 }
        val age = listOf("-", nowSeconds, listOf("to-number", listOf("get", "time_wall")))
        Layer(id = "lightning", type = "symbol", source = source) {
            root("source-layer", JsonPrimitive(layer.sourceLayer))
            layout("text-field", js("+"))
            layout("text-font", js(listOf(MapStyle.FONT_BOLD)))
            layout("text-size", js(listOf("interpolate", listOf("linear"), listOf("zoom"), 4, 16, 10, 26)))
            layout("text-allow-overlap", js(true))
            layout("text-ignore-placement", js(true))
            paint(
                "text-color",
                js(
                    listOf(
                        "case", listOf(">", age, 7200), "#aaaaaa",
                        listOf(
                            "interpolate", listOf("linear"), age,
                            0, "#ffffff", 300, "#ffe066", 1200, "#ff922b", 3600, "#e03131", 7200, "#862e9c",
                        ),
                    ),
                ),
            )
            paint("text-halo-color", js("#1b1e23"))
            paint("text-halo-width", js(1))
        }
    }
}

/**
 * Where the rain is moving: an arrow per vector, from the level of detail that
 * fits the zoom (level 10 at zoom 0, down to level 2 from zoom 8 on).
 */
@Composable
fun MotionLayers(layer: MotionLayer) {
    key(layer.tileId) {
        val source = rememberVectorTileSource(tiles = listOf(TileUrls.motion(layer.tileId))) { maxZoom = 8 }
        val arrow = image(rememberVectorPainter(ARROW), size = DpSize(18.dp, 18.dp))
        val n = listOf("to-number", listOf("get", "n"))
        val e = listOf("to-number", listOf("get", "e"))
        val rotation = listOf(
            "case", listOf("==", n, 0), listOf("case", listOf(">", e, 0), 90, 270),
            listOf("+", listOf("*", listOf("atan", listOf("/", e, n)), 57.29578), listOf("case", listOf("<", n, 0), 180, 0)),
        )
        for (z in 0..8) {
            Layer(id = "motion-$z", type = "symbol", source = source) {
                root("source-layer", JsonPrimitive("motion"))
                root("minzoom", JsonPrimitive(z))
                if (z < 8) root("maxzoom", JsonPrimitive(z + 1))
                root("filter", js(listOf("==", listOf("to-number", listOf("get", "level")), 10 - z)))
                layout("icon-image", arrow)
                layout("icon-rotate", js(rotation))
                layout("icon-rotation-alignment", js("map"))
                layout("icon-allow-overlap", js(true))
                layout("icon-ignore-placement", js(true))
            }
        }
    }
}

/** The user's position as a blue dot. */
@Composable
fun LocationLayer(at: LatLon) {
    key(at) {
        val point = """{"type":"Feature","geometry":{"type":"Point","coordinates":[${at.lon},${at.lat}]},"properties":{}}"""
        val source = rememberGeoJsonSource(GeoJsonData.JsonString(point))
        Layer(id = "location", type = "circle", source = source) {
            paint("circle-radius", js(7))
            paint("circle-color", js("#1a73e8"))
            paint("circle-stroke-color", js("#ffffff"))
            paint("circle-stroke-width", js(2.5))
        }
    }
}

/** An arrow pointing north; the layer turns it to the motion's bearing. */
private val ARROW: ImageVector = ImageVector.Builder("motion-arrow", 18.dp, 18.dp, 18f, 18f).apply {
    path(fill = SolidColor(Color(0xFF1B1E23)), stroke = SolidColor(Color.White), strokeLineWidth = 1f) {
        moveTo(9f, 1f)
        lineTo(15f, 10f)
        lineTo(11f, 10f)
        lineTo(11f, 17f)
        lineTo(7f, 17f)
        lineTo(7f, 10f)
        lineTo(3f, 10f)
        close()
    }
}.build()
