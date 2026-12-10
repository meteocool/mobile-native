package com.meteocool.shared.units

import com.meteocool.shared.forecast.RainIntensity
import com.meteocool.shared.settings.UnitSystem
import kotlin.math.roundToLong

/** Rain rates as text in the reader's [UnitSystem], e.g. "4.2 mm/h" or "0.17 in/h". */
object RainRate {
    private const val MM_PER_INCH = 25.4

    /** The rain rate of [dbz] (Marshall-Palmer), formatted; null when [dbz] is not a number. */
    fun ofDbz(dbz: Double?, units: UnitSystem): String? =
        dbz?.takeIf(Double::isFinite)?.let { format(RainIntensity.millimetresPerHour(it), units) }

    /** [mmPerHour] in [units], one decimal for millimetres, two for inches; never below the smallest shown step. */
    fun format(mmPerHour: Double, units: UnitSystem): String = when (units) {
        UnitSystem.METRIC -> "${decimal(mmPerHour.coerceAtLeast(0.1), 1)} mm/h"
        UnitSystem.IMPERIAL -> "${decimal((mmPerHour / MM_PER_INCH).coerceAtLeast(0.01), 2)} in/h"
    }

    /** [value] with [places] decimals and a dot, whatever the locale. */
    internal fun decimal(value: Double, places: Int): String {
        var scale = 1L
        repeat(places) { scale *= 10 }
        val scaled = (value * scale).roundToLong()
        return "${scaled / scale}.${(scaled % scale).toString().padStart(places, '0')}"
    }
}
