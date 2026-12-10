package com.meteocool.app.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.core.location.rememberLocationPermissionRequest
import com.meteocool.app.map.sheet.ForecastSheet
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.map_error
import com.meteocool.app.resources.map_loading
import com.meteocool.app.resources.map_offline
import com.meteocool.app.resources.map_retry
import com.meteocool.app.ui.theme.LocalDarkTheme
import com.meteocool.shared.radar.RadarFrame
import io.ktor.client.HttpClient
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.interaction.MapInteractions
import org.maplibre.compose.layers.Anchor
import org.maplibre.compose.map.CameraConstraints
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.createMapRuntime
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.Position

/** How many radar frames stay loaded as hidden layers. */
private const val LOADED_FRAMES = 4

@Composable
fun MapScreen(modifier: Modifier = Modifier, viewModel: MapViewModel = koinViewModel()) {
    val dark = LocalDarkTheme.current
    val client = koinInject<HttpClient>()
    val timeline = viewModel.timeline

    val permission by viewModel.location.permission.collectAsState()
    val location by viewModel.location.location.collectAsState()
    val requestPermission = rememberLocationPermissionRequest(viewModel.location)
    LaunchedEffect(Unit) { if (permission == LocationPermission.UNDECIDED) requestPermission() }
    DisposableEffect(viewModel.location) {
        viewModel.location.start()
        onDispose { viewModel.location.stop() }
    }

    val storms by viewModel.settings.observe(MapSettings.STORMS).collectAsState()
    val mesocyclones by viewModel.settings.observe(MapSettings.MESOCYCLONES).collectAsState()
    val lightning by viewModel.settings.observe(MapSettings.LIGHTNING).collectAsState()
    val motion by viewModel.settings.observe(MapSettings.MOTION).collectAsState()
    val palette by viewModel.settings.observe(MapSettings.RADAR_PALETTE).collectAsState()
    val rotateEnabled by viewModel.settings.observe(MapSettings.ROTATE).collectAsState()

    val shown by timeline.shown.collectAsState()
    val loaded = remember { mutableStateListOf<RadarFrame>() }
    LaunchedEffect(shown?.tileId) {
        val frame = shown ?: return@LaunchedEffect
        loaded.removeAll { it.tileId == frame.tileId }
        loaded.add(frame)
        while (loaded.size > LOADED_FRAMES) loaded.removeAt(0)
    }

    val runtime = remember { createMapRuntime { resourceProvider = MapResources(client) } }
    DisposableEffect(runtime) { onDispose { runtime.close() } }
    val language = Locale.current.language
    val style = remember(dark, language) { BaseStyle.Json(MapStyle.json(dark, language)) }

    val mapState = rememberMapState(
        runtime = runtime,
        baseStyle = style,
        initialCameraPosition = CameraPosition(center = Position(10.4, 51.0), zoom = 5.0),
    ) {
        Anchor.Below(MapStyle.FIRST_LABEL) {
            RadarLayers(loaded, shown, palette)
        }
        if (motion) viewModel.motion?.let { MotionLayers(it) }
        if (storms) StormLayers(viewModel.storms)
        if (mesocyclones) MesocycloneLayer(viewModel.mesocyclones)
        if (lightning) viewModel.lightning?.let { LightningLayer(it, viewModel.now) }
        location?.let { LocationLayer(it) }
    }

    Box(modifier.fillMaxSize()) {
        MaplibreMap(
            modifier = Modifier.fillMaxSize(),
            state = mapState,
            cameraConstraints = CameraConstraints { minZoom = 2.0; maxZoom = 14.0 },
            interactions = remember(rotateEnabled) {
                MapInteractions(MapInteractions.Standard) { camera { rotate { enabled = rotateEnabled } } }
            },
        )
        StatusBanner(viewModel.status, viewModel.now, viewModel::retry, Modifier.align(Alignment.TopCenter))
        ForecastSheet(onRequestPermission = requestPermission, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun StatusBanner(status: MapStatus, now: Long, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    if (status == MapStatus.Ready) return
    Surface(
        modifier = modifier.statusBarsPadding().padding(12.dp),
        shape = RoundedCornerShape(20.dp),
        color = if (status == MapStatus.Error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 4.dp,
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            when (status) {
                MapStatus.Loading -> {
                    CircularProgressIndicator(Modifier.padding(vertical = 10.dp).padding(end = 12.dp).size(18.dp), strokeWidth = 2.dp)
                    Text(stringResource(Res.string.map_loading), Modifier.padding(end = 12.dp))
                }
                MapStatus.Error -> {
                    Text(stringResource(Res.string.map_error))
                    TextButton(onClick = onRetry) { Text(stringResource(Res.string.map_retry)) }
                }
                is MapStatus.Offline -> {
                    Text(stringResource(Res.string.map_offline, ((now - status.since) / 60).coerceAtLeast(1)))
                    TextButton(onClick = onRetry) { Text(stringResource(Res.string.map_retry)) }
                }
                MapStatus.Ready -> Unit
            }
        }
    }
}
