package com.meteocool.app.map

import com.meteocool.shared.api.TileUrls

/**
 * The base map of the native map as a MapLibre style: meteocool's own vector
 * tiles (map.meteocool.com, Protomaps schema), drawn like core's light and dark
 * base maps (core's `src/map/basemap`), muted so the radar reads on top.
 *
 * [BaseMap.OSM] and [BaseMap.CYCLOSM] draw the same tiles in core's OpenStreetMap
 * and CyclOSM colours (core's `layers/base.ts`), with land use, every road
 * class and buildings; they are light only, as on the web.
 *
 * Glyphs are bundled as Compose resources (Noto Sans, OFL) and served by [MapResources], so the map asks no
 * third party for fonts and labels draw offline from the first frame on. Only
 * the ranges for Latin, Greek and Cyrillic, general punctuation and the arrows
 * the station layer draws wind with (512-767 for the degree sign's neighbours,
 * 8448-8703) are bundled; other scripts draw no labels.
 *
 * The radar goes in under [PREVIEW_LAYER], and that under [FIRST_LABEL], so place names stay readable over both.
 */
object MapStyle {

    const val BASEMAP_SOURCE = "basemap"
    const val FIRST_LABEL = "place-country"

    /**
     * The scrub preview ([ScrubPreview]): an image source and its raster layer, between the radar and the labels. It
     * lives in the base style because MapLibre gives only a base style's image source a handle that can change its
     * picture; a source added at runtime can't carry a layer (the L6 spike). It starts as [PREVIEW_BLANK], a
     * transparent pixel [MapResources] answers, and no fade, so each swap shows at once.
     */
    const val PREVIEW_SOURCE = "scrub-preview"
    const val PREVIEW_LAYER = "scrub-preview"
    const val PREVIEW_BLANK = "app://preview/blank.png"

    const val FONT = "Noto Sans Regular"
    const val FONT_BOLD = "Noto Sans Medium"

    /** Not a real host: [MapResources] answers it from the bundled glyphs. */
    const val GLYPHS = "app://glyphs/{fontstack}/{range}.pbf"

    const val ATTRIBUTION = "© OpenStreetMap contributors (ODbL) · DWD & national radar networks · " +
        "Blitzortung.org (CC BY-SA 4.0) · meteocool"

    private data class Palette(
        val earth: String,
        val water: String,
        val waterway: String,
        val forest: String,
        val glacier: String,
        val highway: String,
        val majorRoad: String,
        val boundary: String,
        val building: String,
        val ink: String,
        val halo: String,
    )

    private val LIGHT = Palette(
        earth = "#f6f4f0", water = "#cfe0ec", waterway = "#bcd4e4", forest = "#e8eee2", glacier = "#f2f6f8",
        highway = "#e3ddd2", majorRoad = "#eae5db", boundary = "#9a958c", building = "#e9e5df",
        ink = "#1b1e23", halo = "rgba(255,255,255,0.85)",
    )

    private val DARK = Palette(
        earth = "#1c1f24", water = "#16232e", waterway = "#1a2a37", forest = "#1f2420", glacier = "#22262b",
        highway = "#33383f", majorRoad = "#2c3037", boundary = "#5c626b", building = "#25282d",
        ink = "#eef1f5", halo = "rgba(0,0,0,0.75)",
    )

    /** A detailed theme: colours by Protomaps `kind`, after core's `osmTheme` and `cyclosmTheme`. */
    private data class Detailed(
        val earth: String,
        val water: String,
        val waterway: String,
        val landcover: Map<String, String>,
        val landuse: Map<String, String>,
        val building: String,
        /** Road kind to colour and base width, drawn in this order. */
        val roads: List<Triple<String, String, Double>>,
        val country: String,
        val region: String,
    )

