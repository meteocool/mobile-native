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
import com.meteocool.shared.radar.NetworkCoverage
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.RadarLayerPlan
import com.meteocool.shared.radar.RadarProducts
import com.meteocool.shared.radar.TileIndex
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
import org.maplibre.spatialk.geojson.BoundingBox
import kotlin.time.Duration.Companion.milliseconds

/**
 * How long a radar tile takes to fade in over what was drawn there before, and a frame to fade in or out. A step
 * fades the new frame in, then the old one out (see MapScreen), so twice this must fit in a playback step (450 ms).
 */
internal const val RADAR_FADE_MS = 200

/**
 * The opacity of a frame mounted [ahead]: too faint to see (under one 255th, even at full radar opacity), but not
 * 0, for which MapLibre would ask for none of its tiles.
 */
private const val AHEAD_OPACITY = 0.001

/**
 * One raster layer per tile of the frames in [loaded] ([RadarLayerPlan]), only
 * [shown]'s visible, and [held]'s under it while it fades in. Frames that were
 * shown recently stay loaded (hidden), so stepping back and forth through the
 * timeline does not fetch their tiles again. Frames in [ahead] are mounted too faintly
 * to see, so the map loads their tiles before they are shown ([MapResources.progress]).
 *
 * A frame's national networks (hx) are drawn on top of it, each cut to its own ground
 * and cut out of DWD's tile ([com.meteocool.shared.radar.TileCut]). Reflectivity is
 * coloured with the reader's [palette]; column products keep their fixed scale
 * ([RadarProducts.paletteFor]).
 */
@Composable
fun RadarLayers(
    loaded: List<RadarFrame>,
    shown: RadarFrame?,
    held: RadarFrame?,
    palette: String,
    resources: MapResources,
    cap: Boolean,
    networksInView: Set<String>?,
    ahead: List<RadarFrame>,
    opacity: Double = 0.9,
) {
    // One layer per tile: hx frames can share a network's tile, and a layer id may appear only once.
    RadarLayerPlan.layers(loaded, shown, palette, held, capNetworks = cap, networksInView = networksInView, ahead = ahead).forEach { layer ->
        key(layer.id) {
            val index = layer.index
            // Only for its side effect: registered before the source exists, so not even its first tile
            // is asked for in vain, and again only when the tile or its index changes.
            remember(layer.tileId, index, layer.keep) { resources.register(layer.tileId, index, layer.keep) }
            // Before the source too, so its first request counts towards the frame being ready; again whenever
            // the layer is mounted anew, as its new source asks for its tiles again, or becomes active (visible or
            // ahead) again: a hidden layer asks for nothing, so what it was answered before says nothing of the
            // map now. Ahead turning visible keeps the record.
            val active = layer.visible || layer.ahead
            val asks = remember(layer.id, active) { resources.mounted(layer.tileId) }
            // Gone with the layer: its record must not make a later mount look delivered before it composes again.
            DisposableEffect(asks) { onDispose { resources.unmounted(layer.tileId, asks) } }
            val source = rememberRasterTileSource(listOf(layer.url), tileSize = 512) {
                scheme = TileScheme.Tms
                // From the frame's own index, capped for a live frame: past it MapLibre overzooms instead of
                // asking, and outside the index's rectangle and the network's own it asks for nothing.
                val deepest = layer.maxZoom ?: 9
                maxZoom = deepest
                minZoom = minOf(index?.minZoom ?: 3, deepest)
                bounds(index?.bounds(), layer.extent)?.let { boundingBox = it }
            }
            Layer(id = layer.id, type = "raster", source = source) {
                paint("raster-opacity", js(if (layer.visible) opacity else if (layer.ahead) AHEAD_OPACITY else 0.0))
                // A tile fades in over its coarser parent, which MapLibre draws until it has come.
                paint("raster-fade-duration", js(RADAR_FADE_MS))
                // As long as a tile's fade-in. A frame coming in fades in over the one going out, which fades
                // out only once it is in, so the map never shows through between them.
                paintTransition("raster-opacity", TransitionOptions(duration = RADAR_FADE_MS.milliseconds))
            }
        }
    }
}

/**
 * [RadarLayers] with one source per frame instead of one per network: each frame's tiles are composed by
 * [MapResources] from DWD's and the networks' ([ComposedFrame], [composedOf]), so a step mounts one source and the
 * map asks for one tile per place. Visible, held and ahead frames are drawn as [RadarLayers] draws them.
 */
@Composable
fun ComposedRadarLayers(
    loaded: List<RadarFrame>,
    shown: RadarFrame?,
    held: RadarFrame?,
    resources: MapResources,
    ahead: List<RadarFrame>,
    composedOf: (RadarFrame) -> ComposedFrame,
    opacity: Double = 0.9,
) {
    val aheadIds = ahead.mapTo(HashSet()) { it.tileId }
    val frames = LinkedHashMap<String, Triple<ComposedFrame, Boolean, Boolean>>()
    loaded.forEach { frame ->
        val composed = composedOf(frame)
        val visible = shown != null && (frame.tileId == shown.tileId || frame.tileId == held?.tileId)
        val early = !visible && frame.tileId in aheadIds
        val earlier = frames[composed.signature]
        frames[composed.signature] = if (earlier == null) Triple(composed, visible, early) else {
            val both = earlier.second || visible
            Triple(composed, both, !both && (earlier.third || early))
        }
    }
    frames.values.forEach { (frame, visible, early) ->
        key(frame.signature) {
            remember(frame.signature) { resources.register(frame) }
            val active = visible || early
            val asks = remember(frame.signature, active) { resources.mounted(frame.signature) }
            DisposableEffect(asks) { onDispose { resources.unmounted(frame.signature, asks) } }
            val source = rememberRasterTileSource(listOf(TileUrls.composed(frame.signature)), tileSize = 512) {
                scheme = TileScheme.Tms
                maxZoom = frame.maxZoom
                // As [RadarLayers]: an input whose index names no min zoom is drawn from z3.
                minZoom = minOf(frame.inputs.minOfOrNull { it.index?.minZoom ?: 3 } ?: 3, frame.maxZoom)
            }
            Layer(id = "radar-c-${frame.signature}", type = "raster", source = source) {
                paint("raster-opacity", js(if (visible) opacity else if (early) AHEAD_OPACITY else 0.0))
                paint("raster-fade-duration", js(RADAR_FADE_MS))
                paintTransition("raster-opacity", TransitionOptions(duration = RADAR_FADE_MS.milliseconds))
            }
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

/** Where a layer's tiles lie: its index's rectangle within its network's; null when neither says, or they miss. */
private fun bounds(index: TileIndex.Bounds?, extent: NetworkCoverage.Extent?): BoundingBox? {
    val a = index?.let { listOf(it.west, it.south, it.east, it.north) }
    val b = extent?.let { listOf(it.west, it.south, it.east, it.north) }
    val (west, south, east, north) = when {
        a != null && b != null -> listOf(maxOf(a[0], b[0]), maxOf(a[1], b[1]), minOf(a[2], b[2]), minOf(a[3], b[3]))
        else -> a ?: b ?: return null
    }
    return if (west < east && south < north) BoundingBox(west, south, east, north) else null
}
