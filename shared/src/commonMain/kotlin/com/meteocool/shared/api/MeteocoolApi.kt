package com.meteocool.shared.api

import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.overlays.OverlayGeoJson
import com.meteocool.shared.radar.RadarFrames
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.Instant

/**
 * The read-only meteocool endpoints the native map draws from. Every call
 * returns null on any failure: the map keeps what it has and asks again on
 * its next round.
 */
class MeteocoolApi(
    private val client: HttpClient,
    private val api: String = "https://api.meteocool.com",
    private val data: String = "https://data.meteocool.com",
) {
    suspend fun radarFrames(): RadarFrames? =
        get("$api/v3/radar/timeseries?products=merged")?.let(RadarFrames::parse)

    suspend fun lightning(): LightningLayer? = get("$api/v3/lightning/layer")?.let(LightningLayer::parse)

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
