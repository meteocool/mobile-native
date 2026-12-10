package com.meteocool.app.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.shared.api.LightningLayer
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.api.MotionLayer
import com.meteocool.shared.overlays.OverlayGeoJson
import com.meteocool.shared.radar.RadarArchive
import com.meteocool.shared.radar.RadarProducts
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.share.MapLink
import com.meteocool.shared.stations.StationParameter
import com.meteocool.shared.timeline.RadarProduct
import com.meteocool.shared.timeline.TimelineState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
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
) : ViewModel() {
    var status by mutableStateOf<MapStatus>(MapStatus.Loading)
        private set
    var lightning by mutableStateOf<LightningLayer?>(null)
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

    private var lastRadarAt: Long? = null
    private val retries = MutableStateFlow(0)

    init {
        timeline.selectProduct(RadarProduct(RadarProducts.of(settings[MapSettings.PRODUCT]).id))
        viewModelScope.run {
            launch {
                settings.observe(MapSettings.PRODUCT).collect { timeline.selectProduct(RadarProduct(RadarProducts.of(it).id)) }
            }
            launch {
                combine(timeline.product, timeline.archive, retries) { product, window, _ -> product to window }
                    .collectLatest { (product, window) ->
                        // A past window does not change: load it until it comes, then stop.
                        while (true) {
                            val ok = refreshRadar(product.id, window)
                            if (window != null && ok) break
                            delay(if (window != null && !ok) 30.seconds else 2.minutes)
                        }
                    }
            }
            launch {
                combine(settings.observe(MapSettings.STATIONS), settings.observe(MapSettings.STATION_PARAMETER)) { on, id ->
                    if (on) StationParameter.of(id) else null
                }.collectLatest { parameter ->
                    stations = null
                    while (parameter != null) {
                        api.stations(parameter, decimalComma())?.let { stations = it }
                        delay(10.minutes)
                    }
                }
            }
            launch { archiveCoverage = api.archiveCoverage() }
            every(1.minutes) { api.lightning()?.let { lightning = it } }
            every(3.minutes) { api.storms(EUROPE, nowSeconds())?.let { storms = it } }
            every(3.minutes) { api.mesocyclones()?.let { mesocyclones = it } }
            every(5.minutes) { api.motion()?.let { motion = it } }
            every(30.seconds) { now = nowSeconds() }
        }
    }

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

    private fun CoroutineScope.every(period: Duration, block: suspend () -> Unit) = launch {
        while (true) {
            block()
            delay(period)
        }
    }

    companion object {
        /** West, south, east, north: the area storms are asked for. */
        val EUROPE = doubleArrayOf(-25.0, 30.0, 45.0, 72.0)

        fun nowSeconds() = Clock.System.now().epochSeconds

        private val COMMA_LANGUAGES = setOf(
            "de", "fr", "it", "es", "pt", "nl", "pl", "cs", "sk", "da", "sv", "nb", "no", "fi", "ru", "uk", "tr", "hu", "ro",
        )
    }
}
