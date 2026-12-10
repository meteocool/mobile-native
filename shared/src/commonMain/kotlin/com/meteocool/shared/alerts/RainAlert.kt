package com.meteocool.shared.alerts

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.math.abs

/** One alert the app received or raised, as the Alerts tab lists it. */
@Serializable
data class ReceivedAlert(
    /** Unique per alert: a push message id, or the monitor's own id. */
    val id: String,
    val title: String,
    val body: String,
    /** Epoch milliseconds. */
    val received: Long,
    /** Not delivered: held back while alerts were muted or notifications were blocked. Recorded, never notified. */
    val muted: Boolean = false,
    /** The peak reflectivity the alert was raised for, when known. */
    val dbz: Double? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Sent from the alert settings to show what an alert looks like. */
    val test: Boolean = false,
)

/** How strong the rain of an alert is, for its icon and the "heavy only" filter. As the Android app. */
enum class AlertIntensity {
    LIGHT, MODERATE, HEAVY, UNKNOWN;

    companion object {
        fun of(dbz: Double?): AlertIntensity = when {
            dbz == null || !dbz.isFinite() -> UNKNOWN
            dbz >= 40.0 -> HEAVY
            dbz >= 30.0 -> MODERATE
            else -> LIGHT
        }
    }
}

/** The bounded alert history: 14 days, at most 200 alerts, newest first. */
object AlertHistory {
    const val KEPT_MILLIS = 14L * 24 * 60 * 60 * 1000
    const val MAX = 200

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(ReceivedAlert.serializer())

    /**
     * [existing] plus what is new in [new]. An alert counts as known when its id is, or when
     * one with the same text came in within two minutes of it (the same alert delivered twice).
     */
    fun merged(existing: List<ReceivedAlert>, new: List<ReceivedAlert>, now: Long): List<ReceivedAlert> {
        val result = existing.toMutableList()
        new.forEach { alert ->
            val known = result.any {
                it.id == alert.id ||
                    (abs(it.received - alert.received) < 120_000 && it.title == alert.title && it.body == alert.body)
            }
            if (!known) result.add(alert)
        }
        return result.filter { now - it.received in 0 until KEPT_MILLIS }.sortedByDescending { it.received }.take(MAX)
    }

    fun decode(text: String): List<ReceivedAlert> = try {
        if (text.isBlank()) emptyList() else json.decodeFromString(serializer, text)
    } catch (e: IllegalArgumentException) {
        emptyList()
    }

    fun encode(alerts: List<ReceivedAlert>): String = json.encodeToString(serializer, alerts)
}

/** The alerts of one day, newest first; [day] is whatever day key the caller groups by. */
data class AlertDay(val day: Long, val alerts: List<ReceivedAlert>)

/** What the Alerts tab lists: delivered alerts by day, and apart from them the ones held back while muted. */
data class AlertList(val days: List<AlertDay>, val heldBack: List<ReceivedAlert>) {
    val isEmpty: Boolean get() = days.isEmpty() && heldBack.isEmpty()
}

/** The Alerts tab's logic: badge, seen mark, grouping. */
object AlertFeed {

    /** Delivered alerts received after [seenUntil]: the tab's badge. Held-back ones never notified, so they don't count. */
    fun unseenCount(alerts: List<ReceivedAlert>, seenUntil: Long): Int = alerts.count { isUnseen(it, seenUntil) }

    fun isUnseen(alert: ReceivedAlert, seenUntil: Long): Boolean = !alert.muted && alert.received > seenUntil

    /** The seen mark once the tab has shown [alerts]. */
    fun seenUntil(alerts: List<ReceivedAlert>, previous: Long): Long =
        maxOf(previous, alerts.maxOfOrNull { it.received } ?: previous)

    /** [alerts] grouped by [dayOf] (a local calendar day per epoch millisecond), newest first. */
    fun list(alerts: List<ReceivedAlert>, heavyOnly: Boolean, dayOf: (Long) -> Long): AlertList {
        val shown = alerts
            .filter { !heavyOnly || AlertIntensity.of(it.dbz) == AlertIntensity.HEAVY }
            .sortedByDescending { it.received }
        val days = shown.filterNot { it.muted }
            .groupBy { dayOf(it.received) }
            .map { (day, list) -> AlertDay(day, list) }
        return AlertList(days, shown.filter { it.muted })
    }
}