    private val OSM = Detailed(
        earth = "#f2efe9", water = "#aad3df", waterway = "#aad3df",
        landcover = mapOf(
            "forest" to "#c8e0b4", "grassland" to "#ddedc4", "farmland" to "#eef0d5", "scrub" to "#d6e6bf",
            "barren" to "#eae6dd", "glacier" to "#f1f6f8", "urban_area" to "#eae6e1",
        ),
        landuse = mapOf(
            "residential" to "#e4e0da", "commercial" to "#efe3e0", "industrial" to "#e6e0e6",
            "recreation_ground" to "#dffce2", "nature_reserve" to "#d5eac3", "national_park" to "#d5eac3",
            "military" to "#f0e4e0", "wetland" to "#d6e6e0", "sand" to "#f3ecd3", "forest" to "#c8e0b4",
            "wood" to "#c8e0b4", "farmland" to "#eef0d5", "meadow" to "#ddedc4",
        ),
        building = "#d9d0c9",
        roads = listOf(
            Triple("ferry", "#79a3d0", 0.6), Triple("rail", "#b0b0b0", 0.6), Triple("path", "#d4b39a", 0.5),
            Triple("minor_road", "#ffffff", 0.9), Triple("major_road", "#f7fabf", 1.3), Triple("highway", "#e892a2", 1.8),
        ),
        country = "#9a70a8", region = "#b89ec2",
    )

    private val CYCLOSM = Detailed(
        earth = "#f5f4ee", water = "#b9dced", waterway = "#9fcbe0",
        landcover = mapOf(
            "forest" to "#a9cf9a", "grassland" to "#d9e8bd", "farmland" to "#f0eedb", "scrub" to "#cadfae",
            "barren" to "#ece7da", "glacier" to "#eef5f8",
        ),
        landuse = mapOf(
            "forest" to "#a9cf9a", "wood" to "#a9cf9a", "nature_reserve" to "#bcdda8", "national_park" to "#bcdda8",
            "recreation_ground" to "#cdecc6", "meadow" to "#d9e8bd", "farmland" to "#f0eedb", "wetland" to "#c8ded6",
            "residential" to "#eae7e0",
        ),
        building = "#e0dbd2",
        roads = listOf(
            Triple("ferry", "#6f9fc4", 0.6), Triple("rail", "#a8a8a8", 0.6), Triple("minor_road", "#ffffff", 0.9),
            Triple("major_road", "#e8e2d8", 1.0), Triple("highway", "#ded6cc", 1.2), Triple("path", "#8a6b4f", 0.9),
        ),
        country = "#8f8a80", region = "#b0aaa0",
    )

    /**
     * The style as JSON: [baseMap], in light or [dark] when it follows the system (meteocool's own only),
     * with place names in [language] where the tiles have them.
     */
    fun json(dark: Boolean, language: String, baseMap: BaseMap = BaseMap.METEOCOOL): String {
        val detailed = when (baseMap) {
            BaseMap.METEOCOOL, BaseMap.LIGHT, BaseMap.DARK -> null
            BaseMap.OSM -> OSM
            BaseMap.CYCLOSM -> CYCLOSM
        }
        val p = when (baseMap) {
            BaseMap.LIGHT -> LIGHT
            BaseMap.DARK -> DARK
            else -> if (dark && detailed == null) DARK else LIGHT
        }
        val style = mapOf(
            "version" to 8,
            "name" to "meteocool ${baseMap.name.lowercase()}${if (p === DARK) " dark" else ""}",
            "glyphs" to GLYPHS,
            "sources" to mapOf(
                BASEMAP_SOURCE to mapOf(
                    "type" to "vector",
                    "tiles" to listOf(TileUrls.BASEMAP),
                    "minzoom" to 0,
                    "maxzoom" to 15,
                    "attribution" to ATTRIBUTION,
                ),
                PREVIEW_SOURCE to mapOf(
                    "type" to "image",
                    "url" to PREVIEW_BLANK,
                    "coordinates" to listOf(listOf(0.0, 0.001), listOf(0.001, 0.001), listOf(0.001, 0.0), listOf(0.0, 0.0)),
                ),
            ),
            "layers" to (detailed?.let(::detailedLayers) ?: baseLayers(p)) + previewLayer() + labelLayers(p, language),
        )
        return js(style).toString()
    }

