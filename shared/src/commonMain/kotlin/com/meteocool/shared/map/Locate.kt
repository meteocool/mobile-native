package com.meteocool.shared.map

/**
 * The locate button's three states, as on Android: off, showing the reader's
 * location, and following it.
 */
enum class LocateState { OFF, ACTIVE, TRACKING }

/** What the map does after a press of the locate button. */
data class LocateStep(
    val state: LocateState,
    /** Ask for the location permission first; the state stays as it is. */
    val requestPermission: Boolean = false,
    /** Move the camera to the last fix once. */
    val focus: Boolean = false,
    /** Zoom in while focusing. */
    val zoom: Boolean = false,
)

/** The locate button's transitions, free of any map or platform code. */
object Locate {
    /** A press in [state]; [permitted] is whether the app may read the location. */
    fun press(state: LocateState, permitted: Boolean): LocateStep = when (state) {
        LocateState.OFF ->
            if (!permitted) LocateStep(LocateState.OFF, requestPermission = true)
            else LocateStep(LocateState.ACTIVE, focus = true)
        LocateState.ACTIVE -> LocateStep(LocateState.TRACKING, focus = true, zoom = true)
        LocateState.TRACKING -> LocateStep(LocateState.OFF)
    }

    /** The reader moved the map: following stops, the location stays on. */
    fun gesture(state: LocateState): LocateState =
        if (state == LocateState.TRACKING) LocateState.ACTIVE else state

    /**
     * Entering the map: on when the app may already read the location, else off. It never asks
     * for the permission, not even while the reader has not answered yet ([undecided]): only a
     * tap on the locate button or the sheet does, so "Not now" in onboarding holds.
     */
    @Suppress("UNUSED_PARAMETER")
    fun enter(permitted: Boolean, undecided: Boolean): LocateStep =
        LocateStep(if (permitted) LocateState.ACTIVE else LocateState.OFF)
}
