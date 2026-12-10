package com.meteocool.app.map

/** The maps the reader can switch between, as in core's layer switcher (`McLayerSwitcher`). */
enum class MapKind {
    /** Rain and thunderstorms: the radar with its timeline. */
    RADAR,

    /**
     * The lightning map: every strike of the last two hours, the newest
     * brightest, over the newest radar frame drawn faintly, as core's
     * `LightningCapability`. Live only; the archive shows the radar.
     */
    LIGHTNING,
}
