package com.meteocool.app.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meteocool.app.alerts.AlertKeys
import com.meteocool.app.alerts.AlertRepository
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.shared.alerts.AlertMute
import com.meteocool.shared.api.LightningLayer
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.api.MotionLayer
import com.meteocool.shared.overlays.LightningStrikes
import com.meteocool.shared.overlays.OverlayGeoJson
import androidx.compose.runtime.snapshotFlow
import com.meteocool.shared.radar.RadarArchive
import com.meteocool.shared.radar.RadarFrames
import com.meteocool.shared.radar.RadarProducts
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.share.LinkTime
import com.meteocool.shared.share.MapLink
import com.meteocool.shared.share.MapTarget
import com.meteocool.shared.stations.StationParameter
import com.meteocool.shared.timeline.RadarProduct
import com.meteocool.shared.timeline.TimelineState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Whether the radar timeline is fresh, coming, or stale. */
sealed interface MapStatus {
    data object Loading : MapStatus

    data object Ready : MapStatus

    /** The first radar request failed: nothing to show yet. */
    data object Error : MapStatus

    /** The latest radar request failed; the map shows what it had at [since] (unix seconds). */
    data class Offline(val since: Long) : MapStatus
}

/**
 * What the map draws, kept fresh at the backend's polling rates while the app is
 * open. Radar frames go into the shared [TimelineState]; a failed request keeps
 * the last good value.
 */
