package com.meteocool.shared.api

import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.overlays.LightningStrikes
import com.meteocool.shared.overlays.OverlayGeoJson
import com.meteocool.shared.radar.RadarArchive
import com.meteocool.shared.radar.RadarFrames
import com.meteocool.shared.radar.RadarProducts
import com.meteocool.shared.stations.StationObservations
import com.meteocool.shared.stations.StationParameter
import com.meteocool.shared.widget.WidgetMap
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException

/**
 * The read-only meteocool endpoints the native map draws from. Every call
 * returns null on any failure: the map keeps what it has and asks again on
 * its next round. The hosts default to [Backend.current].
 */
class MeteocoolApi(
    private val client: HttpClient,
    // Read once, when the object is built: an instance keeps its hosts even if Backend.current changes.
    private val api: String = Backend.current.api,
    private val data: String = Backend.current.data,
) {
    suspend fun radarFrames(): RadarFrames? =
        get("$api/v3/radar/timeseries?products=merged")?.let(RadarFrames::parse)

    /**
     * The frames of [product] ([RadarProducts]), live or, with [window], of a past window.
     * `hx` is assembled from DWD's own frames and the networks', which every answer carries; live, it also asks
     * for the networks' nowcasts (`products=nowcast`), which its forecast steps draw.
     */
    suspend fun radarFrames(product: String, window: RadarArchive.Window? = null): RadarFrames? {
        val asked = when {
            product != RadarProducts.HX -> product
            window == null -> "merged&products=nowcast"
            else -> "merged"
        }
        val past = window?.let { "&start=${it.start}&end=${it.end}" }.orEmpty()
        return get("$api/v3/radar/timeseries?products=$asked$past")
            ?.let { RadarFrames.parse(it, product, withForecast = window == null) }
    }

    /** What the radar archive covers (`/v3/archive`). */
    suspend fun archiveCoverage(): RadarArchive.Coverage? = get("$api/v3/archive")?.let(RadarArchive::parseCoverage)

    /** The weather stations' newest [parameter], as map GeoJSON ([StationObservations.geoJson]). */
    suspend fun stations(parameter: StationParameter, decimalComma: Boolean = false): String? {
        val query = parameter.parameters.joinToString("&") { "parameter=$it" }
        return get("$data/stations/observations?$query&max_age_minutes=${StationObservations.MAX_AGE_MINUTES}")
            ?.let { StationObservations.geoJson(it, parameter, decimalComma) }
    }

    suspend fun lightning(): LightningLayer? = get("$api/v3/lightning/layer")?.let(LightningLayer::parse)

    /** The strikes since [baseline] (unix seconds) as GeoJSON, see [LightningStrikes]. */
    suspend fun strikesSince(baseline: Long): String? =
        get("$api/v3/lightning/baseline?baseline=$baseline")?.let(LightningStrikes::geoJson)

    suspend fun motion(): MotionLayer? = get("$api/v3/motion/layer")?.let(MotionLayer::parse)

    /** The storms seen in the last [sinceSeconds] inside [bbox] (west, south, east, north), as map GeoJSON. */
    suspend fun storms(bbox: DoubleArray, nowSeconds: Long, sinceSeconds: Long = 60 * 60): String? {
        val box = bbox.joinToString(",") { fixed(it, 2) }
        val since = Instant.fromEpochSeconds(nowSeconds - sinceSeconds).toString()
        return get("$data/storms?bbox=$box&since=$since")?.let { OverlayGeoJson.storms(it, nowSeconds) }
    }

    suspend fun mesocyclones(): String? = get("$data/mesocyclones/all/")?.let(OverlayGeoJson::mesocyclones)

    /** The rain forecast for one place, at the default threshold of [RainForecast.DEFAULT_THRESHOLD] dBZ. */
    suspend fun forecast(lat: Double, lon: Double, threshold: Double = RainForecast.DEFAULT_THRESHOLD): RainForecast? =
        get("$api/v3/radar/timeseries?lat=${fixed(lat, 4)}&lon=${fixed(lon, 4)}&threshold=${fixed(threshold, 0)}&lang=en&details=true")
            ?.let { RainForecast.fromTimeseries(it, threshold) }

    /**
     * A widget's map: PNG bytes of the radar around [lat], [lon], or null on any failure
     * or when the image is larger than [WidgetMap.MAX_BYTES].
     */
    suspend fun mapPreview(lat: Double, lon: Double, zoom: Double, wide: Boolean, palette: String): ByteArray? = try {
        val response = client.get(WidgetMap.url(api, lat, lon, zoom, wide, palette))
        val length = response.contentLength()
        if (!response.status.isSuccess() || (length != null && length > WidgetMap.MAX_BYTES)) null
        else response.readRawBytes().takeIf { it.isNotEmpty() && it.size <= WidgetMap.MAX_BYTES }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun get(url: String): String? = try {
        val response = client.get(url)
        if (response.status.isSuccess()) response.bodyAsText() else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    internal companion object {
        /** [value] with [decimals] places and a dot, whatever the locale. */
        fun fixed(value: Double, decimals: Int): String {
            var scale = 1L
            repeat(decimals) { scale *= 10 }
            val scaled = (abs(value) * scale).roundToLong()
            val sign = if (value < 0 && scaled != 0L) "-" else ""
            if (decimals == 0) return "$sign$scaled"
            val fraction = (scaled % scale).toString().padStart(decimals, '0')
            return "$sign${scaled / scale}.$fraction"
        }
    }
}
