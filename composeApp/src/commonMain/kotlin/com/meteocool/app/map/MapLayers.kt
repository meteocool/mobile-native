package com.meteocool.app.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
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
import com.meteocool.shared.radar.ComposedFrame
import kotlinx.serialization.json.JsonPrimitive
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.layers.Layer
import org.maplibre.compose.layers.LayerProperties
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.TileScheme
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.sources.rememberRasterTileSource
import org.maplibre.compose.sources.rememberVectorTileSource
import org.maplibre.compose.style.TransitionOptions
import kotlin.time.Duration.Companion.milliseconds

/**
 * How long a frame takes to fade in over the one drawn before, and a radar tile over what was drawn there before
 * (except while playing: [RadarPaint]). A step fades the new frame in over the old one, which stays fully drawn
 * under it and is hidden at once when the fade is over (see MapScreen), so this must fit in a playback step
 * (450 ms) with time to rest.
 */
internal const val RADAR_FADE_MS = 200

/**
 * The opacity of a frame mounted [ahead]: too faint to see (under one 255th, even at full radar opacity), but not
 * 0, for which MapLibre would ask for none of its tiles.
 */
internal const val AHEAD_OPACITY = 0.001

/**
 * The radar: one raster source per frame, whose tiles [MapResources] composes from DWD's and the national networks'
 * ([ComposedFrame]), each network laid over DWD on its own ground and under it near by
 * ([com.meteocool.shared.radar.TileCut]), and coloured with the frame's palette
 * ([com.meteocool.shared.radar.RadarProducts.paletteFor]). A step mounts one source, and the map asks
 * for one tile per place. [layers] ([composedLayers]) names the sources bottom to top and how each is drawn: only the
 * drawn frame visible, the held one under it while that fades in, and frames ahead too faintly to see, so the map loads
 * their tiles before they are shown ([MapResources.progress]). Frames shown recently stay mounted, hidden, so stepping
 * back and forth does not fetch their tiles again.
 */
@Composable
internal fun ComposedRadarLayers(
    layers: List<ComposedLayer>,
    resources: MapResources,
    opacity: Double = 0.9,
    /** How long a frame takes to fade in; 0 draws a step at once ([DragMode]). */
    fadeMs: Int = RADAR_FADE_MS,
    /** How long a tile takes to fade in over its parent; 0 while playing, so late tiles don't flicker in. */
    tileFadeMs: Int = fadeMs,
) {
    layers.forEach { (frame, look) ->
        key(frame.signature) {
            remember(frame.signature) { resources.register(frame) }
            // By signature only: a look change (hidden, ahead, visible) keeps the source, so it keeps what the map was
            // answered for it too. A new record would read as asked of nothing, and the frame would wait out
            // FrameReadiness.SILENT before it counted as ready, though its tiles were in.
            val asks = remember(frame.signature) { resources.mounted(frame.signature) }
            DisposableEffect(asks) { onDispose { resources.unmounted(frame.signature, asks) } }
            val source = rememberRasterTileSource(listOf(TileUrls.composed(frame.signature)), tileSize = 512) {
                scheme = TileScheme.Tms
                maxZoom = frame.maxZoom
                // An input whose index names no min zoom is drawn from z3.
                minZoom = minOf(frame.inputs.minOfOrNull { it.index?.minZoom ?: 3 } ?: 3, frame.maxZoom)
            }
            Layer(id = "radar-c-${frame.signature}", type = "raster", source = source) {
                val paint = RadarPaint.of(look, opacity, fadeMs, tileFadeMs)
                // The transition first, so an opacity changed in the same update runs on the new duration.
                paintTransition("raster-opacity", TransitionOptions(duration = paint.transitionMs.milliseconds))
                paint("raster-opacity", js(paint.opacity))
                paint("raster-fade-duration", js(paint.tileFadeMs))
            }
        }
    }
}

/**
 * How one composed layer is painted for its [Look]: its [opacity], how long a change to it takes ([transitionMs]),
 * and how long its tiles fade in over their parents ([tileFadeMs]).
 *
 * Only a layer becoming visible fades. One that stops being visible goes at once: it is the frame held under the one
 * drawn now, which has faded in over it by then (MapScreen draws the drawn frame on top, [composedLayers]). Fading it
 * out as well would add a second transition to every step, during which both frames' rain adds up and pulses.
 */
internal data class RadarPaint(val opacity: Double, val transitionMs: Int, val tileFadeMs: Int) {
    companion object {
        fun of(look: Look, radarOpacity: Double, fadeMs: Int, tileFadeMs: Int): RadarPaint = when (look) {
            Look.VISIBLE -> RadarPaint(radarOpacity, fadeMs, tileFadeMs)
            Look.AHEAD -> RadarPaint(AHEAD_OPACITY, 0, tileFadeMs)
            Look.HIDDEN -> RadarPaint(0.0, 0, tileFadeMs)
        }
    }
}

/**
 * Weather stations with the chosen value as a label (see
 * [com.meteocool.shared.stations.StationObservations]); for wind an arrow
 * turned with the wind above the label.
 */
@Composable
fun StationLayer(geoJson: String) {
    // No key on the data: the source keeps its id and MapLibre swaps the data in, instead of the layers being rebuilt.
    val source = rememberGeoJsonSource(GeoJsonData.JsonString(geoJson))
    Layer(id = "station-arrows", type = "symbol", source = source) {
        root("filter", js(listOf("has", "rotation")))
        layout("text-field", js("\u2193"))
        layout("text-font", js(listOf(MapStyle.FONT_BOLD)))
        layout("text-size", js(18))
        layout("text-rotate", js(listOf("to-number", listOf("get", "rotation"))))
        layout("text-rotation-alignment", js("map"))
        layout("text-offset", js(listOf(0, -0.7)))
        layout("text-allow-overlap", js(true))
        paint("text-color", js("#1b1e23"))
        paint("text-halo-color", js("#ffffff"))
        paint("text-halo-width", js(1.5))
    }
    Layer(id = "station-labels", type = "symbol", source = source) {
        layout("text-field", js(listOf("get", "label")))
        layout("text-font", js(listOf(MapStyle.FONT_BOLD)))
        layout("text-size", js(12))
        layout("text-offset", js(listOf("case", listOf("has", "rotation"), listOf("literal", listOf(0, 0.8)), listOf("literal", listOf(0, 0)))))
        layout("text-padding", js(4))
        paint("text-color", js("#1b1e23"))
        paint("text-halo-color", js(listOf("get", "colour")))
        paint("text-halo-width", js(2.5))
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
        Layer(id = "lightning", type = "symbol", source = source) {
            root("source-layer", JsonPrimitive(layer.sourceLayer))
            strikeStyle(nowSeconds)
        }
    }
}

/** The strikes newer than the tile set ([com.meteocool.shared.overlays.LightningStrikes]), drawn as the tiles' own. */
@Composable
fun RecentStrikesLayer(geoJson: String, nowSeconds: Long) {
    val source = rememberGeoJsonSource(GeoJsonData.JsonString(geoJson))
    Layer(id = "lightning-recent", type = "symbol", source = source) { strikeStyle(nowSeconds) }
}

/** A "+" per strike, white when new, through yellow, orange and red to purple at two hours, grey beyond. */
private fun LayerProperties.strikeStyle(nowSeconds: Long) {
    val age = listOf("-", nowSeconds, listOf("to-number", listOf("get", "time_wall")))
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