class MapViewModel(
    private val api: MeteocoolApi,
    val timeline: TimelineState,
    val location: LocationProvider,
    val settings: AppSettings,
    private val alerts: AlertRepository,
) : ViewModel() {
    var status by mutableStateOf<MapStatus>(MapStatus.Loading)
        private set
    var lightning by mutableStateOf<LightningLayer?>(null)
        private set

    /** The strikes since the lightning tile set, as GeoJSON, while the lightning map shows; null otherwise. */
    var recentStrikes by mutableStateOf<String?>(null)
        private set
    var motion by mutableStateOf<MotionLayer?>(null)
        private set
    var storms by mutableStateOf(OverlayGeoJson.EMPTY)
        private set
    var mesocyclones by mutableStateOf(OverlayGeoJson.EMPTY)
        private set

    /** Wall clock in seconds, ticking every 30 s, for ages. */
    var now by mutableStateOf(nowSeconds())
        private set

    /** The stations layer's GeoJSON, or null while it is off or not loaded. */
    var stations by mutableStateOf<String?>(null)
        private set

    /** What the radar archive keeps, once known; null hides the way into it. */
    var archiveCoverage by mutableStateOf<RadarArchive.Coverage?>(null)
        private set

    /** Whether alerts are on, so the map offers to mute them. */
    val alertsEnabled: StateFlow<Boolean> = settings.observe(AlertKeys.ENABLED)

    /** The running alert mute, shared with the Alerts tab. */
    val mute: StateFlow<AlertMute?> = alerts.mute

    private var lastRadarAt: Long? = null
    private val retries = MutableStateFlow(0)

    /** Whether the map is on screen: the map tab shows and the app is in the foreground. Polling runs only then. */
    private val active = MutableStateFlow(false)

    init {
        timeline.selectProduct(RadarProduct(RadarProducts.of(settings[MapSettings.PRODUCT]).id))
        viewModelScope.run {
            launch {
                settings.observe(MapSettings.PRODUCT).collect { timeline.selectProduct(RadarProduct(RadarProducts.of(it).id)) }
            }
            launch {
                combine(timeline.product, timeline.archive, retries, active) { product, window, _, on -> Triple(product, window, on) }
                    .collectLatest { (product, window, on) ->
                        if (!on) return@collectLatest
                        // A past window does not change: load it until it comes, then stop.
                        while (true) {
                            val ok = refreshRadar(product.id, window)
                            if (window != null && ok) break
                            // Live radar every 30 s, as on Android; a failure is tried again sooner, so the map recovers by itself.
                            delay(if (ok) RADAR_PERIOD else RETRY_PERIOD)
                        }
                    }
            }
            launch {
                combine(settings.observe(MapSettings.STATIONS), settings.observe(MapSettings.STATION_PARAMETER), active) { on, id, visible ->
                    if (on && visible) StationParameter.of(id) else null
                }.collectLatest { parameter ->
                    if (!settings[MapSettings.STATIONS]) stations = null
                    while (parameter != null) {
                        api.stations(parameter, decimalComma())?.let { stations = it }
                        delay(10.minutes)
                    }
                }
            }
            launch {
                // The tiles lag a few minutes behind; fill the gap, as core's lightning map does from its socket.
                combine(settings.observe(MapSettings.MAP_KIND), timeline.archive, active) { kind, window, on ->
                    kind == MapKind.LIGHTNING && window == null && on
                }.collectLatest { on ->
                    if (!on) recentStrikes = null
                    while (on) {
                        val baseline = LightningStrikes.baseline(lightning?.mostRecentStrike, nowSeconds())
                        api.strikesSince(baseline)?.let { recentStrikes = it }
                        delay(STRIKES_PERIOD)
                    }
                }
            }
            launch { archiveCoverage = api.archiveCoverage() }
            every(1.minutes) { api.lightning()?.let { lightning = it } }
            // The whole world: the feed has cells over North America (MRMS) as well as Europe.
            every(3.minutes) { api.storms(WORLD, nowSeconds())?.let { storms = it } }
            every(3.minutes) { api.mesocyclones()?.let { mesocyclones = it } }
            every(5.minutes) { api.motion()?.let { motion = it } }
            every(30.seconds) { now = nowSeconds() }
        }
    }

    /**
     * The map came on screen or left it. Polling stops while it is hidden and
     * catches up at once when it shows again.
     */
    fun setActive(visible: Boolean) {
        if (visible) now = nowSeconds()
        active.value = visible
    }

    /** Mutes alerts for a day, as Android's map button does. */
    fun muteForADay() = alerts.setMute(AlertMute.timed(1, nowSeconds()))

    /** Ends the running mute; [previous] is put back by [restoreMute] for an undo. */
    fun unmute() = alerts.setMute(null)

    fun restoreMute(previous: AlertMute?) = alerts.setMute(previous)

    /** Tries the radar again now, from the error or offline banner. */
    fun retry() {
        if (status == MapStatus.Error) status = MapStatus.Loading
        retries.value++
    }

    /** Shows the radar product [id] from now on, and remembers it. */
    fun selectProduct(id: String) {
        settings[MapSettings.PRODUCT] = RadarProducts.of(id).id
    }

    /** Opens the archive around [picked] (unix seconds); false when the archive is unknown or too short. */
    fun openArchive(picked: Long): Boolean {
        val coverage = archiveCoverage ?: return false
        val window = RadarArchive.window(picked, coverage) ?: return false
        status = MapStatus.Loading
        timeline.openArchive(window)
        return true
    }

    /** Leaves the archive for the live radar. */
    fun goLive() {
        if (timeline.archive.value == null) return
        status = MapStatus.Loading
        timeline.closeArchive()
    }

    /**
     * Shows what a link asks for: its product, overlays and moment (the camera is the
     * screen's). Waits briefly for the live frames and the archive's coverage to place
     * the moment; false when neither has it any more.
     */
    suspend fun openLink(target: MapTarget): Boolean {
        target.product?.let { id -> RadarProducts.of(id).takeIf { it.id == id || it != RadarProducts.DEFAULT }?.let { selectProduct(it.id) } }
        target.overlays.forEach { (overlay, on) ->
            when (overlay) {
                MapLink.Overlay.CELLS -> settings[MapSettings.STORMS] = on
                MapLink.Overlay.LIGHTNING -> settings[MapSettings.LIGHTNING] = on
                MapLink.Overlay.MESOCYCLONES -> settings[MapSettings.MESOCYCLONES] = on
                MapLink.Overlay.STATIONS -> settings[MapSettings.STATIONS] = on
            }
        }
        target.stationParameter?.let { settings[MapSettings.STATION_PARAMETER] = StationParameter.of(it).id }
        if (target.time == null && target.to == null) return true
        // The moment is placed against the live timeline, so leave a past window first.
        goLive()
        val live = withTimeoutOrNull(LINK_WAIT) { timeline.frames.first { it.frames.isNotEmpty() } } ?: RadarFrames.EMPTY
        val coverage = archiveCoverage ?: withTimeoutOrNull(LINK_WAIT) { snapshotFlow { archiveCoverage }.filterNotNull().first() }
        return when (val at = LinkTime.resolve(target, live, coverage)) {
            null -> true
            is LinkTime.Live -> { timeline.select(at.step); true }
            is LinkTime.Archive -> {
                status = MapStatus.Loading
                timeline.openArchive(at.window)
                true
            }
            LinkTime.Unavailable -> false
        }
    }

    /** Remembers where the map looks, for the next start without a location. */
    fun saveCamera(lat: Double, lon: Double, zoom: Double) {
        settings[MapSettings.CAMERA_LAT] = lat
        settings[MapSettings.CAMERA_LON] = lon
        settings[MapSettings.CAMERA_ZOOM] = zoom
    }

    /** A link to what the map shows at [view], in the web app's format. */
    fun shareLink(view: MapLink.View, language: String): String = MapLink.url(
        view = view,
        product = timeline.product.value.id,
        overlays = mapOf(
            MapLink.Overlay.CELLS to settings[MapSettings.STORMS],
            MapLink.Overlay.LIGHTNING to settings[MapSettings.LIGHTNING],
            MapLink.Overlay.MESOCYCLONES to settings[MapSettings.MESOCYCLONES],
            MapLink.Overlay.STATIONS to settings[MapSettings.STATIONS],
        ),
        stationParameter = settings[MapSettings.STATION_PARAMETER],
        window = timeline.archive.value,
        time = timeline.selectedStep.value,
        nowSeconds = nowSeconds(),
        language = language,
    )

    /** Loads [product]'s frames, live or for a past [window]; whether that worked. */
    private suspend fun refreshRadar(product: String, window: RadarArchive.Window?): Boolean {
        val frames = api.radarFrames(product, window)
        if (frames != null) {
            timeline.setFrames(frames)
            if (window == null) lastRadarAt = nowSeconds()
            status = MapStatus.Ready
        } else {
            // "Updated n min ago" is about the live radar. When a past window fails to load, show an error.
            val since = lastRadarAt.takeIf { window == null }
            status = since?.let { MapStatus.Offline(it) } ?: MapStatus.Error
        }
        return frames != null
    }

    /** Whether the reader's language writes 1,5 rather than 1.5. */
    private fun decimalComma(): Boolean = androidx.compose.ui.text.intl.Locale.current.language in COMMA_LANGUAGES

    /** Runs [block] every [period] while the map is on screen, and at once when it comes back after a pause. */
    private fun CoroutineScope.every(period: Duration, block: suspend () -> Unit) = launch {
        var last: Long? = null
        active.collectLatest { on ->
            if (!on) return@collectLatest
            last?.let { delay((it + period.inWholeMilliseconds - nowMillis()).coerceAtLeast(0)) }
            while (true) {
                block()
                last = nowMillis()
                delay(period)
            }
        }
    }

    companion object {
        /** West, south, east, north: the area storms are asked for, everything the feed has. */
        val WORLD = doubleArrayOf(-180.0, -90.0, 180.0, 90.0)

        /** How often the live radar is asked for, as on Android. */
        val RADAR_PERIOD = 30.seconds

        /** How often the strikes since the lightning tiles are asked for. */
        val STRIKES_PERIOD = 30.seconds

        /** How soon a failed radar request is tried again. */
        val RETRY_PERIOD = 15.seconds

        fun nowSeconds() = Clock.System.now().epochSeconds

        private fun nowMillis() = Clock.System.now().toEpochMilliseconds()

        /** How long a link waits for the radar to place its moment. */
        private val LINK_WAIT = 10.seconds

        private val COMMA_LANGUAGES = setOf(
            "de", "fr", "it", "es", "pt", "nl", "pl", "cs", "sk", "da", "sv", "nb", "no", "fi", "ru", "uk", "tr", "hu", "ro",
        )
    }
}
