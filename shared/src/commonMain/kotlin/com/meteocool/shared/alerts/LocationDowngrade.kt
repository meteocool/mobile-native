package com.meteocool.shared.alerts

/**
 * Notices when location access "all the time" has been taken back while rain
 * alerts are on, so the app can say once that alerts now follow the place where
 * it was last opened. The same rule as the Android app's warning.
 */
object LocationDowngrade {
    /** [alwaysSeen] to store, and whether to warn now. */
    data class Result(val alwaysSeen: Boolean, val warn: Boolean)

    /**
     * [always]: location may be read in the background. [whileInUse]: only while the app is open.
     * [alwaysSeen]: "all the time" was granted at an earlier check. Warns once per downgrade.
     */
    fun check(always: Boolean, whileInUse: Boolean, enabled: Boolean, alwaysSeen: Boolean): Result = when {
        always -> Result(alwaysSeen = true, warn = false)
        enabled && whileInUse && alwaysSeen -> Result(alwaysSeen = false, warn = true)
        else -> Result(alwaysSeen = alwaysSeen, warn = false)
    }
}
