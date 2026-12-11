package com.meteocool.app.map

/**
 * The base maps the reader can pick, as on Android and the web (core's
 * `layers/base.ts`): all three drawn from meteocool's own vector tiles, they
 * differ in which features get ink.
 */
enum class BaseMap {
    /** The default: muted, light or dark with the system, so the radar reads on top. */
    METEOCOOL,

    /** meteocool's own, always light. */
    LIGHT,

    /** meteocool's own, always dark. */
    DARK,

    /** Closer to standard OpenStreetMap: landuse, the road hierarchy, buildings, region borders. */
    OSM,

    /** An outdoors read: forests and parks carry the colour, tracks and paths are drawn. */
    CYCLOSM,
}
