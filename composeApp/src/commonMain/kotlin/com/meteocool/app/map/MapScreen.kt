package com.meteocool.app.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.core.location.rememberLocationPermissionRequest
import com.meteocool.app.core.share.rememberShare
import com.meteocool.app.map.layers.ArchivePicker
import com.meteocool.app.map.layers.Attribution
import com.meteocool.app.map.layers.LayersSheet
import com.meteocool.app.map.layers.MapButtons
import com.meteocool.app.map.layers.ProductChip
import com.meteocool.app.map.sheet.ForecastSheet
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.map_archive_unavailable
import com.meteocool.app.resources.map_error
import com.meteocool.app.resources.map_loading
import com.meteocool.app.resources.map_offline
import com.meteocool.app.resources.map_retry
import com.meteocool.app.ui.theme.LocalDarkTheme
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.share.MapLink
import io.ktor.client.HttpClient
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.interaction.MapInteractions
import org.maplibre.compose.layers.Anchor
import org.maplibre.compose.map.CameraConstraints
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.StyleLoadState
import org.maplibre.compose.map.createMapRuntime
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.Position

/** How many radar frames stay loaded as hidden layers. */
private const val LOADED_FRAMES = 4

@OptIn(FlowPreview::class)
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
    val baseMap by viewModel.settings.observe(MapSettings.BASE_MAP).collectAsState()
    val product by viewModel.timeline.product.collectAsState()
    var layersOpen by remember { mutableStateOf(false) }
    var archiveOpen by remember { mutableStateOf(false) }
    val share = rememberShare()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val unavailable = stringResource(Res.string.map_archive_unavailable)

    val shown by timeline.shown.collectAsState()
    val archive by timeline.archive.collectAsState()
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
    val style = remember(dark, language, baseMap) { BaseStyle.Json(MapStyle.json(dark, language, baseMap)) }

    val mapState = rememberMapState(
        runtime = runtime,
        baseStyle = style,
        initialCameraPosition = remember {
            val settings = viewModel.settings
            CameraPosition(
                center = Position(settings[MapSettings.CAMERA_LON], settings[MapSettings.CAMERA_LAT]),
                zoom = settings[MapSettings.CAMERA_ZOOM],
            )
        },
    ) {
        Anchor.Below(MapStyle.FIRST_LABEL) {
            RadarLayers(loaded, shown, palette)
        }
        if (motion) viewModel.motion?.let { MotionLayers(it) }
        if (storms) StormLayers(viewModel.storms)
        if (mesocyclones) MesocycloneLayer(viewModel.mesocyclones)
        if (lightning) viewModel.lightning?.let { LightningLayer(it, viewModel.now) }
        viewModel.stations?.let { StationLayer(it) }
        location?.let { LocationLayer(it) }
    }

    // Remember where the map rests; go to the reader once, on the first fix.
    LaunchedEffect(mapState) {
        snapshotFlow { mapState.isCameraMoving to mapState.cameraPosition }
            .filter { (moving, _) -> !moving }
            .debounce(1_000)
            .collect { (_, at) -> viewModel.saveCamera(at.center.latitude, at.center.longitude, at.zoom) }
    }
    var flown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(location != null) {
        val at = location ?: return@LaunchedEffect
        if (flown) return@LaunchedEffect
        // The map drops camera moves made before its style is ready.
        var tries = 0
        while (mapState.style.loadState !is StyleLoadState.Ready && tries++ < 40) delay(250)
        val zoom = maxOf(mapState.cameraPosition.zoom, 8.0)
        mapState.animateCamera(CameraPosition(center = Position(at.lon, at.lat), zoom = zoom).toCameraUpdate())
        flown = true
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
        Column(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp).fillMaxWidth(0.55f)) {
            ProductChip(product.id, onClick = { layersOpen = true })
            Attribution(Modifier.padding(top = 6.dp))
        }
        MapButtons(
            onLayers = { layersOpen = true },
            // While a past window shows, the sheet's pill leads back to live; the button returns there.
            onArchive = viewModel.archiveCoverage?.takeIf { archive == null }?.let { { archiveOpen = true } },
            onShare = {
                val at = mapState.cameraPosition
                share(viewModel.shareLink(MapLink.View(at.center.latitude, at.center.longitude, at.zoom), language))
            },
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp),
        )
        StatusBanner(viewModel.status, viewModel.now, viewModel::retry, Modifier.align(Alignment.TopCenter))
        ForecastSheet(
            onRequestPermission = requestPermission,
            onGoLive = viewModel::goLive,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        SnackbarHost(snackbar, Modifier.align(Alignment.Center))
        if (layersOpen) LayersSheet(viewModel.settings, viewModel::selectProduct, onDismiss = { layersOpen = false })
        val coverage = viewModel.archiveCoverage
        if (archiveOpen && coverage != null) {
            ArchivePicker(
                coverage = coverage,
                onPick = { picked ->
                    archiveOpen = false
                    if (!viewModel.openArchive(picked)) scope.launch { snackbar.showSnackbar(unavailable) }
                },
                onDismiss = { archiveOpen = false },
            )
        }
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
