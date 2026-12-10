package com.meteocool.app.links

import com.meteocool.app.alerts.AlertRepository
import com.meteocool.shared.alerts.ReceivedAlert
import com.meteocool.shared.share.AlertLink
import com.meteocool.shared.share.MapLink
import com.meteocool.shared.share.MapTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module

/**
 * The one way into the app from outside: a `meteocool://map?…` or shared
 * `https://app.meteocool.com/?…` link, a tapped notification, a tapped alert row.
 * The platform hands the link over here; the shell brings the map to the front and
 * the map applies [pending], then reports it [consumed].
 *
 * A link that arrives while onboarding shows stays pending until the map is there.
 */
class AppLinks(private val alerts: AlertRepository) {
    private val _pending = MutableStateFlow<MapTarget?>(null)
    val pending: StateFlow<MapTarget?> = _pending.asStateFlow()

    /** Opens [url] on the map; false for a link that is not the map's. */
    fun open(url: String): Boolean {
        val target = MapLink.parse(url) ?: return false
        _pending.value = target
        return true
    }

    /**
     * A tapped alert notification: the alert is seen, and the map shows the radar at its
     * place and time ([AlertLink]), or just comes to the front when it has neither.
     */
    fun openFromNotification(tap: AlertTap, nowMillis: Long = Clock.System.now().toEpochMilliseconds()) {
        alerts.markSeen()
        _pending.value = tap.link(nowMillis)?.let(MapLink::parse) ?: MapTarget.EMPTY
    }

    /** The map has applied [target]; a newer link that came in meanwhile stays pending. */
    fun consumed(target: MapTarget) {
        _pending.compareAndSet(target, null)
    }

    /**
     * What an alert notification carries to the app when tapped (Android intent extras,
     * iOS userInfo). The keys are the alerts' own notification payload.
     */
    data class AlertTap(val received: Long?, val latitude: Double?, val longitude: Double?) {
        fun link(nowMillis: Long): String? {
            val at = received ?: return null
            return AlertLink.url(ReceivedAlert(id = "", title = "", body = "", received = at, latitude = latitude, longitude = longitude), nowMillis)
        }

        companion object {
            const val ID = "meteocool.alert.id"
            const val LATITUDE = "meteocool.alert.latitude"
            const val LONGITUDE = "meteocool.alert.longitude"

            /** Epoch millis when the alert was raised. */
            const val RECEIVED = "meteocool.alert.received"
        }
    }
}

val linksModule = module {
    singleOf(::AppLinks)
}
