package com.meteocool.app.alerts

import com.meteocool.app.core.location.LatLon
import com.meteocool.app.core.location.LocationProvider
import com.meteocool.app.core.location.LocationPermission
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.alerts_body_details
import com.meteocool.app.resources.alerts_body_now
import com.meteocool.app.resources.alerts_body_starts
import com.meteocool.app.resources.alerts_body_starts_until
import com.meteocool.app.resources.alerts_body_until
import com.meteocool.app.resources.alerts_downgraded_body
import com.meteocool.app.resources.alerts_downgraded_title
import com.meteocool.app.resources.alerts_intensity_drizzle
import com.meteocool.app.resources.alerts_intensity_heavy
import com.meteocool.app.resources.alerts_intensity_intense
import com.meteocool.app.resources.alerts_intensity_light
import com.meteocool.app.resources.alerts_intensity_rain
import com.meteocool.app.resources.alerts_notification_now
import com.meteocool.app.resources.alerts_notification_soon
import com.meteocool.shared.alerts.AlertMute
import com.meteocool.shared.alerts.AlertThresholds
import com.meteocool.shared.alerts.LocationDowngrade
import com.meteocool.shared.alerts.RainAlertDecision
import com.meteocool.shared.alerts.RainAlertRules
import com.meteocool.shared.alerts.ReceivedAlert
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.settings.AppSettings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

/** The intensity names, in the order of [AlertThresholds.INTENSITIES]. */
val INTENSITY_LABELS: List<StringResource> = listOf(
    Res.string.alerts_intensity_drizzle,
    Res.string.alerts_intensity_light,
    Res.string.alerts_intensity_rain,
    Res.string.alerts_intensity_intense,
    Res.string.alerts_intensity_heavy,
)

/**
 * The on-device rain alert: checks the nowcast for the user's place and posts a
 * local notification when rain at or above the threshold is due within the lead
 * time. Runs from the platform's background scheduler, and needs no credentials.
 */
