package com.meteocool.shared.forecast

import com.meteocool.shared.asObjectOrNull
import com.meteocool.shared.double
import com.meteocool.shared.parseJsonOrNull
import com.meteocool.shared.string
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.min

/**
 * The radar timeseries for one place: reflectivity per frame, observations
 * first, then the nowcast. Missing radar never means dry.
 */
@Serializable
data class RainForecast(
    val start: Long,
    val interval: Int,
    val dbz: List<Double?>,
    val observed: Int,
    val threshold: Double,
) {
    sealed interface Phase {
        data class Raining(val end: Long?) : Phase
        data class Approaching(val arrival: Long, val end: Long?) : Phase
        data object Dry : Phase
        data object Unavailable : Phase
    }

    fun at(index: Int): Long = start + index.toLong() * interval

    /**
     * Whether the series can say anything about [nowSeconds]: its newest observation is at most
     * [maxAgeSeconds] old (by default 15 minutes, or three steps) and the forecast still reaches past now.
     */
    fun fresh(nowSeconds: Long, maxAgeSeconds: Long = defaultMaxAge()): Boolean =
        interval in 1..1800 && observed in 1 until dbz.size &&
            nowSeconds - at(observed - 1) in -60..maxAgeSeconds &&
            at(dbz.lastIndex) > nowSeconds

    private fun defaultMaxAge(): Long = maxOf(900L, interval * 3L)

    /** The phase at [nowSeconds]; [maxAgeSeconds] as for [fresh], raised only for a cached forecast shown offline. */
    fun phase(nowSeconds: Long, maxAgeSeconds: Long = defaultMaxAge()): Phase {
        if (!fresh(nowSeconds, maxAgeSeconds) || !threshold.isFinite() || threshold < 0) return Phase.Unavailable
        val from = nowIndex(nowSeconds)
        if (dbz.drop(from).any { it == null || !it.isFinite() }) return Phase.Unavailable
        val wet = wet()
        val dry = dry()
        var began = false
        var dryCount = 0
        for (i in from downTo 0) {
            val value = dbz[i] ?: break
            if (!value.isFinite()) break
            if (value >= threshold) { began = true; break }
            dryCount = if (value < dry) dryCount + 1 else 0
            if (dryCount == 2) break
        }
        val raining = dbz[from]!! >= wet && began
        val arrival = if (raining) from else (from..dbz.lastIndex).firstOrNull { dbz[it]!! >= threshold }
            ?: return Phase.Dry
        var lastWet = arrival
        dryCount = 0
        var end: Long? = null
        for (i in arrival..dbz.lastIndex) {
            if (dbz[i]!! >= wet) lastWet = i
            dryCount = if (dbz[i]!! < dry) dryCount + 1 else 0
            if (dryCount == 2) { end = at(lastWet + 1); break }
        }
        if (end == null && dbz.lastIndex - lastWet >= 2) end = at(lastWet + 1)
        return if (raining) Phase.Raining(end) else Phase.Approaching(at(arrival), end)
    }

    /**
     * When the rain falling at [nowSeconds] began, from the observed frames: the earliest frame
     * known to be raining continuously up to now. That is the real start when two dry frames
     * come before it; when the start of the series or a missing frame cuts the walk back off,
     * the rain may have begun earlier.
     */
    fun rainStart(nowSeconds: Long): Long {
        val wet = wet()
        val dry = dry()
        var first = nowIndex(nowSeconds)
        var dryCount = 0
        for (i in first downTo 0) {
            val value = dbz[i]?.takeIf(Double::isFinite) ?: break
            if (value >= wet) first = i
            dryCount = if (value < dry) dryCount + 1 else 0
            if (dryCount == 2) break
        }
        return at(first)
    }

    /**
     * Whether the place lies outside the radar's coverage: the backend sends every frame,
     * but none carries a reflectivity. Inside coverage even a dry frame has one. The response
     * has no coverage field, so a radar outage that empties every frame reads the same.
     */
    val outsideCoverage: Boolean get() = dbz.isNotEmpty() && dbz.all { it == null }

    private fun nowIndex(nowSeconds: Long): Int =
        maxOf(observed - 1, ((nowSeconds - start) / interval).toInt()).coerceAtMost(dbz.lastIndex)

    /** Rain at or above this keeps a spell going; below [dry] twice in a row ends it. */
    private fun wet() = min(threshold, 14.0)
    private fun dry() = min(threshold, 10.0)

    companion object {
        /** The reflectivity the app calls rain by default, as the Android app's alert threshold. */
        const val DEFAULT_THRESHOLD = 20.0

        fun fromTimeseries(json: String, threshold: Double): RainForecast? {
            val frames = parseJsonOrNull(json).asObjectOrNull()?.get("frames") as? JsonObject ?: return null
            val entries = frames.entries.map { (key, value) ->
                val time = key.toLongOrNull() ?: return null
                if (time !in 1..4_102_444_800L) return null
                time to value
            }.sortedBy { it.first }
            if (entries.size !in 2..1000) return null
            val interval = entries[1].first - entries[0].first
            if (interval !in 1..1800 || entries.zipWithNext().any { (a, b) -> b.first - a.first != interval }) return null
            // The API pads the series with empty frames beyond the forecast horizon; those end it rather than
            // count as missing radar. An empty frame inside the series still makes it unavailable.
            val series = entries.dropLastWhile { it.second is JsonNull }
            if (series.size < 2) return null
            var observed = 0
            var forecastSeen = false
            val values = series.mapIndexed { index, (_, frame) ->
                if (frame is JsonNull) {
                    null
                } else {
                    val obj = frame.asObjectOrNull() ?: return null
                    if (obj.string("source") == "observation") {
                        if (forecastSeen) return null
                        observed = index + 1
                    } else {
                        forecastSeen = true
                    }
                    when (val dbz = obj["dbz"]) {
                        null, is JsonNull -> null
                        is JsonPrimitive -> if (dbz.isString) return null else obj.double("dbz")?.takeIf(Double::isFinite)
                        else -> return null
                    }
                }
            }
            return RainForecast(entries.first().first, interval.toInt(), values, observed, threshold)
        }
    }
}
