package com.meteocool.app.alerts

import com.meteocool.shared.alerts.AlertFeed
import com.meteocool.shared.alerts.AlertHistory
import com.meteocool.shared.alerts.AlertMute
import com.meteocool.shared.alerts.ReceivedAlert
import com.meteocool.shared.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlin.time.Clock

/** The alert history, the seen mark and the mute, kept in [AppSettings]. */
class AlertRepository(private val settings: AppSettings) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val alerts: StateFlow<List<ReceivedAlert>> = settings.observe(AlertKeys.HISTORY)
        .map { AlertHistory.decode(it) }
        .stateIn(scope, SharingStarted.Eagerly, AlertHistory.decode(settings[AlertKeys.HISTORY]))

    val seenUntil: StateFlow<Long> = settings.observe(AlertKeys.SEEN_UNTIL)

    /** The tab's badge. */
    val unseen: StateFlow<Int> = combine(alerts, seenUntil) { list, seen -> AlertFeed.unseenCount(list, seen) }
        .stateIn(scope, SharingStarted.Eagerly, 0)

    val mute: StateFlow<AlertMute?> = settings.observe(AlertKeys.MUTE)
        .map { AlertMute.active(it, nowSeconds()) }
        .stateIn(scope, SharingStarted.Eagerly, AlertMute.active(settings[AlertKeys.MUTE], nowSeconds()))

    fun record(alert: ReceivedAlert) {
        val merged = AlertHistory.merged(AlertHistory.decode(settings[AlertKeys.HISTORY]), listOf(alert), nowMillis())
        settings[AlertKeys.HISTORY] = AlertHistory.encode(merged)
    }

    fun markSeen() {
        settings[AlertKeys.SEEN_UNTIL] = AlertFeed.seenUntil(alerts.value, settings[AlertKeys.SEEN_UNTIL])
    }

    fun clear() {
        settings[AlertKeys.HISTORY] = AlertHistory.encode(emptyList())
    }

    fun setMute(mute: AlertMute?) {
        settings[AlertKeys.MUTE] = AlertMute.encode(mute)
    }

    companion object {
        fun nowSeconds(): Long = Clock.System.now().epochSeconds
        fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()
    }
}
