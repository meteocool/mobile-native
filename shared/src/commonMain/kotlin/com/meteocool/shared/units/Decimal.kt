package com.meteocool.shared.units

import kotlin.math.abs
import kotlin.math.roundToLong

/** Numbers as the reader's language writes them: "2,9" in German, French or Polish, "2.9" in English. */
object Decimal {
    /**
     * Languages that write a decimal comma: every language the app ships except English, plus the
     * other comma languages a system locale may report.
     */
    private val COMMA_LANGUAGES = setOf(
        "cs", "da", "de", "es", "et", "fi", "fr", "hr", "hu", "it", "lt", "lv", "nb", "nl", "nn", "no", "pl",
        "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk",
    )

    /** Whether [language] (an ISO 639 code such as "fr" or "fr-CA") writes 1,5 rather than 1.5. */
    fun usesComma(language: String): Boolean =
        language.substringBefore('-').substringBefore('_').lowercase() in COMMA_LANGUAGES

    /** [value] with [places] decimals, never `-0.0`, with [language]'s separator. */
    fun format(value: Double, language: String, places: Int = 1): String = format(value, usesComma(language), places)

    /** [value] with [places] decimals, never `-0.0`, with a comma when [comma] is set. */
    fun format(value: Double, comma: Boolean, places: Int = 1): String {
        require(places >= 1) { "places must be at least 1, was $places" }
        var scale = 1L
        repeat(places) { scale *= 10 }
        val scaled = (value * scale).roundToLong()
        val sign = if (scaled < 0) "-" else ""
        val whole = abs(scaled)
        val fraction = (whole % scale).toString().padStart(places, '0')
        return "$sign${whole / scale}${if (comma) ',' else '.'}$fraction"
    }
}
