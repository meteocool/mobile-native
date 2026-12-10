package com.meteocool.shared.share

import com.meteocool.shared.radar.RadarArchive
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * A link to what the map shows, in the address format of the web app (core's
 * `lib/deepLink.ts` and `lib/shareLink.ts`), which is what the Android app
 * shares: whoever opens it sees the same view, product, overlays and moment.
 */
object MapLink {
    const val ORIGIN = "https://app.meteocool.com"

    /** The web app's overlay names, in the order a link lists them. */
    enum class Overlay(val id: String) { CELLS("cells"), LIGHTNING("lightning"), MESOCYCLONES("mesocyclones"), STATIONS("stations") }

    data class View(val lat: Double, val lon: Double, val zoom: Double)

    /**
     * The link for [view] and the rest, stamped as shared [nowSeconds] (to the
     * minute). [time] is the frame on show, written only when it is not the
     * live one; [window] a past window.
     */
    fun url(
        view: View,
        product: String,
        overlays: Map<Overlay, Boolean>,
        stationParameter: String?,
        window: RadarArchive.Window?,
        time: Long?,
        nowSeconds: Long,
        language: String? = null,
    ): String {
        val parts = mutableListOf<String>()
        if (language != null && language != "en") parts += "share_lang=$language"
        parts += "latLonZ=${fixed(view.lat, 5)},${fixed(view.lon, 5)},${fixed(view.zoom, 2)}"
        val named = Overlay.entries.filter { it in overlays }
        if (named.isNotEmpty()) parts += "overlays=" + named.joinToString(",") { if (overlays[it] == true) it.id else "-${it.id}" }
        parts += "product=$product"
        if (overlays[Overlay.STATIONS] == true && stationParameter != null) parts += "stationParameter=$stationParameter"
        if (window != null) {
            parts += "from=${frameLink(window.start)}"
            parts += "to=${frameLink(window.end)}"
        }
        if (time != null) parts += "t=${frameLink(time)}"
        parts += "shared=${frameLink(nowSeconds / 60 * 60)}"
        return "$ORIGIN/?" + parts.joinToString("&")
    }

    /** A time as the links spell it: UTC, `20261006T1234Z`. */
    fun frameLink(seconds: Long): String {
        val days = Math.floorDiv(seconds, 86_400L)
        val ofDay = seconds - days * 86_400L
        // Howard Hinnant's civil_from_days.
        val z = days + 719_468
        val era = Math.floorDiv(z, 146_097L)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val day = doy - (153 * mp + 2) / 5 + 1
        val month = if (mp < 10) mp + 3 else mp - 9
        val year = yoe + era * 400 + if (month <= 2) 1 else 0
        fun two(n: Long) = n.toString().padStart(2, '0')
        return "$year${two(month)}${two(day)}T${two(ofDay / 3600)}${two(ofDay % 3600 / 60)}Z"
    }

    private object Math {
        fun floorDiv(a: Long, b: Long): Long = (a - ((a % b) + b) % b) / b
    }

    /** [value] with exactly [digits] decimals, without trailing zeros, as JavaScript's `toFixed` then trimmed. */
    internal fun fixed(value: Double, digits: Int): String {
        var scale = 1L
        repeat(digits) { scale *= 10 }
        val scaled = (value * scale).roundToLong()
        if (scaled == 0L) return "0"
        val sign = if (scaled < 0) "-" else ""
        val whole = abs(scaled) / scale
        val fraction = (abs(scaled) % scale).toString().padStart(digits, '0').trimEnd('0')
        return if (fraction.isEmpty()) "$sign$whole" else "$sign$whole.$fraction"
    }
}
