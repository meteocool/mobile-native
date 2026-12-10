package com.meteocool.shared.radar

/**
 * The radar chip's time and age: which frame is shown, how old it is, and
 * whether the newest observation is too old to trust. The Android app's
 * `RadarClock`.
 */
object RadarClock {
    /** After this long without a new observation, the live radar counts as outdated. */
    const val OUTDATED_AFTER_SECONDS = 15 * 60L

    /** How long ago (or ahead) a moment is, as the chip words it. */
    sealed interface Age {
        data object JustNow : Age

        data class MinutesAgo(val minutes: Long) : Age

        data class HoursAgo(val hours: Long) : Age

        data class InMinutes(val minutes: Long) : Age
    }

    /** What the chip says about the shown frame. */
    enum class Kind { LIVE, OUTDATED, PAST, FORECAST }

    data class Chip(val time: Long, val age: Age, val kind: Kind)

    /** The age of [time] at [now], both in unix seconds. */
    fun age(time: Long, now: Long): Age {
        val seconds = now - time
        if (seconds < -30) return Age.InMinutes((-seconds + 30) / 60)
        val minutes = seconds / 60
        return when {
            minutes < 1 -> Age.JustNow
            minutes < 60 -> Age.MinutesAgo(minutes)
            else -> Age.HoursAgo(minutes / 60)
        }
    }

    /**
     * The chip for the [shown] frame's time (or the [newest] observation when
     * none is picked), at [now]; null before the first frame arrives.
     */
    fun chip(newest: Long?, shown: Long?, now: Long): Chip? {
        val latest = newest ?: return null
        val time = shown ?: latest
        val kind = when {
            time < latest -> Kind.PAST
            time > latest -> Kind.FORECAST
            now - latest > OUTDATED_AFTER_SECONDS -> Kind.OUTDATED
            else -> Kind.LIVE
        }
        return Chip(time, age(time, now), kind)
    }
}
