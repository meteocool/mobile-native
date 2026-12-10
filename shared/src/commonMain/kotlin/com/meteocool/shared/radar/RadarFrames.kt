package com.meteocool.shared.radar

import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.asObjectOrNull
import com.meteocool.shared.long
import com.meteocool.shared.obj
import com.meteocool.shared.parseJsonOrNull
import com.meteocool.shared.string
import kotlinx.serialization.json.JsonObject

/** One radar frame the map can draw: its step on the five-minute grid, and the tiles that show it. */
data class RadarFrame(
    /** The frame's step, unix seconds, as the sheet's player counts. */
    val step: Long,
    val tileId: String,
    /** When the radars measured it, unix seconds; a nowcast's is the observation it started from. */
    val upstreamTime: Long,
    val forecast: Boolean,
    /**
     * More tiles drawn with this frame, under it: the national networks' composites
     * at the same step, which make up the `hx` product beside DWD's own. Empty for every other product.
     */
    val networkTileIds: List<String> = emptyList(),
    /** The encoding of the tiles' bytes ([ProductKind.encoding]). */
    val encoding: String = RadarLut.ENCODING,
    /** Which tiles exist, by tile id, for [tileId] and each of [networkTileIds] that publishes an index. */
    val indexes: Map<String, TileIndex> = emptyMap(),
    /** The network each of [networkTileIds] belongs to (`ch`, `fr`, ...), by tile id, for [NetworkCoverage]. */
    val networkCodes: Map<String, String> = emptyMap(),
) {
    /** Where the frame's tiles are: the nowcast has its own bucket, as in core's `ss.urlOf`. */
    val bucket: String get() = if (forecast) TileUrls.NOWCAST_BUCKET else TileUrls.RADAR_BUCKET
}

/**
 * The frames of `/v3/radar/timeseries?products=<product>`, oldest first.
 *
 * The observed steps are the product's own (`products.<product>`). For `hx`,
 * which the backend does not serve as one product, they are DWD's
 * observations from the timeseries' own `frames`, each with every national
 * network's composite at the same step (`networks`).
 *
 * For reflectivity products the steps after the newest observation come from
 * the timeseries' own `frames`, DWD's nowcast, which only covers Germany.
 * Echo tops and VIL have no forecast. Frames in an encoding other than the
 * product's are left out.
 */
data class RadarFrames(val frames: List<RadarFrame>) {
    /** The newest observed step, or null with none. */
    val newestObservation: Long? get() = frames.lastOrNull { !it.forecast }?.step

    /** The newest observed frame: what the map shows while the player is off. */
    val latest: RadarFrame? get() = frames.lastOrNull { !it.forecast }

    /**
     * The frame to show for [step]: the one on it, else the nearest one
     * before it, else the first. Null only with no frames at all.
     */
    fun at(step: Long): RadarFrame? = frames.lastOrNull { it.step <= step } ?: frames.firstOrNull()

    /**
     * The step of the frame nearest [time], clamped to the frames' range, so a
     * touch on the forecast chart always lands on a frame the map can draw.
     * The earlier one wins a tie. Null with no frames.
     */
    fun snap(time: Long): Long? = frames.minByOrNull { kotlin.math.abs(it.step - time) }?.step

    /** Whether [time] lies within the frames, so the map can draw it. */
    fun covers(time: Long): Boolean {
        val first = frames.firstOrNull()?.step ?: return false
        return time in first..frames.last().step
    }

    companion object {
        val EMPTY = RadarFrames(emptyList())

        fun parse(json: String): RadarFrames = parse(json, "merged")

        /** The frames of [product] ([RadarProducts]); [withForecast] false leaves the nowcast out, as in a past window. */
        fun parse(json: String, product: String, withForecast: Boolean = true): RadarFrames {
            val root = parseJsonOrNull(json).asObjectOrNull() ?: return EMPTY
            val info = RadarProducts.of(product)
            val observed = if (info.id == RadarProducts.HX) {
                val networks = root.obj("networks")?.entries?.map { (code, frames) -> code to frameMap(frames.asObjectOrNull(), forecast = false) }.orEmpty()
                frameMap(root.obj("frames"), forecast = true)
                    .filterValues { !it.forecast }
                    .mapValues { (step, frame) ->
                        // A network with no frame on this very step is left out, as core hides it.
                        val atStep = networks.mapNotNull { (code, frames) -> frames[step]?.let { code to it } }
                        frame.copy(
                            networkTileIds = atStep.map { it.second.tileId },
                            indexes = atStep.fold(frame.indexes) { acc, (_, f) -> acc + f.indexes },
                            networkCodes = atStep.associate { (code, f) -> f.tileId to code },
                        )
                    }
            } else {
                frameMap(root.obj("products")?.obj(info.id), forecast = false, encoding = info.kind.encoding)
            }
            val newest = observed.keys.maxOrNull()
            val forecast = if (!withForecast || info.kind != ProductKind.REFLECTIVITY) emptyMap() else {
                frameMap(root.obj("frames"), forecast = true)
                    .filterValues { it.forecast }
                    .filterKeys { newest == null || it > newest }
            }
            return RadarFrames((observed + forecast).values.sortedBy { it.step })
        }

        private fun frameMap(
            frames: JsonObject?,
            forecast: Boolean,
            encoding: String = RadarLut.ENCODING,
        ): Map<Long, RadarFrame> {
            frames ?: return emptyMap()
            return frames.entries.mapNotNull { (key, value) ->
                val step = key.toLongOrNull() ?: return@mapNotNull null
                val frame = value.asObjectOrNull() ?: return@mapNotNull null
                val values = frame.obj("values")
                val tileId = values?.string("tile_id") ?: frame.string("tile_id") ?: return@mapNotNull null
                if (values?.string("encoding") != encoding) return@mapNotNull null
                val source = frame.string("source")
                // In the timeseries' own frames, observations are DWD's alone; only its nowcast is wanted there.
                val isForecast = forecast && source != null && source != "observation"
                val index = TileIndex.parse(frame.obj("tiles"))
                step to RadarFrame(
                    step, tileId, frame.long("upstream_time") ?: step, isForecast, encoding = encoding,
                    indexes = if (index == null) emptyMap() else mapOf(tileId to index),
                )
            }.toMap()
        }
    }
}
