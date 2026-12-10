package com.meteocool.shared.widget

import com.meteocool.shared.SharedServices
import com.meteocool.shared.alerts.AlertThresholds
import com.meteocool.shared.settings.GeneralSettings
import com.meteocool.shared.settings.SettingKey
import com.meteocool.shared.units.RainRate
import kotlin.time.Clock
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.Foundation.NSData
import platform.Foundation.NSLocale
import platform.Foundation.currentLocale
import platform.Foundation.languageCode
import platform.Foundation.dataWithBytes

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

    /**
     * The peak rain rate of [nowcast] in the units chosen in Settings, with the decimal separator of
     * the device's locale, or null when it stays dry.
     */
    fun peakRate(nowcast: WidgetNowcast): String? =
        RainRate.ofDbz(nowcast.peakDbz, settings[GeneralSettings.UNITS], NSLocale.currentLocale.languageCode)

    private val api = SharedServices.api()

    /**
     * The rain forecast for one place of a configurable widget, at the rain intensity set
     * for the app's alerts, or null when there is none; [completion] runs on a background thread.
     */
    fun loadForecast(lat: Double, lon: Double, range: WidgetRange, completion: (WidgetForecast?) -> Unit) {
        scope.launch {
            val threshold = AlertThresholds.clampIntensity(settings[APP_INTENSITY]).toDouble()
            completion(WidgetForecast.of(api.forecast(lat, lon, threshold), now(), range, 1))
        }
    }

    /** A widget's map as PNG data, or null; downloaded only next to a forecast that is there. */
    @OptIn(ExperimentalForeignApi::class)
    fun loadMap(lat: Double, lon: Double, zoom: Double, wide: Boolean, completion: (NSData?) -> Unit) {
        scope.launch {
            val bytes = api.mapPreview(lat, lon, zoom, wide, settings[GeneralSettings.RADAR_PALETTE])
            completion(bytes?.usePinned { NSData.dataWithBytes(it.addressOf(0), bytes.size.toULong()) })
        }
    }

    /** Made-up rain, for the widget gallery. */
    fun sampleForecast(range: WidgetRange): WidgetForecast = WidgetForecast.sample(now(), range)

    /** Each chart step's colour as ARGB in the app's radar palette; -1 where it is dry. */
    fun stepColours(steps: List<WidgetForecast.Step>): List<Long> {
        val palette = settings[GeneralSettings.RADAR_PALETTE]
        return steps.map { it.colour(palette)?.toLong()?.and(0xFFFFFFFFL) ?: -1L }
    }

    /** Each chart step's height, 0 to 1. */
    fun stepHeights(steps: List<WidgetForecast.Step>): List<Double> =
        steps.map { (((it.dbz ?: 0.0) - WidgetForecast.DRY_DBZ) / 50.0).coerceIn(0.0, 1.0) }

    private companion object {
        /** The app's alert intensity (composeApp's AlertKeys.INTENSITY), which the widgets use as their threshold. */
        val APP_INTENSITY = SettingKey.int("alerts.intensity", AlertThresholds.DEFAULT_INTENSITY)
    }
}
