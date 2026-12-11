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

    /** The custom scheme's form of a map link: `meteocool://map?…`, the same query as [url]. */
    const val APP_SCHEME = "meteocool"
    private const val APP_HOST = "map"
    private const val WEB_HOST = "app.meteocool.com"

    /**
     * The map view a link asks for, or null for one that is not a map link:
     * `meteocool://map?…` (an empty query just shows the map), or a shared
     * link on [ORIGIN]'s root with a query. The bare root is the website, and
     * other pages, hosts, ports or user info are not the map's.
     */
    fun parse(link: String): MapTarget? {
        val parts = Uri.parse(link.trim()) ?: return null
        if (parts.port != null || parts.userInfo != null) return null
        if (parts.path.isNotEmpty() && parts.path != "/") return null
        when (parts.scheme) {
            APP_SCHEME -> if (parts.host != APP_HOST) return null
            "https" -> if (parts.host != WEB_HOST || parts.query.isNullOrEmpty()) return null
            else -> return null
        }
        return target(parts.query.orEmpty())
    }

    /** A query as [url] writes it, read back; unknown or broken parameters are left out. */
    internal fun target(query: String): MapTarget {
        val params = query.split('&').filter { it.isNotEmpty() }.associate { pair ->
            val key = pair.substringBefore('=')
            decode(key) to decode(pair.substringAfter('=', ""))
        }
        val view = params["latLonZ"]?.split(',')?.map { it.trim().toDoubleOrNull() }
        val lat = view?.getOrNull(0)?.takeIf { it in -90.0..90.0 }
        val lon = view?.getOrNull(1)?.takeIf { it in -180.0..180.0 }
        val placed = lat != null && lon != null
        val zoom = view?.getOrNull(2)?.takeIf { placed && it.isFinite() }
        val overlays = params["overlays"]?.split(',').orEmpty().mapNotNull { name ->
            val off = name.startsWith("-")
            Overlay.entries.firstOrNull { it.id == name.removePrefix("-") }?.let { it to !off }
        }.toMap()
        return MapTarget(
            lat = lat.takeIf { placed },
            lon = lon.takeIf { placed },
            zoom = zoom,
            time = params["t"]?.let(::parseFrame),
            from = params["from"]?.let(::parseFrame),
            to = params["to"]?.let(::parseFrame),
            product = params["product"]?.takeIf { NAME.matches(it) },
            overlays = overlays,
            stationParameter = params["stationParameter"]?.takeIf { NAME.matches(it) },
        )
    }

    private val NAME = Regex("[A-Za-z0-9_-]{1,40}")
    private val FRAME = Regex("""(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})Z""")

    /** A time as the links spell it ([frameLink]), in unix seconds; null for anything else. */
    fun parseFrame(value: String): Long? {
        val (y, mo, d, h, mi) = FRAME.matchEntire(value)?.destructured ?: return null
        val year = y.toLong()
        val month = mo.toLong()
        val day = d.toLong()
        val hour = h.toLong()
        val minute = mi.toLong()
        if (month !in 1..12 || hour > 23 || minute > 59) return null
        // Howard Hinnant's days_from_civil.
        val shifted = if (month <= 2) year - 1 else year
        val era = Math.floorDiv(shifted, 400L)
        val yoe = shifted - era * 400
        val doy = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        val days = era * 146_097 + doe - 719_468
        val seconds = days * 86_400 + hour * 3600 + minute * 60
        // Rejects 31 February and the like: the round trip must give the same text.
        return seconds.takeIf { frameLink(it) == value }
    }

    /** Percent-decoding as a query is written; `+` is a space. Broken escapes stay as they are. */
    private fun decode(value: String): String {
        if ('%' !in value && '+' !in value) return value
        val bytes = ArrayList<Byte>(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            val hex = if (c == '%' && i + 2 <= value.lastIndex) value.substring(i + 1, i + 3).toIntOrNull(16) else null
            when {
                hex != null -> { bytes += hex.toByte(); i += 3 }
                c == '+' -> { bytes += ' '.code.toByte(); i++ }
                else -> { c.toString().encodeToByteArray().forEach { bytes += it }; i++ }
            }
        }
        return bytes.toByteArray().decodeToString()
    }

    /** The parts of a URL the parser needs; scheme and host lower-cased. */
    private class Uri(val scheme: String, val userInfo: String?, val host: String, val port: String?, val path: String, val query: String?) {
        companion object {
            fun parse(link: String): Uri? {
                val colon = link.indexOf(':').takeIf { it > 0 } ?: return null
                val scheme = link.substring(0, colon).lowercase()
                var rest = link.substring(colon + 1).substringBefore('#')
                if (!rest.startsWith("//")) return null
                rest = rest.removePrefix("//")
                val query = rest.substringAfter('?', "").takeIf { '?' in rest }
                rest = rest.substringBefore('?')
                val authority = rest.substringBefore('/')
                val path = if ('/' in rest) "/" + rest.substringAfter('/') else ""
                val userInfo = authority.substringBefore('@', "").takeIf { '@' in authority }
                val hostPort = authority.substringAfter('@')
                val host = hostPort.substringBefore(':').lowercase()
                val port = hostPort.substringAfter(':', "").takeIf { ':' in hostPort }
                return Uri(scheme, userInfo, host, port, path, query)
            }
        }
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
