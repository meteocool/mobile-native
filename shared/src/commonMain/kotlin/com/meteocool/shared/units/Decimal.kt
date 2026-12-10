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

    /** [value] with one decimal, never `-0.0`, with [language]'s separator. */
    fun one(value: Double, language: String): String = one(value, usesComma(language))

    /** [value] with one decimal, never `-0.0`, with a comma when [comma] is set. */
    fun one(value: Double, comma: Boolean): String {
        val tenths = (value * 10).roundToLong()
        val sign = if (tenths < 0) "-" else ""
        val whole = abs(tenths)
        return "$sign${whole / 10}${if (comma) ',' else '.'}${whole % 10}"
    }
}
