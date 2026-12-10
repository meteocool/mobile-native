package com.meteocool.shared.widget

import com.meteocool.shared.alerts.AlertThresholds
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.SettingKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The four configurable home-screen widgets, as in the Android app. */
enum class WidgetKind { RADAR, FORECAST, CLOCK, PLACES }

/** The stretch of the forecast a chart shows, in five-minute steps before and after the newest observation. */
enum class WidgetRange(val past: Int, val ahead: Int) {
    HOUR(0, 12),
    TWO_HOURS(0, 24),
    AROUND_NOW(6, 18),
    ALL(24, 24),
}

/**
 * A widget's place: a named position, or the device's current location when both
 * coordinates are null.
 */
@Serializable
data class WidgetPlace(val name: String, val lat: Double? = null, val lon: Double? = null) {
    val current: Boolean get() = lat == null && lon == null

    fun valid(): Boolean = name.length in 1..MAX_NAME &&
        (current || (lat != null && lon != null && lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0))

    companion object {
        const val MAX_NAME = 200
        val CURRENT = WidgetPlace("current")
    }
}

/**
 * How one widget is set up. [threshold] is the rain intensity in dBZ, or null for the
 * app's own (the alert intensity). [overlay] is what the Radar widget draws over its map:
 * 0 the map only, 1 the next rain, 2 the next rain and the chart.
 */
@Serializable
data class WidgetConfig(
    val kind: WidgetKind,
    val places: List<WidgetPlace> = listOf(WidgetPlace.CURRENT),
    val range: WidgetRange = WidgetRange.TWO_HOURS,
    val zoom: Double = 9.5,
    val overlay: Int = 1,
    val threshold: Int? = null,
    val showMap: Boolean = true,
    val dialHours: Int = 1,
) {
    fun valid(): Boolean =
        places.size in 1..MAX_PLACES && places.all { it.valid() } &&
            (kind == WidgetKind.PLACES || places.size == 1) &&
            zoom in ZOOMS && overlay in 0..2 && dialHours in 1..2 &&
            (threshold == null || threshold in AlertThresholds.INTENSITIES)

    /** Whether any place needs the device's location. */
    val usesCurrent: Boolean get() = places.any { it.current }

    /** The rain intensity this widget reads the forecast with. */
    fun thresholdOr(appIntensity: Int): Int = threshold ?: AlertThresholds.clampIntensity(appIntensity)

    /** The stretch its chart shows: the Radar widget's chart is always the next hour. */
    val chartRange: WidgetRange get() = if (kind == WidgetKind.RADAR) WidgetRange.HOUR else range

    /** Whether the widget shows a radar map above its place. */
    val showsMap: Boolean get() = kind == WidgetKind.RADAR || (kind == WidgetKind.FORECAST && showMap)

    companion object {
        const val MAX_PLACES = 6

        /** The map areas, from local to country: about 40, 150, 400 and 1,200 km across. */
        val ZOOMS = listOf(11.0, 9.5, 8.0, 6.5)

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun encode(config: WidgetConfig): String = json.encodeToString(serializer(), config)

        /** The config in [text], or null when it is missing, unreadable or out of range. */
        fun decode(text: String): WidgetConfig? =
            if (text.isEmpty()) null else runCatching { json.decodeFromString(serializer(), text) }.getOrNull()?.takeIf { it.valid() }
    }
}

/** Each widget's config, stored per widget id. A widget without one asks to be set up. */
object WidgetConfigs {
    private fun key(id: Int) = SettingKey.string("widget.config.$id", "")

    fun load(settings: AppSettings, id: Int): WidgetConfig? = WidgetConfig.decode(settings[key(id)])

    fun save(settings: AppSettings, id: Int, config: WidgetConfig) {
        require(config.valid()) { "invalid widget config" }
        settings[key(id)] = WidgetConfig.encode(config)
    }

    fun delete(settings: AppSettings, id: Int) = settings.reset(key(id))

    /**
     * How many place rows fit a Places widget [heightDp] tall at [fontScale]: the header
     * and footer take about 76 dp plus a line of text, each row at least 56 dp.
     */
    fun visiblePlaceCount(heightDp: Int, fontScale: Float): Int =
        ((heightDp - 76 - 30 * fontScale) / maxOf(56f, 48 * fontScale + 8)).toInt().coerceIn(1, WidgetConfig.MAX_PLACES)
}
