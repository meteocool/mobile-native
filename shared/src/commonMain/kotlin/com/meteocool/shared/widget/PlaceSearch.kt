package com.meteocool.shared.widget

/**
 * The device's geocoder, both ways, for choosing a widget's place. Neither direction
 * needs the location permission: a search sends only the typed text, a name lookup
 * only the position picked on the map.
 */
interface PlaceSearch {
    /** Up to five places matching [query], or null when the search failed or the device has no geocoder. */
    suspend fun search(query: String): List<WidgetPlace>?

    /** A short name for the place at [lat], [lon], or null without one. */
    suspend fun nameOf(lat: Double, lon: Double): String?

    companion object {
        const val MAX_RESULTS = 5

        /** "Town, Region, Country" without repeats, trimmed to fit a [WidgetPlace]. */
        fun label(vararg parts: String?, fallback: String): String =
            parts.filterNotNull().map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(", ")
                .ifBlank { fallback }.take(WidgetPlace.MAX_NAME)

        /**
         * A picked position's name when the geocoder has none: signed latitude and longitude to two
         * decimals, which need no translation.
         */
        fun coordinates(lat: Double, lon: Double): String {
            fun two(v: Double): String {
                val scaled = kotlin.math.round(kotlin.math.abs(v) * 100).toLong()
                val sign = if (scaled != 0L && v < 0) "-" else ""
                return "$sign${scaled / 100}.${(scaled % 100).toString().padStart(2, '0')}"
            }
            return "${two(lat)}, ${two(lon)}"
        }
    }
}