    private fun previewLayer(): Map<String, Any> = mapOf(
        "id" to PREVIEW_LAYER,
        "type" to "raster",
        "source" to PREVIEW_SOURCE,
        // Its opacity is set at runtime to the radar's ([PreviewLayer]): at once, not over MapLibre's default 300 ms.
        "paint" to mapOf(
            "raster-opacity" to 1.0,
            "raster-opacity-transition" to mapOf("duration" to 0, "delay" to 0),
            "raster-fade-duration" to 0,
        ),
    )

    private fun baseLayers(p: Palette): List<Map<String, Any>> = listOf(
        mapOf("id" to "background", "type" to "background", "paint" to mapOf("background-color" to p.earth)),
        fill("earth", "earth", p.earth),
        fill("forest", "landcover", p.forest, listOf("in", listOf("get", "kind"), listOf("literal", listOf("forest", "wood")))),
        fill("forest-landuse", "landuse", p.forest, listOf("in", listOf("get", "kind"), listOf("literal", listOf("forest", "wood")))),
        fill("glacier", "landcover", p.glacier, listOf("==", listOf("get", "kind"), "glacier")),
        fill("water", "water", p.water, listOf("==", listOf("geometry-type"), "Polygon")),
        mapOf(
            "id" to "waterway", "type" to "line", "source" to BASEMAP_SOURCE, "source-layer" to "water",
            "filter" to listOf("==", listOf("geometry-type"), "LineString"),
            "paint" to mapOf("line-color" to p.waterway, "line-width" to widthByZoom(0.8)),
        ),
        fill("buildings", "buildings", p.building).plus("minzoom" to 14),
        road("major-road", "major_road", p.majorRoad, 1.1),
        road("highway", "highway", p.highway, 1.6),
        mapOf(
            "id" to "boundary", "type" to "line", "source" to BASEMAP_SOURCE, "source-layer" to "boundaries",
            "filter" to listOf("in", listOf("get", "kind"), listOf("literal", listOf("country", "unrecognized_country"))),
            "paint" to mapOf("line-color" to p.boundary, "line-width" to 1.2, "line-dasharray" to listOf(6, 4)),
        ),
    )

    private fun detailedLayers(t: Detailed): List<Map<String, Any>> {
        fun byKind(kinds: Map<String, String>): List<Any> =
            listOf("match", listOf("get", "kind")) + kinds.flatMap { listOf(it.key, it.value) } + "rgba(0,0,0,0)"
        fun boundary(id: String, kinds: List<String>, colour: String, width: Double) = mapOf(
            "id" to id, "type" to "line", "source" to BASEMAP_SOURCE, "source-layer" to "boundaries",
            "filter" to listOf("in", listOf("get", "kind"), listOf("literal", kinds)),
            "paint" to mapOf("line-color" to colour, "line-width" to width, "line-dasharray" to listOf(6, 4)),
        )
        return listOf(
            mapOf("id" to "background", "type" to "background", "paint" to mapOf("background-color" to t.earth)),
            fill("earth", "earth", t.earth),
            mapOf(
                "id" to "landcover", "type" to "fill", "source" to BASEMAP_SOURCE, "source-layer" to "landcover",
                "paint" to mapOf("fill-color" to byKind(t.landcover)),
            ),
            mapOf(
                "id" to "landuse", "type" to "fill", "source" to BASEMAP_SOURCE, "source-layer" to "landuse",
                "filter" to listOf("in", listOf("get", "kind"), listOf("literal", t.landuse.keys.toList())),
                "paint" to mapOf("fill-color" to byKind(t.landuse)),
            ),
            fill("water", "water", t.water, listOf("==", listOf("geometry-type"), "Polygon")),
            mapOf(
                "id" to "waterway", "type" to "line", "source" to BASEMAP_SOURCE, "source-layer" to "water",
                "filter" to listOf("==", listOf("geometry-type"), "LineString"),
                "paint" to mapOf("line-color" to t.waterway, "line-width" to widthByZoom(0.8)),
            ),
            fill("buildings", "buildings", t.building).plus("minzoom" to 13),
        ) + t.roads.map { (kind, colour, width) -> road("road-$kind", kind, colour, width) } + listOf(
            boundary("boundary-region", listOf("region"), t.region, 0.8),
            boundary("boundary", listOf("country", "unrecognized_country"), t.country, 1.2),
        )
    }

