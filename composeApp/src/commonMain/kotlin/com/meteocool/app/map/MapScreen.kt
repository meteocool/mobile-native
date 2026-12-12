package com.meteocool.app.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.meteocool.app.alerts.formatDateTime
import com.meteocool.app.core.location.LatLon
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.core.location.LocationSwitch
import com.meteocool.app.core.location.rememberLocationPermissionRequest
import com.meteocool.app.core.share.rememberShare
import com.meteocool.app.links.AppLinks
import com.meteocool.app.map.layers.ArchivePicker
import com.meteocool.app.map.layers.Attribution
import com.meteocool.app.map.layers.LayersSheet
import com.meteocool.app.map.layers.MapButtons
import com.meteocool.app.map.layers.ProductChip
import com.meteocool.app.map.layers.RadarChip
import com.meteocool.app.map.sheet.ForecastSheet
import com.meteocool.app.map.sheet.SheetSettings
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.alerts_muted_until
import com.meteocool.app.resources.alerts_unmute
import com.meteocool.app.resources.map_archive_unavailable
import com.meteocool.app.resources.map_error
import com.meteocool.app.resources.map_link_unavailable
import com.meteocool.app.resources.map_loading
import com.meteocool.app.resources.map_offline
import com.meteocool.app.resources.map_retry
import com.meteocool.app.ui.shell.SystemBack
import com.meteocool.app.ui.theme.LocalDarkTheme
import com.meteocool.shared.map.FeatureDetail
import com.meteocool.shared.map.Locate
import com.meteocool.shared.map.LocateState
import com.meteocool.shared.radar.ComposedFrame
import com.meteocool.shared.radar.FramePlan
import com.meteocool.shared.radar.FrameReadiness
import com.meteocool.shared.radar.PreviewPlan
import com.meteocool.shared.radar.RadarClock
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.RadarTrace
import com.meteocool.shared.radar.ZoomPolicy
import com.meteocool.shared.radar.tileZoomOf
import com.meteocool.shared.share.MapLink
import com.meteocool.shared.timeline.PreloadWindow
import com.meteocool.shared.timeline.TimelineState
import io.ktor.client.HttpClient
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.maplibre.compose.camera.CameraMoveReason
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.interaction.MapInteractions
import org.maplibre.compose.layers.Anchor
import org.maplibre.compose.map.CameraConstraints
import org.maplibre.compose.map.MapState
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.StyleLoadState
import org.maplibre.compose.map.createMapRuntime
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.Position

/** The layers a tap asks about, in this order. */
private val TAPPABLE = listOf("storm-cells", "station-arrows", "station-labels", "lightning-recent", "lightning")

/** Composed frames remembered per frame, palette and cap ([ComposedFrames]); a long session starts over past this. */
private const val MAX_COMPOSED_FRAMES = 256

/** The longest the drawn frame stays on show for a newly shown frame whose tiles don't come. */
private val SETTLE_LIMIT = 1500.milliseconds

/** How often a mounted frame is checked for being ready to be drawn ([FrameReadiness]). */
private val READY_POLL = 25.milliseconds

/** The longest playback waits for the following frame's tiles to be in the map, as core's playback gate (1500 ms). */
private val PLAYBACK_GATE = 1500.milliseconds

/** How long a frame stays put while paused before the frames around it are preloaded, so a scrub preloads none on the way. */
private val PRELOAD_DELAY = 300.milliseconds

/** Frames kept mounted before the tiles in view are counted, as before the texture budget. */
private const val UNMEASURED_MOUNTED = 4

/** The map's size in dp before it is laid out: a phone screen. */
private val DEFAULT_MAP_DP = 400.0 to 870.0

/** How long the needle rests before the frame on screen sharpens to its full depth ([ZoomPolicy]). */
private val SHARPEN_REST = 150.milliseconds

/** How long turning location on waits for a fix newer than the one the provider still holds. */
private val FRESH_FIX_WAIT = 10.seconds

/** How strongly the lightning map shows the radar beneath the strikes, as core's (0.3). */
private const val LIGHTNING_MAP_RADAR_OPACITY = 0.3

