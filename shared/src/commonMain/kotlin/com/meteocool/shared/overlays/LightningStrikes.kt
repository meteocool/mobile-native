package com.meteocool.shared.overlays

import com.meteocool.shared.asArrayOrNull
import com.meteocool.shared.asObjectOrNull
import com.meteocool.shared.double
import com.meteocool.shared.parseJsonOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.exp

/**
 * The strikes newer than the lightning tile set, from `GET /v3/lightning/baseline`,
 * as GeoJSON points the lightning map draws like the tiles' own: `time_wall`
 * in unix seconds. Core's lightning map fills the same gap (its
 * `LightningCapability.fetchRemaining`); it then follows the live socket,
 * which the app replaces by asking again every half minute.
 */
object LightningStrikes {
    /**
     * The API's window for a baseline is one hour; ask a little less, as core
     * does, since the server checks against its own clock.
     */
    const val MAX_BACK_SECONDS = 60 * 60 - 120

    private const val EARTH_RADIUS = 6_378_137.0

    /** The baseline to ask for: the tile set's newest strike, no further back than the API serves. */
    fun baseline(mostRecentStrike: Long?, nowSeconds: Long): Long =
        maxOf(mostRecentStrike ?: 0L, nowSeconds - MAX_BACK_SECONDS)

    /** The strikes as a FeatureCollection, or null for an answer that is not one. */
    fun geoJson(json: String): String? {
        val strikes = parseJsonOrNull(json).asObjectOrNull()?.get("strikes").asArrayOrNull() ?: return null
        val features = buildJsonArray {
            for (element in strikes) {
                val strike = element.asObjectOrNull() ?: continue
                val x = strike.double("lon") ?: continue
                val y = strike.double("lat") ?: continue
                val time = strike.double("time_wall") ?: continue
                // Projected metres (EPSG:3857), as the API documents; plain degrees pass through.
                val projected = x !in -180.0..180.0 || y !in -90.0..90.0
                val lon = if (projected) x / EARTH_RADIUS * 180 / PI else x
                val lat = if (projected) (2 * atan(exp(y / EARTH_RADIUS)) - PI / 2) * 180 / PI else y
                add(
                    buildJsonObject {
                        put("type", "Feature")
                        put("geometry", buildJsonObject {
                            put("type", "Point")
                            put("coordinates", JsonArray(listOf(JsonPrimitive(lon), JsonPrimitive(lat))))
                        })
                        // Milliseconds from this endpoint; the tiles count in seconds.
                        put("properties", buildJsonObject { put("time_wall", (if (time > 1e11) time / 1000 else time).toLong()) })
                    },
                )
            }
        }
        return buildJsonObject {
            put("type", "FeatureCollection")
            put("features", features)
        }.toString()
    }
}
