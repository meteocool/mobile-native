package com.meteocool.shared.widget

import com.meteocool.shared.SharedServices
import com.meteocool.shared.settings.GeneralSettings
import com.meteocool.shared.units.RainRate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.time.Clock

/**
 * What the WidgetKit extension calls, in Swift-friendly shapes: callbacks
 * instead of suspend functions, plain numbers instead of pairs.
 */
class WidgetBridge {
    private val settings = SharedServices.appSettings()
    private val loader = SharedServices.nowcastLoader(settings = settings)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun now() = Clock.System.now().epochSeconds

    /** The last place the app saw, as [lat, lon], or null when it is unknown or too old. */
    fun lastFix(): List<Double>? = WidgetSettings.lastFix(settings, now())?.toList()

    fun saveFix(lat: Double, lon: Double) = WidgetSettings.save(settings, lat, lon, now())

    /** Fetches the nowcast for [lat], [lon] and calls [completion] with it, on a background thread. */
    fun load(lat: Double, lon: Double, completion: (WidgetNowcast) -> Unit) {
        scope.launch { completion(loader.load(lat, lon)) }
    }

    /** The cached nowcast for [lat], [lon], or null; no network, for the widget gallery. */
    fun cached(lat: Double, lon: Double): WidgetNowcast? = loader.cached(lat, lon, now())

    /** Made-up rain, for the widget gallery when there is nothing cached. */
    fun sample(): WidgetNowcast = WidgetNowcast.sample(now())

    /**
     * Each bar's colour as ARGB in the radar palette chosen in the app, which the
     * widget reads from the shared App Group store; -1 where the bar is dry.
     */
    fun barColours(nowcast: WidgetNowcast): List<Long> =
        nowcast.colours(settings[GeneralSettings.RADAR_PALETTE]).map { it?.toLong()?.and(0xFFFFFFFFL) ?: -1L }

    /** The peak rain rate of [nowcast] in the units chosen in Settings, or null when it stays dry. */
    fun peakRate(nowcast: WidgetNowcast): String? = RainRate.ofDbz(nowcast.peakDbz, settings[GeneralSettings.UNITS])
}
