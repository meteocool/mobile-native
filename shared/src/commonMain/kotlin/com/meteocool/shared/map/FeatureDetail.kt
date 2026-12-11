package com.meteocool.shared.map

import com.meteocool.shared.bool
import com.meteocool.shared.double
import com.meteocool.shared.long
import com.meteocool.shared.string
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToInt

/** What a tap on a map feature tells about it, read from the feature's properties. */
sealed interface FeatureDetail {
    data class Storm(
        val severity: Int,
        val hail: Boolean,
        val peakDbz: Int?,
        val speedKmh: Int?,
        val headingDeg: Int?,
        /** Unix seconds. */
        val lastSeen: Long?,
    ) : FeatureDetail

    data class Station(val name: String?, val value: String) : FeatureDetail

    /** [time] in unix seconds. */
    data class Lightning(val time: Long) : FeatureDetail

    companion object {
        /**
         * The detail of a feature from the map layer [layerId] with [properties]
         * (as the map's GeoJSON or vector tiles carry them), or null for a
         * layer or feature that has none.
         */
        fun of(layerId: String, properties: JsonObject): FeatureDetail? = when (layerId) {
            "storm-cells" -> Storm(
                severity = (properties.long("severity") ?: 0L).toInt().coerceIn(0, 3),
                hail = properties.bool("hail") ?: false,
                peakDbz = properties.double("peak_dbz")?.roundToInt(),
                speedKmh = properties.double("speed_kmh")?.roundToInt(),
                headingDeg = properties.double("heading_deg")?.roundToInt()?.mod(360),
                lastSeen = properties.long("last_seen"),
            )
            "station-labels", "station-arrows" -> properties.string("label")?.let { Station(properties.string("name"), it) }
            // Lightning tiles stamp each strike in unix seconds, as a number or a string.
            "lightning", "lightning-recent" -> (properties["time_wall"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.let { Lightning(it.toLong()) }
            else -> null
        }
    }
}
