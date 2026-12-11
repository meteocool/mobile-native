package com.meteocool.app.alerts

import com.meteocool.shared.alerts.AlertFeed
import com.meteocool.shared.alerts.AlertHistory
import com.meteocool.shared.alerts.AlertMute
import com.meteocool.shared.alerts.ReceivedAlert
import com.meteocool.shared.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

/** The alert history, the seen mark and the mute, kept in [AppSettings]. */
class AlertRepository(private val settings: AppSettings) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Guards the history's read-modify-write: a background check, a test alert and "clear" may overlap. */
    private val history = Mutex()

    val alerts: StateFlow<List<ReceivedAlert>> = settings.observe(AlertKeys.HISTORY)
        .map { AlertHistory.decode(it) }
        .stateIn(scope, SharingStarted.Eagerly, AlertHistory.decode(settings[AlertKeys.HISTORY]))

    val seenUntil: StateFlow<Long> = settings.observe(AlertKeys.SEEN_UNTIL)

    /** The tab's badge. */
    val unseen: StateFlow<Int> = combine(alerts, seenUntil) { list, seen -> AlertFeed.unseenCount(list, seen) }
        .stateIn(scope, SharingStarted.Eagerly, 0)

    /** The running mute; turns null when it runs out, not only when the setting changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val mute: StateFlow<AlertMute?> = settings.observe(AlertKeys.MUTE)
        .transformLatest { stored ->
            while (true) {
                val active = AlertMute.active(stored, nowSeconds())
                emit(active)
                active ?: break
                delay((active.until - nowSeconds()).coerceAtLeast(0) * 1000 + 500)
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, AlertMute.active(settings[AlertKeys.MUTE], nowSeconds()))

    suspend fun record(alert: ReceivedAlert) = history.withLock {
        val merged = AlertHistory.merged(AlertHistory.decode(settings[AlertKeys.HISTORY]), listOf(alert), nowMillis())
        settings[AlertKeys.HISTORY] = AlertHistory.encode(merged)
    }

    fun markSeen() {
        settings[AlertKeys.SEEN_UNTIL] = AlertFeed.seenUntil(alerts.value, settings[AlertKeys.SEEN_UNTIL])
    }

    suspend fun clear() = history.withLock {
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
