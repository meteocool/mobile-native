package com.meteocool.shared.stations

import com.meteocool.shared.asArrayOrNull
import com.meteocool.shared.asObjectOrNull
import com.meteocool.shared.double
import com.meteocool.shared.obj
import com.meteocool.shared.parseJsonOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * The one value the weather stations show on the map: core's `StationChoice`
 * (`lib/stations.ts`), the Android app's `StationParameter`.
 */
enum class StationParameter(
    /** The name core's links and settings use. */
    val id: String,
    /** What `GET /stations/observations?parameter=` asks for: the value first, then a direction for wind. */
    val parameters: List<String>,
) {
    WIND("wind", listOf("wind_speed_m_s", "wind_direction_deg")),
    GUSTS("gusts", listOf("gust_m_s", "gust_direction_deg")),
    TEMPERATURE("temperature", listOf("temperature_c")),
    PRECIPITATION("precipitation", listOf("precipitation_mm")),
    HUMIDITY("humidity", listOf("humidity_pct")),
    PRESSURE("pressure", listOf("pressure_msl_hpa")),
    ;

    /** Whether it is drawn as an arrow with the wind, rather than a plain number. */
    val isWind: Boolean get() = this == WIND || this == GUSTS

    companion object {
        /** Core's default. */
        val DEFAULT = WIND

        /** The parameter named [id], or [DEFAULT] for one the app does not know. */
        fun of(id: String?): StationParameter = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/**
 * Turns the answer of `GET /stations/observations` (GeoJSON, one point per
 * station) into the GeoJSON the map draws: one point per station that reported
 * the chosen value, with its text in `label`, a colour in `colour`, and for
 * wind the direction it blows towards in `rotation`.
 */
object StationObservations {
    /** How old an observation may be and still show, in minutes, as on the web. */
    const val MAX_AGE_MINUTES = 90

    private const val KNOTS_PER_M_S = 1.943844

    fun geoJson(json: String, parameter: StationParameter, decimalComma: Boolean = false): String? {
        val root = parseJsonOrNull(json).asObjectOrNull() ?: return null
        val features = root["features"].asArrayOrNull() ?: return null
        val out = buildJsonArray {
            for (feature in features) {
                val f = feature.asObjectOrNull() ?: continue
                val geometry = f.obj("geometry") ?: continue
                val coordinates = geometry["coordinates"] as? JsonArray ?: continue
                val props = f.obj("properties") ?: continue
                val value = props.double(parameter.parameters.first()) ?: continue
                val direction = parameter.parameters.getOrNull(1)?.let { props.double(it) }
                if (parameter.isWind && direction == null) continue
                add(
                    buildJsonObject {
                        put("type", "Feature")
                        put("geometry", buildJsonObject {
                            put("type", "Point")
                            put("coordinates", coordinates)
                        })
                        put("properties", buildJsonObject {
                            put("label", label(parameter, value, decimalComma))
                            put("colour", colour(parameter, value))
                            // The arrow glyph points down; a wind from the north (0°) blows south.
                            if (direction != null) put("rotation", direction)
                            props["name"]?.let { if (it is JsonPrimitive) put("name", it) }
                        })
                    },
                )
            }
        }
        return buildJsonObject {
            put("type", "FeatureCollection")
            put("features", out)
        }.toString()
    }

    /** A value as the map writes it: knots for wind, whole percent for humidity, one decimal for the rest. */
    fun label(parameter: StationParameter, value: Double, decimalComma: Boolean = false): String = when (parameter) {
        StationParameter.WIND, StationParameter.GUSTS -> "${(value * KNOTS_PER_M_S).roundToLong()} kn"
        StationParameter.HUMIDITY -> "${value.roundToLong()} %"
        StationParameter.TEMPERATURE -> "${oneDecimal(value, decimalComma)}°"
        StationParameter.PRECIPITATION -> "${oneDecimal(value, decimalComma)} mm"
        StationParameter.PRESSURE -> oneDecimal(value, decimalComma)
    }

    /** The colour of a temperature by band, as on the web; one colour for everything else. */
    fun colour(parameter: StationParameter, value: Double): String = when (parameter) {
        StationParameter.TEMPERATURE -> when {
            value < -10 -> "#c4b5fd"
            value < 0 -> "#7dd3fc"
            value < 10 -> "#86efac"
            value < 20 -> "#fde047"
            value < 30 -> "#fdba74"
            else -> "#fca5a5"
        }
        StationParameter.PRECIPITATION -> if (value > 0.0) "#7dd3fc" else "#e5e7eb"
        else -> "#ffffff"
    }

    /** One decimal, never `-0.0`, with a comma where the reader's language writes one. */
    internal fun oneDecimal(value: Double, decimalComma: Boolean): String {
        val tenths = (value * 10).roundToLong()
        if (tenths == 0L) return if (decimalComma) "0,0" else "0.0"
        val sign = if (tenths < 0) "-" else ""
        val abs = abs(tenths)
        return "$sign${abs / 10}${if (decimalComma) ',' else '.'}${abs % 10}"
    }
}
