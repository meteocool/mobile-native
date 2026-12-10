package com.meteocool.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.forecast.ForecastHeadline
import com.meteocool.shared.radar.RadarFrame
import io.ktor.client.HttpClient
import kotlinx.coroutines.delay
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.layers.Anchor
import org.maplibre.compose.map.CameraConstraints
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.createMapRuntime
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.Position
import kotlin.math.roundToInt

/** How many radar frames stay loaded as hidden layers. */
private const val LOADED_FRAMES = 4

@Composable
fun App() {
    val dark = isSystemInDarkTheme()
    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        MapScreen(dark)
    }
}

@Composable
private fun MapScreen(dark: Boolean) {
    val client = remember { HttpClient() }
    DisposableEffect(client) { onDispose { client.close() } }
    val feed = remember { MapFeed(MeteocoolApi(client)) }
    LaunchedEffect(feed) { feed.run() }

    val location = rememberUserLocation()
    LaunchedEffect(location) {
        val at = location ?: return@LaunchedEffect
        while (true) {
            feed.refreshForecast(at)
            delay(60_000)
        }
    }

    val overlays = remember { Overlays() }
    val timeline = remember { Timeline() }
    val frames = feed.frames.frames
    val shown: RadarFrame? = timeline.step?.let { feed.frames.at(it) } ?: feed.frames.latest
    val loaded = remember { mutableStateListOf<RadarFrame>() }
    LaunchedEffect(shown?.tileId) {
        val frame = shown ?: return@LaunchedEffect
        loaded.removeAll { it.tileId == frame.tileId }
        loaded.add(frame)
        while (loaded.size > LOADED_FRAMES) loaded.removeAt(0)
    }
    LaunchedEffect(timeline.playing, frames) {
        if (!timeline.playing || frames.isEmpty()) return@LaunchedEffect
        var index = frames.indexOfFirst { it.step == shown?.step }.coerceAtLeast(0)
        while (true) {
            index = (index + 1) % frames.size
            timeline.step = frames[index].step
            delay(if (index == frames.lastIndex) 1500 else 700)
        }
    }

    val runtime = remember {
        createMapRuntime { resourceProvider = MapResources(client) }
    }
    DisposableEffect(runtime) { onDispose { runtime.close() } }
    val language = Locale.current.language
    val style = remember(dark, language) { BaseStyle.Json(MapStyle.json(dark, language)) }

    val mapState = rememberMapState(
        runtime = runtime,
        baseStyle = style,
        initialCameraPosition = CameraPosition(center = Position(10.4, 51.0), zoom = 5.0),
    ) {
        Anchor.Below(MapStyle.FIRST_LABEL) {
            RadarLayers(loaded, shown)
        }
        if (overlays.motion) feed.motion?.let { MotionLayers(it) }
        if (overlays.storms) StormLayers(feed.storms)
        if (overlays.mesocyclones) MesocycloneLayer(feed.mesocyclones)
        if (overlays.lightning) feed.lightning?.let { LightningLayer(it, feed.now) }
        location?.let { LocationLayer(it) }
    }

    Box(Modifier.fillMaxSize()) {
        MaplibreMap(
            modifier = Modifier.fillMaxSize(),
            state = mapState,
            cameraConstraints = CameraConstraints { minZoom = 2.0; maxZoom = 14.0 },
        )
        Sheet(
            headline = ForecastHeadline.of(feed.forecast, feed.now).text
                .takeIf { location != null } ?: "Allow location for the rain forecast here",
            frames = frames,
            shown = shown,
            newestObservation = feed.frames.newestObservation,
            timeline = timeline,
            overlays = overlays,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

private class Timeline {
    /** The step on show, or null to follow the newest observation. */
    var step by mutableStateOf<Long?>(null)
    var playing by mutableStateOf(false)
}

private class Overlays {
    var storms by mutableStateOf(true)
    var mesocyclones by mutableStateOf(true)
    var lightning by mutableStateOf(true)
    var motion by mutableStateOf(false)
}

@Composable
private fun Sheet(
    headline: String,
    frames: List<RadarFrame>,
    shown: RadarFrame?,
    newestObservation: Long?,
    timeline: Timeline,
    overlays: Overlays,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
    ) {
        Column(
            Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(headline, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledIconButton(
                    onClick = { timeline.playing = !timeline.playing },
                    enabled = frames.isNotEmpty(),
                ) {
                    Text(if (timeline.playing) "❚❚" else "▶")
                }
                val index = frames.indexOfFirst { it.step == shown?.step }.coerceAtLeast(0)
                Slider(
                    value = index.toFloat(),
                    onValueChange = {
                        timeline.playing = false
                        timeline.step = frames.getOrNull(it.roundToInt())?.step
                    },
                    valueRange = 0f..(frames.size - 1).coerceAtLeast(1).toFloat(),
                    enabled = frames.size > 1,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stepLabel(shown, newestObservation),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.width(64.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Storms", overlays.storms) { overlays.storms = it }
                Chip("Mesos", overlays.mesocyclones) { overlays.mesocyclones = it }
                Chip("Lightning", overlays.lightning) { overlays.lightning = it }
                Chip("Motion", overlays.motion) { overlays.motion = it }
            }
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onChange: (Boolean) -> Unit) {
    FilterChip(selected = selected, onClick = { onChange(!selected) }, label = { Text(label) })
}

/** The frame's time relative to the newest observation: "now", "−15 min", "+30 min". */
private fun stepLabel(frame: RadarFrame?, newest: Long?): String {
    if (frame == null || newest == null) return "–"
    val minutes = ((frame.step - newest) / 60).toInt()
    return when {
        minutes == 0 -> "now"
        minutes > 0 -> "+$minutes min"
        else -> "−${-minutes} min"
    }
}
