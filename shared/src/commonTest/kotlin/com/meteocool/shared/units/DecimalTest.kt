package com.meteocool.shared.units

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DecimalTest {
    @Test
    fun commaLanguagesWriteAComma() {
        for (language in listOf("de", "fr", "pl", "nl")) {
            assertEquals("2,9", Decimal.format(2.94, language), language)
        }
    }

    @Test
    fun englishWritesADot() {
        assertEquals("2.9", Decimal.format(2.94, "en"))
    }

    @Test
    fun everyShippedTranslationWritesAComma() {
        val shipped = listOf("cs", "da", "de", "et", "fi", "fr", "hr", "it", "lt", "nb", "nl", "pl", "sk", "sv")
        shipped.forEach { assertTrue(Decimal.usesComma(it), it) }
    }

    @Test
    fun regionAndCaseAreIgnored() {
        assertTrue(Decimal.usesComma("fr-CA"))
        assertTrue(Decimal.usesComma("de_AT"))
        assertTrue(Decimal.usesComma("PL"))
        assertFalse(Decimal.usesComma("en-GB"))
        assertFalse(Decimal.usesComma("ja"))
    }

    @Test
    fun roundsToOneDecimalWithoutNegativeZero() {
        assertEquals("0,0", Decimal.format(-0.04, "fr"))
        assertEquals("-3.5", Decimal.format(-3.46, "en"))
        assertEquals("10,0", Decimal.format(9.96, "pl"))
    }

    @Test
    fun placesSetTheNumberOfDecimals() {
        assertEquals("0,17", Decimal.format(0.166, "de", places = 2))
        assertEquals("0.05", Decimal.format(0.049, "en", places = 2))
        assertEquals("-1,00", Decimal.format(-0.996, "fr", places = 2))
        assertEquals("0.00", Decimal.format(-0.001, "en", places = 2))
    }
}
