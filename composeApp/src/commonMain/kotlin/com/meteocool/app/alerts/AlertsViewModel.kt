package com.meteocool.app.alerts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meteocool.app.core.location.LatLon
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.alerts_mute_no_forecast
import com.meteocool.app.resources.alerts_mute_no_location
import com.meteocool.app.resources.alerts_mute_no_rain
import com.meteocool.shared.alerts.AlertFeed
import com.meteocool.shared.alerts.AlertList
import com.meteocool.shared.alerts.AlertMute
import com.meteocool.shared.alerts.AlertThresholds
import com.meteocool.shared.alerts.CoverageCheck
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.settings.AppSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

class AlertsViewModel(
    private val settings: AppSettings,
    private val repository: AlertRepository,
    private val monitor: RainAlertMonitor,
    private val api: MeteocoolApi,
    val platform: AlertsPlatform,
    val location: LocationProvider,
) : ViewModel() {

    val enabled: StateFlow<Boolean> = settings.observe(AlertKeys.ENABLED)
    val intensity: StateFlow<Int> = settings.observe(AlertKeys.INTENSITY)
    val ahead: StateFlow<Int> = settings.observe(AlertKeys.AHEAD)
    val details: StateFlow<Boolean> = settings.observe(AlertKeys.DETAILS)
    val mute: StateFlow<AlertMute?> = repository.mute
    val unseen: StateFlow<Int> = repository.unseen
    val seenUntil: StateFlow<Long> = repository.seenUntil

    private val _heavyOnly = MutableStateFlow(false)
    val heavyOnly: StateFlow<Boolean> = _heavyOnly.asStateFlow()

    val list: StateFlow<AlertList> = combine(repository.alerts, _heavyOnly) { alerts, heavy ->
        AlertFeed.list(alerts, heavy, ::localDay)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AlertList(emptyList(), emptyList()))

    /** A message for the user after a mute that could not be set. */
    private val _message = MutableStateFlow<StringResource?>(null)
    val message: StateFlow<StringResource?> = _message.asStateFlow()

    /** Whether alerts are on and the last forecast for the place had no radar data. */
    val outsideCoverage: StateFlow<Boolean> = combine(enabled, settings.observe(AlertKeys.OUTSIDE)) { on, outside -> on && outside }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Whether to explain that location "all the time" was taken back; set on resume, once per downgrade. */
    private val _downgraded = MutableStateFlow(false)
    val downgraded: StateFlow<Boolean> = _downgraded.asStateFlow()

    /**
     * When alerts are on without background location and the place they check was
     * last updated over an hour ago: that time, for a hint on the alerts screen.
     */
    val stalePlace: StateFlow<Long?> = combine(
        enabled,
        platform.backgroundLocation,
        settings.observe(AlertKeys.LAST_AT),
        flow { while (true) { emit(Unit); delay(60_000) } },
    ) { on, background, lastAt, _ ->
        lastAt.takeIf { on && !background && it > 0 && AlertRepository.nowSeconds() - it > STALE_SECONDS }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        // WorkManager keeps its schedule, iOS needs a new request each launch; both are idempotent.
        platform.schedule(enabled.value)
        // A new foreground fix while alerts are on rechecks coverage, so the notice follows the user.
        viewModelScope.launch {
            combine(enabled, location.location) { on, place -> place?.takeIf { on } }.collectLatest { place ->
                if (place != null && CoverageCheck.due(true, place.lat, place.lon, coverageChecked)) refreshCoverage(place)
            }
        }
    }

    /** Where coverage was last looked up from this screen; a later fix close to it needs no new lookup. */
    private var coverageChecked: CoverageCheck.Checked? = null

    /** Looks again whether the place is inside radar coverage; on opening the alerts screen and on new fixes. */
    fun refreshCoverage(place: LatLon? = null) {
        if (!enabled.value) return
        viewModelScope.launch {
            val checked = if (place != null) monitor.refreshCoverage(place) else monitor.refreshCoverage()
            if (checked != null) coverageChecked = CoverageCheck.Checked(checked.lat, checked.lon)
        }
    }

    fun setEnabled(on: Boolean) {
        settings[AlertKeys.ENABLED] = on
        settings[AlertKeys.ALERTED_UNTIL] = 0L
        settings[AlertKeys.HELD_UNTIL] = 0L
        platform.schedule(on)
        if (on) viewModelScope.launch { monitor.check(background = false) }
    }

    fun setDetails(on: Boolean) {
        settings[AlertKeys.DETAILS] = on
    }

    /** The app came to the foreground: clear the alerts in the notification centre, and look for a location downgrade. */
    fun onResume() {
        platform.clearDelivered()
        viewModelScope.launch { if (monitor.locationDowngraded()) _downgraded.value = true }
    }

    fun dismissDowngraded() {
        _downgraded.value = false
    }

    fun setIntensity(dbz: Int) {
        settings[AlertKeys.INTENSITY] = AlertThresholds.clampIntensity(dbz)
    }

    fun setAhead(minutes: Int) {
        settings[AlertKeys.AHEAD] = AlertThresholds.clampAhead(minutes)
    }

    fun setHeavyOnly(heavy: Boolean) {
        _heavyOnly.value = heavy
    }

    fun markSeen() = repository.markSeen()

    fun clear() {
        viewModelScope.launch { repository.clear() }
    }

    fun muteFor(days: Int) = repository.setMute(AlertMute.timed(days, AlertRepository.nowSeconds()))

    fun unmute() = repository.setMute(null)

    fun muteUntilRainOver() {
        viewModelScope.launch {
            val place = monitor.place() ?: return@launch run { _message.value = Res.string.alerts_mute_no_location }
            val threshold = AlertThresholds.clampIntensity(settings[AlertKeys.INTENSITY]).toDouble()
            val forecast = api.forecast(place.lat, place.lon, threshold)
            val now = AlertRepository.nowSeconds()
            if (forecast == null || forecast.phase(now) == RainForecast.Phase.Unavailable) {
                _message.value = Res.string.alerts_mute_no_forecast
                return@launch
            }
            val mute = AlertMute.rain(forecast, now)
            if (mute == null) _message.value = Res.string.alerts_mute_no_rain else repository.setMute(mute)
        }
    }

    fun dismissMessage() {
        _message.value = null
    }

    fun sendTest() {
        viewModelScope.launch { monitor.sendTest() }
    }

    fun refreshPermissions() {
        platform.refreshPermissions()
        location.refreshPermission()
    }
}

private const val STALE_SECONDS = 60 * 60L