    /**
     * Place names, from big to small. A small place shows only from its zoom on,
     * as on core's map: cities always, towns from 10, villages and suburbs from
     * 12, the rest from 13.
     */
    private fun labelLayers(p: Palette, language: String): List<Map<String, Any>> {
        val kindDetail = listOf("get", "kind_detail")
        return listOf(
            place(FIRST_LABEL, p, language, listOf("==", listOf("get", "kind"), "country"), 18, bold = true, maxzoom = 7),
            place("place-region", p, language, listOf("==", listOf("get", "kind"), "region"), 16, minzoom = 5, maxzoom = 9),
            place("place-city", p, language, locality(listOf("==", kindDetail, "city")), 13, bold = true),
            place("place-town", p, language, locality(listOf("==", kindDetail, "town")), 12, minzoom = 10),
            place(
                "place-village", p, language,
                locality(listOf("in", kindDetail, listOf("literal", listOf("village", "suburb", "quarter")))), 11, minzoom = 12,
            ),
            place(
                "place-other", p, language,
                locality(listOf("!", listOf("in", kindDetail, listOf("literal", listOf("city", "town", "village", "suburb", "quarter"))))),
                11, minzoom = 13,
            ),
        )
    }

    private fun locality(detail: List<Any>) = listOf("all", listOf("==", listOf("get", "kind"), "locality"), detail)

    private fun fill(id: String, sourceLayer: String, colour: String, filter: List<Any>? = null): Map<String, Any> =
        buildMap {
            put("id", id)
            put("type", "fill")
            put("source", BASEMAP_SOURCE)
            put("source-layer", sourceLayer)
            if (filter != null) put("filter", filter)
            put("paint", mapOf("fill-color" to colour))
        }

    private fun road(id: String, kind: String, colour: String, width: Double): Map<String, Any> = mapOf(
        "id" to id, "type" to "line", "source" to BASEMAP_SOURCE, "source-layer" to "roads",
        "filter" to listOf("==", listOf("get", "kind"), kind),
        "layout" to mapOf("line-cap" to "round", "line-join" to "round"),
        "paint" to mapOf("line-color" to colour, "line-width" to widthByZoom(width)),
    )

    /** Core's road widths: half the base at zoom 6, 2.2 times it at 14. */
    private fun widthByZoom(base: Double) =
        listOf("interpolate", listOf("exponential", 1.4), listOf("zoom"), 6, base * 0.5, 14, base * 2.2)

    private fun place(
        id: String,
        p: Palette,
        language: String,
        filter: List<Any>,
        size: Int,
        bold: Boolean = false,
        minzoom: Int = 0,
        maxzoom: Int = 24,
    ): Map<String, Any> = mapOf(
        "id" to id, "type" to "symbol", "source" to BASEMAP_SOURCE, "source-layer" to "places",
        "minzoom" to minzoom, "maxzoom" to maxzoom,
        "filter" to filter,
        "layout" to mapOf(
            "text-field" to listOf("coalesce", listOf("get", "name:$language"), listOf("get", "name")),
            "text-font" to listOf(if (bold) FONT_BOLD else FONT),
            "text-size" to size,
            "text-max-width" to 8,
            "symbol-sort-key" to listOf("coalesce", listOf("get", "min_zoom"), 20),
        ),
        "paint" to mapOf("text-color" to p.ink, "text-halo-color" to p.halo, "text-halo-width" to 1.2),
    )
}
