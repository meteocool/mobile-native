package com.meteocool.shared.overlays

import com.meteocool.shared.asArrayOrNull
import com.meteocool.shared.asObjectOrNull
import com.meteocool.shared.bool
import com.meteocool.shared.double
import com.meteocool.shared.long
import com.meteocool.shared.obj
import com.meteocool.shared.parseJsonOrNull
import com.meteocool.shared.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Instant

/**
 * The storm and mesocyclone feeds as GeoJSON the map's layers draw directly:
 * every value a style needs (age fade, ring size) is worked out here, so the
 * style only reads properties.
 */
object OverlayGeoJson {
    /** A storm's colour by severity, 0 to 3, as core's storm layer has it. */
    val SEVERITY_COLOURS = listOf("#2f9e44", "#f0b429", "#e03131", "#9c36b5")

    /** An empty collection, for a source that has nothing yet. */
    const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    /**
     * How strongly a storm is drawn by how long ago it was last seen: core's
     * fade, full for twenty minutes, then down in steps to a trace after an hour.
     */
    fun stormOpacity(ageSeconds: Long): Double = when {
        ageSeconds < 20 * 60 -> 1.0
        ageSeconds < 40 * 60 -> 0.6
        ageSeconds < 60 * 60 -> 0.35
        else -> 0.15
    }

    /**
     * `data.meteocool.com/storms` as points (`kind: "cell"`) and their tracks
     * (`kind: "path"`), each with `severity`, `hail` and `opacity`, at [nowSeconds].
     */
    fun storms(json: String, nowSeconds: Long): String {
        val root = parseJsonOrNull(json).asObjectOrNull()
        val source = root?.get("features").asArrayOrNull() ?: JsonArray(emptyList())
        val features = buildList {
            for (element in source) {
                val feature = element.asObjectOrNull() ?: continue
                val geometry = feature.obj("geometry") ?: continue
                if (geometry.string("type") != "Point") continue
                val properties = feature.obj("properties") ?: JsonObject(emptyMap())
                val severity = (properties.long("severity") ?: 0).toInt().coerceIn(0, 3)
                val hail = properties.bool("hail") ?: false
                val lastSeen = properties.string("last_seen")?.let(::epochSeconds) ?: nowSeconds
                val opacity = stormOpacity((nowSeconds - lastSeen).coerceAtLeast(0))
                val id = properties.string("id") ?: feature.string("id") ?: ""
                properties.obj("path")?.takeIf { it.string("type") == "LineString" }?.let { path ->
                    add(feature("path", path, id, severity, hail, opacity))
                }
                // What a tap on the cell shows: its strongest echo, its motion and when it was last seen.
                val details = buildJsonObject {
                    properties.double("peak_dbz")?.let { put("peak_dbz", it) }
                    properties.double("speed_kmh")?.let { put("speed_kmh", it) }
                    properties.double("heading_deg")?.let { put("heading_deg", it) }
                    put("last_seen", lastSeen)
                }
                add(feature("cell", geometry, id, severity, hail, opacity, details))
            }
        }
        return collection(features)
    }

    /**
     * `data.meteocool.com/mesocyclones/all/` as points. DWD's detections
     * (`kind: "meso"`) carry their ring's `radius` in px by intensity (core's
     * `mesoRadiusPx`); meteocool's own rotation signatures (`kind:
     * "rotation"`) theirs by rotational velocity, and whether they persist.
     */
    fun mesocyclones(json: String): String {
        val list = parseJsonOrNull(json).asArrayOrNull() ?: JsonArray(emptyList())
        val features = list.mapNotNull { element ->
            val entry = element.asObjectOrNull() ?: return@mapNotNull null
            val lat = entry.double("lat") ?: return@mapNotNull null
            val lon = entry.double("lon") ?: return@mapNotNull null
            val properties = buildJsonObject {
                when (entry.string("source") ?: "dwd") {
                    "dwd" -> {
                        put("kind", "meso")
                        put("radius", mesoRadiusPx(entry.double("intensity") ?: 1.0))
                    }
                    else -> {
                        val vrot = entry.double("vrot_m_s") ?: 5.0
                        put("kind", "rotation")
                        put("radius", 9 + 6 * ((vrot - 5) / 15).coerceIn(0.0, 1.0))
                        put("persistent", entry.bool("persistent") ?: false)
                    }
                }
            }
            buildJsonObject {
                put("type", "Feature")
                put("geometry", point(lon, lat))
                put("properties", properties)
            }
        }
        return collection(features)
    }

    /** Core's ring size: an icon 183 px wide, scaled by intensity class. */
    fun mesoRadiusPx(intensity: Double): Double {
        val size = when {
            intensity > 4 -> 55
            intensity > 3 -> 46
            intensity > 2 -> 38
            intensity > 1 -> 30
            else -> 22
        }
        return 183 * 0.2 * (size / 40.0) / 2
    }

    private fun feature(
        kind: String,
        geometry: JsonObject,
        id: String,
        severity: Int,
        hail: Boolean,
        opacity: Double,
        details: JsonObject = JsonObject(emptyMap()),
    ) =
        buildJsonObject {
            put("type", "Feature")
            put("geometry", geometry)
            put(
                "properties",
                buildJsonObject {
                    put("kind", kind)
                    put("id", id)
                    put("severity", severity)
                    put("hail", hail)
                    put("opacity", opacity)
                    details.forEach { (key, value) -> put(key, value) }
                },
            )
        }

    private fun point(lon: Double, lat: Double) = buildJsonObject {
        put("type", "Point")
        put("coordinates", buildJsonArray { add(JsonPrimitive(lon)); add(JsonPrimitive(lat)) })
    }

    private fun collection(features: List<JsonObject>): String = buildJsonObject {
        put("type", "FeatureCollection")
        put("features", JsonArray(features))
    }.toString()

    private fun epochSeconds(iso: String): Long? = try {
        Instant.parse(iso).epochSeconds
    } catch (e: IllegalArgumentException) {
        null
    }
}
