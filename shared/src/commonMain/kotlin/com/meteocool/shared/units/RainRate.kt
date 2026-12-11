package com.meteocool.shared.units

import com.meteocool.shared.forecast.RainIntensity
import com.meteocool.shared.settings.UnitSystem

/** Rain rates as text in the reader's [UnitSystem] and language, e.g. "4.2 mm/h", "4,2 mm/h" or "0.17 in/h". */
object RainRate {
    private const val MM_PER_INCH = 25.4

    /** The rain rate of [dbz] (Marshall-Palmer), formatted for [language]; null when [dbz] is not a number. */
    fun ofDbz(dbz: Double?, units: UnitSystem, language: String): String? =
        dbz?.takeIf(Double::isFinite)?.let { format(RainIntensity.millimetresPerHour(it), units, language) }

    /**
     * [mmPerHour] in [units], one decimal for millimetres, two for inches, with [language]'s decimal
     * separator; never below the smallest shown step.
     */
    fun format(mmPerHour: Double, units: UnitSystem, language: String): String = when (units) {
        UnitSystem.METRIC -> "${Decimal.format(mmPerHour.coerceAtLeast(0.1), language, places = 1)} mm/h"
        UnitSystem.IMPERIAL -> "${Decimal.format((mmPerHour / MM_PER_INCH).coerceAtLeast(0.01), language, places = 2)} in/h"
    }
}
