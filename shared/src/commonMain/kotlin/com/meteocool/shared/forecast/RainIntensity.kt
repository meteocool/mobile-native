package com.meteocool.shared.forecast

import kotlin.math.pow

/** How hard it rains, in the levels the sheet names, by reflectivity. */
object RainIntensity {
    const val LIGHT = 0
    const val RAIN = 1
    const val HEAVY = 2
    const val VERY_HEAVY = 3
    const val EXTREME = 4

    private val LOWER_BOUNDS = doubleArrayOf(5.0, 20.0, 30.0, 40.0, 50.0)

    /** The level of [dbz], or null below light rain. */
    fun level(dbz: Double?): Int? {
        if (dbz == null || !dbz.isFinite() || dbz < LOWER_BOUNDS[0]) return null
        return LOWER_BOUNDS.indexOfLast { dbz >= it }
    }

    /** Marshall-Palmer: the rain rate of a reflectivity. */
    fun millimetresPerHour(dbz: Double): Double = (10.0.pow(dbz / 10.0) / 200.0).pow(1 / 1.6)

    /** The level's name, English only in this prototype. */
    fun name(level: Int): String = when (level) {
        LIGHT -> "Light rain"
        RAIN -> "Rain"
        HEAVY -> "Heavy rain"
        else -> "Intense rain"
    }
}