@OptIn(FlowPreview::class)
@Composable
fun MapScreen(
    modifier: Modifier = Modifier,
    /** Whether the map is the tab on show: polling and location run, and Back is the map's. */
    visible: Boolean = true,
    /** Grows each time the map tab is reselected: the map goes back to the reader's place. */
    recentre: Int = 0,
    /** The sheet's "Alert me here": alerts are turned on, and their settings shown. */
    onAlertMe: () -> Unit = {},
    viewModel: MapViewModel = koinViewModel(),
) {
    val dark = LocalDarkTheme.current
    val client = koinInject<HttpClient>()
    val timeline = viewModel.timeline

    val permission by viewModel.location.permission.collectAsState()
    val location by viewModel.location.location.collectAsState()
    val requestPermission = rememberLocationPermissionRequest(viewModel.location)
    val permitted = permission == LocationPermission.GRANTED
    // Entering the map asks for nothing: the locate button and the sheet ask on a tap.
    val entry = remember { Locate.enter(permitted) }
    var locate by rememberSaveable { mutableStateOf(entry.state) }
    val locationSwitch = koinInject<LocationSwitch>()
    LaunchedEffect(locate) { locationSwitch.set(locate != LocateState.OFF) }

    // Polling runs only while the map shows: its tab is open and the app is in front.
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val onScreen = visible && lifecycle.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(onScreen) { viewModel.setActive(onScreen) }
    // Location too, so the GPS rests with the map; coming back starts it again for a fresh fix.
    // With the locate button off the reader turned location off in the app: no updates run.
    val locating = onScreen && locate != LocateState.OFF
    DisposableEffect(viewModel.location, locating) {
        if (locating) viewModel.location.start()
        onDispose { if (locating) viewModel.location.stop() }
    }

    val storms by viewModel.settings.observe(MapSettings.STORMS).collectAsState()
    val mesocyclones by viewModel.settings.observe(MapSettings.MESOCYCLONES).collectAsState()
    val lightning by viewModel.settings.observe(MapSettings.LIGHTNING).collectAsState()
    val motion by viewModel.settings.observe(MapSettings.MOTION).collectAsState()
    val palette by viewModel.settings.observe(MapSettings.RADAR_PALETTE).collectAsState()
    val rotateEnabled by viewModel.settings.observe(MapSettings.ROTATE).collectAsState()
    val baseMap by viewModel.settings.observe(MapSettings.BASE_MAP).collectAsState()
    val zoomOnStart by viewModel.settings.observe(MapSettings.ZOOM_ON_START).collectAsState()
    val mapKind by viewModel.settings.observe(MapSettings.MAP_KIND).collectAsState()
    val alertsEnabled by viewModel.alertsEnabled.collectAsState()
    val mute by viewModel.mute.collectAsState()
    val frames by timeline.frames.collectAsState()
    var pendingLocate by remember { mutableStateOf(false) }
    // Location was just turned on: the camera goes to the first fix the provider reports after starting.
    var focusOnNextFix by remember { mutableStateOf(false) }
    // Entering the map does what Locate.enter says, once, not again after a rotation.
    var entered by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (entered) return@LaunchedEffect
        entered = true
        if (entry.requestPermission) {
            pendingLocate = true
            requestPermission()
        }
    }
    // A press into tracking zooms in once, on the tracking effect's first focus.
    var zoomOnTrack by remember { mutableStateOf(false) }
    // Whether the permission was granted already, so a rotation is not taken for a new grant.
    var wasPermitted by rememberSaveable { mutableStateOf(permitted) }
    var detail by remember { mutableStateOf<FeatureDetail?>(null) }
    val product by viewModel.timeline.product.collectAsState()
    var layersOpen by remember { mutableStateOf(false) }
    var archiveOpen by remember { mutableStateOf(false) }
    val share = rememberShare()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val unavailable = stringResource(Res.string.map_archive_unavailable)

    val shown by timeline.shown.collectAsState()
    val archive by timeline.archive.collectAsState()
    val selectedStep by timeline.selectedStep.collectAsState()
    val playing by timeline.playing.collectAsState()
    val scrubbing by timeline.scrubbing.collectAsState()
    // In the live timeline the networks are drawn to z8 at most (us z7), as core cuts them; DWD and an archive
    // keep every zoom they have.
    val cap = archive == null
    val loaded = remember { mutableStateListOf<RadarFrame>() }
    val resources = remember {
        RadarTrace.enabled = viewModel.settings[MapSettings.RADAR_TRACE]
        MapResources(client)
    }
    // A finger is dragging the needle: steps are drawn at once, with no wait for tiles and no fade ([DragMode]).
    val dragging = DragMode.active(scrubbing, playing)
    val currentDragging by rememberUpdatedState(dragging)
    // The frame drawn on top. A newly shown frame takes its place once the map has its tiles.
    var drawn by remember { mutableStateOf<RadarFrame?>(null) }
    // The frame drawn before, kept visible under the drawn one while that fades in.
    var held by remember { mutableStateOf<RadarFrame?>(null) }
    // The frame after the shown one, mounted ahead of its step too faintly to see, so the map loads its tiles.
    var next by remember { mutableStateOf<RadarFrame?>(null) }
    // A late network's copy of the frame at rest, its deep variant loading with it to take over.
    var deepAhead by remember { mutableStateOf<RadarFrame?>(null) }
    // While dragging: the frames around the needle, mounted ahead so the next step of the drag finds its tiles loaded.
    var around by remember { mutableStateOf<List<RadarFrame>>(emptyList()) }
    // Steps between frames, so one that starts over (a late network) does not cut the last crossfade short.
    val crossfade = remember { Crossfade(RADAR_FADE_MS.milliseconds) }
    val currentPalette by rememberUpdatedState(palette)
    val currentCap by rememberUpdatedState(cap)
    // A frame as one composed source. Every network is an input whether in view or not: leaving one out would change
    // the frame's signature, and with it the source, on a pan. Out of view it costs nothing: no tile asks for it.
    val composedFrames = remember {
        ComposedFrames(MAX_COMPOSED_FRAMES) { frame, palette, cap, maxZoom ->
            FramePlan.of(frame, palette, capNetworks = cap, maxZoom = maxZoom).also { resources.register(it) }
        }
    }
    // Every frame is drawn, played, scrubbed and preloaded at the playback cap, so a past and a forecast step cost
    // the same at every zoom; only the frame resting on screen gets its full depth ([deepOf], [Sharpener]).
    fun composedOf(frame: RadarFrame): ComposedFrame =
        composedFrames.of(frame, currentPalette, currentCap, ZoomPolicy.PLAYBACK_MAX_ZOOM)
    fun deepOf(frame: RadarFrame): ComposedFrame = composedFrames.of(frame, currentPalette, currentCap, ZoomPolicy.NO_CAP)
    // What readiness and preloading compare against: the places the map asked for these frames' tiles.
    fun likeOf(frames: List<RadarFrame>): List<String> = frames.map { composedOf(it).signature }
    // How many tiles a frame takes where the map draws now, for the textures of the frames mounted.
    var tilesInView by remember { mutableStateOf(0) }
    // Adds [frame]'s layers on top, or in place of an older copy of it ([mountFrame]), and drops the oldest frames
    // past what the texture budget holds for the tiles in view ([PreloadWindow.mounted]; the whole loop while playing,
    // [PreloadWindow.mountedWhilePlaying]; UNMEASURED_MOUNTED until the first preload has counted them,
    // DragMode.LOADED_FRAMES while dragging), never one that is drawn, shown or mounted ahead.
    fun mount(frame: RadarFrame) {
        val keep = listOfNotNull(drawn, held, timeline.shown.value, next, frame) + around
        val max = when {
            currentDragging -> DragMode.LOADED_FRAMES
            tilesInView == 0 -> UNMEASURED_MOUNTED
            timeline.playing.value -> PreloadWindow.mountedWhilePlaying(timeline.frames.value.frames.size, tilesInView)
            else -> PreloadWindow.mounted(PreloadWindow.TEXTURE_BUDGET, tilesInView)
        }
        mountFrame(loaded, frame, keep = { it in keep }, max, byContent = true)
    }
    // The drawn frame's deep variant while the timeline rests ([ZoomPolicy], [Sharpener]), waited
    // for until the map holds its tiles where it draws now.
    val sharpener = remember {
        Sharpener(
            scope,
            ready = { frame ->
                val deep = deepOf(frame)
                while (!FrameReadiness.ready(resources.progress(deep, listOf(deep.signature)))) delay(READY_POLL)
            },
            isDrawn = { it == drawn },
            isHeld = { it == held },
            fade = RADAR_FADE_MS.milliseconds,
            rest = SHARPEN_REST,
            trace = { RadarTrace.line(it) },
        )
    }
    // Each frame's preview image for the view, made by the preloader, and the map layer a drag shows them on.
    val previewStore = remember { PreviewStore() }
    val previewTarget = remember { MapPreviewTarget() }
    val previewLayer = remember { MapPreviewTarget.previewLayer(previewTarget) }
    // Until the map holds [frame]'s tiles at the places it draws now, in the view ([FrameReadiness]).
    suspend fun awaitReady(frame: RadarFrame) {
        while (true) {
            val likeIds = likeOf(listOfNotNull(drawn) + frame)
            val progress = resources.progress(composedOf(frame), likeIds, previewLayer.view())
            if (FrameReadiness.ready(progress)) return
            delay(READY_POLL)
        }
    }
    // A drag shows each frame it crosses as its image, and the sharp frame once the needle rests ([ScrubPreview]).
    val scrub = remember {
        ScrubPreview(
            imageOf = { frame -> previewLayer.view()?.let { previewStore.get(composedOf(frame).signature, it) } },
            show = previewLayer::show,
            hide = previewLayer::hide,
            sharpen = { frame ->
                mount(frame)
                withTimeoutOrNull(SETTLE_LIMIT) { awaitReady(frame) }
            },
            draw = { frame ->
                held = null
                drawn = frame
                deepAhead = null
            },
            trace = { line -> RadarTrace.line { line } },
        )
    }
    // Keyed on the whole frame: one that comes again with a late network is mounted and drawn in its old one's place.
    LaunchedEffect(shown) {
        val frame = shown ?: run {
            // Nothing to show (an archive loading, or empty): the last frame must not linger.
            drawn = null
            held = null
            next = null
            deepAhead = null
            scrub.uncover()
            return@LaunchedEffect
        }
        RadarTrace.line {
            "step-start tile=${frame.tileId} forecast=${frame.forecast} step=${frame.step} " +
                "nets=${frame.networkTileIds.size}"
        }
        val before = drawn
        // A copy with a late network is kept beside the old one (mountFrame's byContent), so that one is a step like
        // any other: it fades in over the old copy once its tiles are in, and the radar never blanks.
        val same = before == frame
        val drag = currentDragging
        // A drag onto another frame with a preview image shows the image and mounts nothing until the needle rests.
        if (drag && before != null && !same && scrub.step(frame)) return@LaunchedEffect
        // Any other step (play, a tapped step, a new list of frames) that cut a scrub's step short takes its image away
        // and draws at once: under the image is the frame drawn before the drag, so a crossfade from it would be stale.
        val cut = !drag && scrub.interrupt()
        mount(frame)
        if (before == null || same || drag || cut) {
            // No crossfade runs, so nothing is held: one that was cut short by this step (on to C, then back to B
            // before C was ready) would otherwise stay drawn under the frame. A run cut short while it waits keeps
            // what it holds until the next run decides, so a frame fading in is not left without the one under it.
            // A drag draws the frame as it is, tiles in or not, so the picture follows the finger.
            held = null
            drawn = frame
            deepAhead = null
            scrub.uncover()
            if (drag) {
                around = DragMode.window(frames.frames, frame.step)
                around.forEach(::mount)
            }
            RadarTrace.line {
                "step-held cached=${before == null || same} ms=0 tile=${frame.tileId} forecast=${frame.forecast}" +
                    (if (drag) " drag=true" else "") + (if (cut) " cut=true" else "")
            }
            return@LaunchedEffect
        }
        // A late network's copy of the frame sharpened at rest: it takes over sharp, so its deep variant is mounted
        // and waited for with it rather than sharpened again after a rest.
        val deepToo = !playing && lateCopyOf(before, frame) && sharpener.target == before
        deepAhead = frame.takeIf { deepToo }
        // Mounted (ahead, if it was not already), the frame loads while the drawn one stays. Once the map has its
        // tiles, it fades in over the drawn one, and only then does that one fade out: the radar never dims.
        val deepReady = withTimeoutOrNull(SETTLE_LIMIT) {
            awaitReady(frame)
            if (deepToo) sharpener.ready(frame)
            true
        } ?: false
        RadarTrace.line { "step-held cached=false ms=0 tile=${frame.tileId} forecast=${frame.forecast} deep=$deepToo" }
        crossfade.run(waitForLast = true) {
            held = before
            drawn = frame
            // A drag let go on a frame with no image left the last image up until this one is in.
            scrub.uncover()
            // Only while the frame at rest is still the one to sharpen: not once the timeline played or the map
            // zoomed out to the cap during the wait.
            if (deepToo) {
                sharpener.adopt(frame, from = before, deepReady)
                deepAhead = null
            }
        }
        held = null
    }
    // The needle let go (or play started): the frames around it are no longer mounted ahead, and the next step is gated again.
    LaunchedEffect(dragging) {
        if (!dragging) around = emptyList()
    }
    // A frame the reader picked: the step after it is mounted ahead, so stepping on draws it at once. The frames
    // around it are preloaded below ([FramePreloader]); playback mounts its following frame itself. Keyed on the frame,
    // not its step: a new forecast run at the same step changes the frame, and the step after it with it.
    LaunchedEffect(shown, playing, selectedStep == null) {
        val frame = shown ?: return@LaunchedEffect
        if (playing) return@LaunchedEffect
        if (selectedStep == null) {
            next = null
            return@LaunchedEffect
        }
        delay(PRELOAD_DELAY)
        resources.awaitSettled(frame.networkTileIds + frame.tileId)
        resources.awaitComposed()
        val steps = frames.frames
        next = steps.getOrNull(steps.indexOfFirst { it.step == frame.step } + 1)?.also { mount(it) }
    }
    DisposableEffect(timeline, resources) {
        // Playback mounts the following frame ahead and steps on once the map holds its tiles, or after
        // PLAYBACK_GATE. Its tiles come from the preloader's cache when it got there first ([FramePreloader]); a
        // tile the preloader started keeps loading when the gate gives up, so the map doesn't start it over.
        timeline.setLoader { frame ->
            next = frame
            mount(frame)
            val start = TimeSource.Monotonic.markNow()
            val ready = withTimeoutOrNull(PLAYBACK_GATE) {
                // Let the layer compose as ahead first, so readiness reads its new record, not the one from when
                // the frame was last shown.
                delay(READY_POLL)
                awaitReady(frame)
            } != null
            RadarTrace.line {
                val progress = resources.progress(composedOf(frame), likeOf(listOfNotNull(drawn) + frame), previewLayer.view())
                "play-gate ready=$ready ms=${start.elapsedNow().inWholeMilliseconds} tile=${frame.tileId} " +
                    "expected=${progress.expected.size} missing=${(progress.expected - progress.delivered).size} " +
                    "mounted=${loaded.size}"
            }
        }
        onDispose { timeline.setLoader(null) }
    }

    val runtime = remember { createMapRuntime { resourceProvider = resources } }
    DisposableEffect(runtime) {
        onDispose {
            runtime.close()
            resources.close()
        }
    }
    val language = Locale.current.language
    val style = remember(dark, language, baseMap) { BaseStyle.Json(MapStyle.json(dark, language, baseMap)) }
    // A new style (dark mode, language, base map) comes with the preview source blank, and a new palette makes the
    // image up a stale one: either way the radar must not stay hidden under it.
    LaunchedEffect(style, palette) { scrub.uncover() }

    // The frame being stepped to, from the selected step, which is set before [shown] follows it ([aheadFrames]).
    val selectedFrame = TimelineState.shownFrame(frames, selectedStep)
    val ahead = aheadFrames(next, shown, selectedFrame, around)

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
        // The lightning map shows live strikes over a faint radar; the archive has no strikes, so it shows the radar.
        val lightningMap = mapKind == MapKind.LIGHTNING && archive == null
        // Under the scrub preview's layer, which is under the labels ([MapStyle.PREVIEW_LAYER]).
        Anchor.Below(MapStyle.PREVIEW_LAYER) {
            val radarOpacity = if (lightningMap) LIGHTNING_MAP_RADAR_OPACITY else 0.9
            SideEffect { previewLayer.opacity = radarOpacity }
            val layers = composedLayers(loaded, drawn, held, ahead, sharpener.state, ::composedOf, ::deepOf, deepAhead, sharpener.releasing)
            // Hidden while a preview image covers it; no fade while one is up or handed over, so the swaps are at once.
            val previewing = scrub.state != ScrubPreview.State.IDLE
            ComposedRadarLayers(
                layers,
                resources,
                opacity = if (scrub.covering) 0.0 else radarOpacity,
                fadeMs = DragMode.fadeMs(dragging || previewing, RADAR_FADE_MS),
                // While playing, a tile that comes late is drawn at once: fading it in over its parent would make the
                // radar flicker tile by tile on top of each step's fade.
                tileFadeMs = DragMode.fadeMs(dragging || previewing || playing, RADAR_FADE_MS),
            )
        }
        if (motion && !lightningMap) viewModel.motion?.let { MotionLayers(it) }
        if (storms) StormLayers(viewModel.storms)
        if (mesocyclones) MesocycloneLayer(viewModel.mesocyclones)
        if (lightning || lightningMap) viewModel.lightning?.let { LightningLayer(it, viewModel.now) }
        if (lightningMap) viewModel.recentStrikes?.let { RecentStrikesLayer(it, viewModel.now) }
        viewModel.stations?.let { StationLayer(it) }
        if (locate != LocateState.OFF) location?.let { LocationLayer(it) }
    }

    // The first frame's masks where the map opens are worked out off the main thread at once,
    // while its tiles are still on their way.
    var warmed by remember { mutableStateOf(false) }
    LaunchedEffect(shown?.step) {
        val frame = shown ?: return@LaunchedEffect
        if (warmed) return@LaunchedEffect
        warmed = true
        val at = mapState.cameraPosition
        resources.warm(composedOf(frame), at.center.latitude, at.center.longitude, at.zoom)
    }
    // A new tile zoom (the camera zoom rounded, as MapLibre picks it): the tiles the map asks for are another set, so readiness counts from its next asks.
    LaunchedEffect(mapState, resources) {
        snapshotFlow { tileZoomOf(mapState.cameraPosition.zoom) }.drop(1).collect { tileZoom ->
            RadarTrace.line { "rezoom camera=${(mapState.cameraPosition.zoom * 100).roundToInt() / 100.0} tile=$tileZoom" }
            resources.rezoomed()
        }
    }
    // The frame resting on screen sharpens to its full depth once the needle has rested
    // SHARPEN_REST, where the map asks for tiles deeper than the playback cap ([ZoomPolicy.needsDeep]). Its deep
    // variant is mounted faintly, waited for through the same gate as a step, faded in over the playback variant, and
    // let go again when the timeline plays, steps on, or the map zooms out to the cap ([Sharpener]). A step still
    // loading leaves it as it is: the frame drawn now stays sharp until the next one takes its place.
    val sharpTarget by remember(mapState) {
        derivedStateOf {
            val frame = drawn
            when {
                playing || frame == null -> null
                !ZoomPolicy.needsDeep(deepOf(frame).maxZoom, mapState.cameraPosition.zoom) -> null
                else -> frame
            }
        }
    }
    val stepping by remember { derivedStateOf { shown != drawn } }
    // Where the map rests, as far as the preloaded tiles go: another cell, or tile zoom, is another set of tiles.
    val preloadView by remember(mapState) {
        derivedStateOf {
            val at = mapState.cameraPosition
            FramePreloader.view(at.center.latitude, at.center.longitude, at.zoom, ZoomPolicy.PLAYBACK_MAX_ZOOM)
        }
    }
    // The map's size in dp, for the previews' view ([PreviewPlan]); a phone screen until it is laid out.
    val density = LocalDensity.current
    var mapSizeDp by remember { mutableStateOf(DEFAULT_MAP_DP) }
    SideEffect {
        previewTarget.map = mapState
        previewLayer.view = {
            val at = mapState.cameraPosition
            val (width, height) = mapSizeDp
            PreviewPlan.View(at.center.longitude, at.center.latitude, at.zoom, width, height)
        }
    }
    val preloader = remember(resources) {
        FramePreloader(
            object : FramePreloader.Source {
                override fun places(frame: RadarFrame): List<String> {
                    val zoom = tileZoomOf(mapState.cameraPosition.zoom)
                    return resources.places(composedOf(frame), likeOf(loaded.toList()), zoom)
                }

                override fun previews(frames: List<RadarFrame>): List<List<String>> {
                    val at = mapState.cameraPosition
                    val (width, height) = mapSizeDp
                    val view = PreviewPlan.View(at.center.longitude, at.center.latitude, at.zoom, width, height)
                    val like = likeOf(loaded.toList())
                    val tileZoom = tileZoomOf(at.zoom)
                    return frames.map { resources.previews(composedOf(it), like, tileZoom, view) }
                }

                override suspend fun load(url: String): Long = resources.preload(url)

                override fun held(url: String): Long? = resources.held(url)

                override suspend fun prepare(frame: RadarFrame): Long {
                    val view = previewLayer.view() ?: return 0
                    val composed = composedOf(frame)
                    if (previewStore.has(composed.signature, view)) return 0
                    val image = withContext(Dispatchers.Default) { resources.previewImage(composed, view) } ?: return 0
                    if (image.lostColours > 0) {
                        RadarTrace.line { "preview-colours lost=${image.lostColours} tile=${frame.tileId}" }
                    }
                    previewStore.put(image)
                    return image.bytes
                }
            },
        )
    }
    // The frames around the one on screen are preloaded at the playback zoom where the map is ([FramePreloader]):
    // while playing, the loop after it; while paused, once it has stayed PRELOAD_DELAY and its own tiles are in, the
    // nearest ones. Then every frame's coarse tiles for the view, the previews. A new frame on screen, view, zoom,
    // palette or set of frames cancels what is not started yet and plans again, once the camera has come to rest.
    // While playing that is every step (keyed on the shown frame), which is cheap: the plan is a few hundred URLs,
    // and the tiles the store holds are skipped without a request.
    LaunchedEffect(playing, preloadView, frames.frames, palette, cap, shown?.step) {
        val frame = shown ?: return@LaunchedEffect
        snapshotFlow { mapState.isCameraMoving }.first { !it }
        if (!playing) {
            delay(PRELOAD_DELAY)
            resources.awaitSettled(frame.networkTileIds + frame.tileId)
            resources.awaitComposed()
        }
        val tileZoom = tileZoomOf(mapState.cameraPosition.zoom)
        // From the asks for every frame mounted, as one shown from the map's own cache asks for none; a frame that
        // finds none at all keeps the count from before, so it never drops the frames mounted to UNMEASURED_MOUNTED.
        val view = previewLayer.view()
        val counted = if (view == null) 0 else resources.tilesInView(composedOf(frame), likeOf(loaded.toList()), tileZoom, view)
        if (counted > 0) tilesInView = counted
        preloader.run(FramePreloader.Window(frames.frames, frame.step, playing, timeline.playFrom))
    }
    // Playback kept the whole loop mounted; once it stops, back down to what the paused budget holds.
    LaunchedEffect(playing) {
        if (!playing) timeline.shown.value?.takeIf { it in loaded }?.let { mount(it) }
    }
    LaunchedEffect(sharpTarget, stepping) {
        if (sharpTarget == null || !stepping) sharpener.update(sharpTarget)
    }
    // Remember where the map rests.
    LaunchedEffect(mapState) {
        snapshotFlow { mapState.isCameraMoving to mapState.cameraPosition }
            .filter { (moving, _) -> !moving }
            .debounce(1_000)
            .collect { (_, at) -> viewModel.saveCamera(at.center.latitude, at.center.longitude, at.zoom) }
    }
    suspend fun focus(zoomIn: Boolean, at: LatLon? = location) {
        at ?: return
        mapState.awaitStyle()
        val zoom = if (zoomIn) maxOf(mapState.cameraPosition.zoom, 10.0) else maxOf(mapState.cameraPosition.zoom, 8.0)
        mapState.animateCamera(CameraPosition(center = Position(at.lon, at.lat), zoom = zoom).toCameraUpdate())
    }
    // Go to the reader once, on the first fix, unless the setting says not to.
    var flown by rememberSaveable { mutableStateOf(false) }
    // A link placed the map: the first fix must not take it away again.
    var linked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(location != null) {
        if (location == null || flown) return@LaunchedEffect
        flown = true
        if (!zoomOnStart || locate == LocateState.OFF) return@LaunchedEffect
        // Both wait for the style; a link that arrived meanwhile wins.
        mapState.awaitStyle()
        if (!linked) focus(zoomIn = false)
    }
    // The permission came after a press of the locate button: finish what it asked for.
    LaunchedEffect(permitted) {
        val granted = permitted && !wasPermitted
        wasPermitted = permitted
        if (!permitted) return@LaunchedEffect
        // Granted from the button: show and focus. Granted at the first start: show, as Android does.
        val pressed = pendingLocate
        pendingLocate = false
        if (pressed || granted && locate == LocateState.OFF && !flown) locate = LocateState.ACTIVE
        if (pressed) focusOnNextFix = true
    }
    // The provider starts only once location is on, and keeps its last fix from before: that one may be
    // old or missing. Wait for a newer one; a fix that did not change is not reported again, so after a
    // while the one held is taken as current.
    LaunchedEffect(focusOnNextFix, locating) {
        if (!focusOnNextFix || !locating) return@LaunchedEffect
        val fixes = viewModel.location.location
        val held = fixes.value
        val fresh = if (held == null) {
            fixes.filterNotNull().first()
        } else {
            withTimeoutOrNull(FRESH_FIX_WAIT) { fixes.drop(1).filterNotNull().first() } ?: held
        }
        // Cleared only once the camera got there: clearing it first would cancel this effect mid-flight.
        focus(zoomIn = false, at = fresh)
        focusOnNextFix = false
    }
    LaunchedEffect(locate) { if (locate == LocateState.OFF) focusOnNextFix = false }
    // Tracking follows every fix; moving the map by hand stops following.
    LaunchedEffect(location, locate) {
        if (locate != LocateState.TRACKING) return@LaunchedEffect
        // Cleared only once the camera got there: a fix that cuts the zoom short zooms in again.
        focus(zoomIn = zoomOnTrack)
        zoomOnTrack = false
    }
    LaunchedEffect(mapState) {
        snapshotFlow { mapState.cameraMoveReason }
            .filter { it == CameraMoveReason.Gesture }
            .collect {
                locate = Locate.gesture(locate)
                // The reader moved the map while waiting for a fix: a late focus must not take it away.
                focusOnNextFix = false
            }
    }

    // A link or a tapped notification: its place first, then its product, overlays and moment.
    val links = koinInject<AppLinks>()
    val pending by links.pending.collectAsState()
    val linkUnavailable = stringResource(Res.string.map_link_unavailable)
    LaunchedEffect(pending) {
        val target = pending ?: return@LaunchedEffect
        val lat = target.lat
        val lon = target.lon
        if (lat != null && lon != null) {
            flown = true
            linked = true
            mapState.awaitStyle()
            val zoom = target.zoom ?: maxOf(mapState.cameraPosition.zoom, 8.0)
            mapState.animateCamera(CameraPosition(center = Position(lon, lat), zoom = zoom).toCameraUpdate())
        }
        // Consumed only once applied: a map torn down meanwhile (the activity recreated) leaves it for the next one.
        val opened = viewModel.openLink(target)
        links.consumed(target)
        if (!opened) snackbar.showSnackbar(linkUnavailable)
    }
    // Reselecting the map tab goes back to the reader, as a press of the locate button that only shows and focuses.
    // Without the permission it does nothing: only the locate button itself asks for it.
    LaunchedEffect(recentre) {
        if (recentre == 0 || !permitted) return@LaunchedEffect
        if (locate == LocateState.OFF) {
            locate = LocateState.ACTIVE
            focusOnNextFix = true
        } else {
            focus(zoomIn = false)
        }
    }

    // Back: an expanded sheet collapses, then a past window goes back to live, then the app closes.
    val sheetCollapsed by viewModel.settings.observe(SheetSettings.COLLAPSED).collectAsState()
    SystemBack(enabled = visible && (!sheetCollapsed || archive != null)) {
        if (!sheetCollapsed) viewModel.settings[SheetSettings.COLLAPSED] = true else viewModel.goLive()
    }

    Box(modifier.fillMaxSize()) {
        MaplibreMap(
            modifier = Modifier.fillMaxSize().onSizeChanged { size ->
                mapSizeDp = with(density) { size.width.toDp().value.toDouble() to size.height.toDp().value.toDouble() }
            },
            state = mapState,
            // 2.6: radar tiles start at z3, and a raster source rounds the zoom. Exactly 2.5 can clamp to 2.4999…, which
            // rounds to z2 and loses the radar.
            cameraConstraints = CameraConstraints { minZoom = 2.6; maxZoom = 14.0 },
            interactions = remember(rotateEnabled) {
                MapInteractions(MapInteractions.Standard) {
                    camera { rotate { enabled = rotateEnabled } }
                    callbacks {
                        click {
                            onUnhandled { event ->
                                scope.launch {
                                    // One layer at a time: a feature does not say which layer drew it.
                                    val hit = TAPPABLE.firstNotNullOfOrNull { layer ->
                                        mapState.queryRenderedFeatures(event.screenOffset, setOf(layer))
                                            .firstNotNullOfOrNull { f -> f.properties?.let { FeatureDetail.of(layer, it) } }
                                    }
                                    if (hit != null) detail = hit
                                }
                                ClickResult.Pass
                            }
                        }
                    }
                }
            },
        )
        Column(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp).fillMaxWidth(0.55f)) {
            RadarChip(
                RadarClock.chip(frames.newestObservation, shown?.step, viewModel.now),
                archive = archive != null,
                Modifier.padding(bottom = 6.dp),
            )
            ProductChip(product.id, onClick = { layersOpen = true })
            Attribution(Modifier.padding(top = 6.dp))
        }
        // While a past window shows, the sheet's pill leads back to live; the archive button returns there.
        val openArchive = viewModel.archiveCoverage?.takeIf { archive == null }?.let { { archiveOpen = true } }
        val shareMap = {
            val at = mapState.cameraPosition
            share(viewModel.shareLink(MapLink.View(at.center.latitude, at.center.longitude, at.zoom), language))
        }
        MapButtons(
            onLayers = { layersOpen = true },
            onArchive = openArchive,
            onShare = shareMap,
            locate = locate,
            onLocate = {
                val step = Locate.press(locate, permitted)
                if (step.requestPermission) {
                    pendingLocate = true
                    requestPermission()
                }
                // Into tracking, the tracking effect moves the camera: one animation per press.
                // Turned on from off, the provider is only starting: focus on its next fix.
                when {
                    step.state == LocateState.TRACKING -> zoomOnTrack = step.zoom
                    step.focus && locate == LocateState.OFF -> focusOnNextFix = true
                    step.focus -> scope.launch { focus(zoomIn = step.zoom) }
                }
                locate = step.state
            },
            muted = mute?.takeIf { it.isActive(MapViewModel.nowSeconds()) }.let { if (alertsEnabled) it != null else null },
            onMute = {
                val previous = mute
                if (previous != null && previous.isActive(MapViewModel.nowSeconds())) {
                    viewModel.unmute()
                } else {
                    viewModel.muteForADay()
                    val until = viewModel.mute.value?.until
                    scope.launch {
                        val text = until?.let { getString(Res.string.alerts_muted_until, formatDateTime(it)) } ?: return@launch
                        val result = snackbar.showSnackbar(text, actionLabel = getString(Res.string.alerts_unmute), withDismissAction = false)
                        if (result == SnackbarResult.ActionPerformed) viewModel.restoreMute(previous)
                    }
                }
            },
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp),
        )
        StatusBanner(viewModel.status, viewModel.now, viewModel::retry, Modifier.align(Alignment.TopCenter))
        ForecastSheet(
            onRequestPermission = requestPermission,
            onGoLive = viewModel::goLive,
            onShare = shareMap,
            onArchive = openArchive,
            onAlertMe = onAlertMe,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        SnackbarHost(snackbar, Modifier.align(Alignment.Center))
        detail?.let { FeatureSheet(it, viewModel.now, onDismiss = { detail = null }) }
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

/** The map drops camera moves made before its style is ready; waits up to ten seconds for it. */
private suspend fun MapState.awaitStyle() {
    var tries = 0
    while (style.loadState !is StyleLoadState.Ready && tries++ < 40) delay(250)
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