class RainAlertMonitor(
    private val api: MeteocoolApi,
    private val settings: AppSettings,
    private val repository: AlertRepository,
    private val platform: AlertsPlatform,
    private val location: LocationProvider,
    private val push: PushProvider,
) {
    private val running = Mutex()

    enum class Outcome { DISABLED, NO_PLACE, NO_FORECAST, QUIET, ALERTED, HELD_BACK }

    /**
     * Checks the nowcast and alerts if rain is due. [background] runs also post a notice
     * when location "all the time" was taken back; in the app the screen shows it instead.
     */
    suspend fun check(background: Boolean = true): Outcome = running.withLock {
        // Without notifications the notice can't show; the warning then waits for the in-app dialog.
        if (background && downgradeCheck(canWarn = platform.canNotify())) {
            platform.notifyNotice(getString(Res.string.alerts_downgraded_title), getString(Res.string.alerts_downgraded_body, getString(platform.backgroundOptionName)))
        }
        // With push the backend alerts; checking here as well would alert twice.
        if (!settings[AlertKeys.ENABLED] || push.available) return Outcome.DISABLED
        val place = place() ?: return Outcome.NO_PLACE
        val intensity = AlertThresholds.clampIntensity(settings[AlertKeys.INTENSITY])
        val forecast = api.forecast(place.lat, place.lon, intensity.toDouble())
        val now = AlertRepository.nowSeconds()
        if (forecast != null) settings[AlertKeys.OUTSIDE] = forecast.outsideCoverage

        val stored = AlertMute.active(settings[AlertKeys.MUTE], now)
        val mute = if (stored != null && forecast != null) stored.following(forecast, now) else stored
        if (mute != stored) repository.setMute(mute)

        val ahead = AlertThresholds.clampAhead(settings[AlertKeys.AHEAD])
        when (val decision = RainAlertRules.decide(forecast, now, ahead, settings[AlertKeys.ALERTED_UNTIL].orNone())) {
            is RainAlertDecision.Quiet -> {
                settings[AlertKeys.ALERTED_UNTIL] = decision.alertedUntil ?: 0L
                if (decision.alertedUntil == null) settings[AlertKeys.HELD_UNTIL] = 0L
                if (forecast == null) Outcome.NO_FORECAST else Outcome.QUIET
            }
            is RainAlertDecision.Alert -> {
                val muted = mute?.isActive(now) == true
                val heldUntil = settings[AlertKeys.HELD_UNTIL].orNone()
                val delivery = RainAlertRules.delivery(decision, muted, platform.canNotify(), heldUntil)
                if (delivery == RainAlertRules.Delivery.SKIP) {
                    // Still blocked, same spell: follow it if the rain lasts longer, so it is not recorded twice.
                    settings[AlertKeys.HELD_UNTIL] = RainAlertRules.heldUntil(decision, heldUntil)
                    return Outcome.HELD_BACK
                }
                val alert = alertFor(decision, intensity, place, "rain-${decision.arrival}")
                    .copy(muted = delivery != RainAlertRules.Delivery.NOTIFY)
                repository.record(alert)
                when (delivery) {
                    RainAlertRules.Delivery.NOTIFY -> {
                        platform.notify(alert)
                        settings[AlertKeys.ALERTED_UNTIL] = decision.episodeEnd
                        Outcome.ALERTED
                    }
                    RainAlertRules.Delivery.HOLD_MUTED -> {
                        settings[AlertKeys.ALERTED_UNTIL] = decision.episodeEnd
                        Outcome.HELD_BACK
                    }
                    else -> {
                        // Blocked: the spell stays un-alerted, so it still alerts once notifications are back.
                        settings[AlertKeys.HELD_UNTIL] = RainAlertRules.heldUntil(decision, heldUntil)
                        Outcome.HELD_BACK
                    }
                }
            }
        }
    }

    /**
     * Looks again whether [place] is inside radar coverage, for the notice on the alerts
     * screen, without alerting. Also with push, where [check] does not run on the device.
     * Keeps the last answer when the forecast can't be fetched. Leaves the place the
     * alerts check ([place]) alone: this lookup is not a check. Returns whether it answered.
     */
    suspend fun refreshCoverage(place: LatLon): Boolean = running.withLock {
        if (!settings[AlertKeys.ENABLED]) return@withLock false
        val intensity = AlertThresholds.clampIntensity(settings[AlertKeys.INTENSITY])
        val forecast = api.forecast(place.lat, place.lon, intensity.toDouble()) ?: return@withLock false
        settings[AlertKeys.OUTSIDE] = forecast.outsideCoverage
        true
    }

    /** Whether the backend alerts by push, so [check] leaves the coverage notice alone. */
    val pushAvailable: Boolean get() = push.available

    /** Where a check would run now, as [place] has it, without recording it as the checked place. */
    fun currentPlace(): LatLon? = location.location.value ?: platform.lastKnownPlace() ?: storedPlace()

    /**
     * Whether location "all the time" was taken back since an earlier check while alerts are on.
     * True once per downgrade; see [LocationDowngrade]. For the in-app dialog, which can always show.
     */
    suspend fun locationDowngraded(): Boolean = running.withLock { downgradeCheck(canWarn = true) }

    /** [locationDowngraded] without the lock, for [check], which holds it already. */
    private fun downgradeCheck(canWarn: Boolean): Boolean {
        platform.refreshPermissions()
        location.refreshPermission()
        val always = platform.backgroundLocation.value
        // "All the time" is back: an earlier notice about losing it no longer applies.
        if (always) platform.cancelNotice()
        val result = LocationDowngrade.check(
            always = always,
            whileInUse = location.permission.value == LocationPermission.GRANTED,
            enabled = settings[AlertKeys.ENABLED],
            alwaysSeen = settings[AlertKeys.ALWAYS_SEEN],
            canWarn = canWarn,
        )
        settings[AlertKeys.ALWAYS_SEEN] = result.alwaysSeen
        return result.warn
    }

    private fun Long.orNone(): Long? = takeIf { it > 0 }

    /** Posts and records a sample alert, so the user sees what one looks like. Ignores the mute. */
    suspend fun sendTest() {
        val now = AlertRepository.nowSeconds()
        val sample = RainAlertDecision.Alert(10, now + 600, now + 2400, 42.0, episodeEnd = now + 2400)
        val alert = alertFor(sample, AlertThresholds.DEFAULT_INTENSITY, null, "test-$now").copy(test = true)
        repository.record(alert)
        platform.notify(alert)
    }

    /** Where to check: the live position, the system's last one, or where the last check ran. */
    fun place(): LatLon? {
        val fresh = location.location.value ?: platform.lastKnownPlace()
        if (fresh != null) {
            settings[AlertKeys.LAST_LAT] = fresh.lat
            settings[AlertKeys.LAST_LON] = fresh.lon
            settings[AlertKeys.LAST_AT] = AlertRepository.nowSeconds()
            return fresh
        }
        return storedPlace()
    }

    private fun storedPlace(): LatLon? {
        val lat = settings[AlertKeys.LAST_LAT]
        val lon = settings[AlertKeys.LAST_LON]
        return if (lat.isNaN() || lon.isNaN()) null else LatLon(lat, lon)
    }

    private suspend fun alertFor(decision: RainAlertDecision.Alert, intensity: Int, place: LatLon?, id: String): ReceivedAlert {
        val label = getString(INTENSITY_LABELS[levelOf(decision.peakDbz, intensity)])
        val title = if (decision.minutes == 0) {
            getString(Res.string.alerts_notification_now, label)
        } else {
            getString(Res.string.alerts_notification_soon, label, decision.minutes)
        }
        val end = decision.end
        val body = when {
            decision.minutes == 0 && end != null -> getString(Res.string.alerts_body_until, formatClock(end))
            decision.minutes == 0 -> getString(Res.string.alerts_body_now)
            end != null -> getString(Res.string.alerts_body_starts_until, formatClock(decision.arrival), formatClock(end))
            else -> getString(Res.string.alerts_body_starts, formatClock(decision.arrival))
        }.let { text ->
            val peak = decision.peakDbz?.takeIf { settings[AlertKeys.DETAILS] && it.isFinite() }
            if (peak == null) text else getString(Res.string.alerts_body_details, text, peak.roundToInt())
        }
        return ReceivedAlert(
            id = id,
            title = title,
            body = body,
            received = AlertRepository.nowMillis(),
            dbz = decision.peakDbz,
            latitude = place?.lat,
            longitude = place?.lon,
        )
    }

    private fun levelOf(peak: Double?, intensity: Int): Int {
        val byPeak = peak?.let { p -> AlertThresholds.INTENSITIES.indexOfLast { it <= p } } ?: -1
        return if (byPeak >= 0) byPeak else AlertThresholds.INTENSITIES.indexOf(intensity).coerceAtLeast(0)
    }
}
