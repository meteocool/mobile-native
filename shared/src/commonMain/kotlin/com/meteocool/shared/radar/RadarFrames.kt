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
     * More tiles drawn with this frame, under it: the national networks' composites, which make up the `hx`
     * product beside DWD's own. Each is the network's newest step at or before this one, at most
     * [RadarFrames.NETWORK_LAG] older; on a forecast frame that is the network's own nowcast. Empty for every
     * other product.
     */
    val networkTileIds: List<String> = emptyList(),
    /** The encoding of the tiles' bytes ([ProductKind.encoding]). */
    val encoding: String = RadarLut.ENCODING,
    /** Which tiles exist, by tile id, for [tileId] and each of [networkTileIds] that publishes an index. */
    val indexes: Map<String, TileIndex> = emptyMap(),
    /** The network each of [networkTileIds] belongs to (`ch`, `fr`, ...), by tile id, for [NetworkCoverage]. */
    val networkCodes: Map<String, String> = emptyMap(),
    /** The bucket of each of [networkTileIds] that is not in [TileUrls.RADAR_BUCKET] (a network's nowcast), by tile id. */
    val networkBuckets: Map<String, String> = emptyMap(),
) {
    /** Where the frame's tiles are: the nowcast has its own bucket, as in core's `ss.urlOf`. */
    val bucket: String get() = if (forecast) TileUrls.NOWCAST_BUCKET else TileUrls.RADAR_BUCKET

    /** Where [tileId]'s tiles are: the frame's own or one of [networkTileIds]. */
    fun bucketOf(tileId: String): String =
        if (tileId == this.tileId) bucket else networkBuckets[tileId] ?: TileUrls.RADAR_BUCKET
}

/**
 * The frames of `/v3/radar/timeseries?products=<product>`, oldest first.
 *
 * The observed steps are the product's own (`products.<product>`). For `hx`,
 * which the backend does not serve as one product, they are DWD's
 * observations from the timeseries' own `frames`, each with every national
 * network's composite (`networks`) at that step, or at the network's newest
 * step before it within [NETWORK_LAG].
 *
 * For reflectivity products the steps after the newest observation come from
 * the timeseries' own `frames`, DWD's nowcast, which only covers Germany. For
 * `hx` each of them also carries every network's own nowcast
 * (`products.nowcast_<code>`, asked for with `products=nowcast`, in
 * [TileUrls.NOWCAST_BUCKET]) the same way. Echo tops and VIL have no
 * forecast. Frames in an encoding other than the product's are left out.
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
            val hx = info.id == RadarProducts.HX
            val networks = if (!hx) emptyList() else root.obj("networks")?.entries?.map { (code, frames) ->
                Network(code, frameMap(frames.asObjectOrNull(), forecast = false))
            }.orEmpty()
            val observed = if (hx) {
                frameMap(root.obj("frames"), forecast = true)
                    .filterValues { !it.forecast }
                    .mapValues { (step, frame) -> frame.withNetworks(networks.mapNotNull { it.at(step) }) }
            } else {
                frameMap(root.obj("products")?.obj(info.id), forecast = false, encoding = info.kind.encoding)
            }
            val newest = observed.keys.maxOrNull()
            val forecast = if (!withForecast || info.kind != ProductKind.REFLECTIVITY) emptyMap() else {
                // A network's nowcast continues its observations; where its run starts later, they fill the gap.
                val nowcasts = networks.map { network ->
                    val run = frameMap(root.obj("products")?.obj("$NOWCAST_PREFIX${network.code}"), forecast = true)
                    val last = network.steps.keys.maxOrNull()
                    network.copy(
                        steps = network.steps + run.filterKeys { last == null || it > last },
                        nowcastSteps = run.keys.filter { last == null || it > last }.toSet(),
                    )
                }
                frameMap(root.obj("frames"), forecast = true)
                    .filterValues { it.forecast }
                    .filterKeys { newest == null || it > newest }
                    .mapValues { (step, frame) -> if (hx) frame.withNetworks(nowcasts.mapNotNull { it.at(step) }) else frame }
            }
            return RadarFrames((observed + forecast).values.sortedBy { it.step })
        }

        /**
         * How much older than a frame a network's step may be and still draw with it: two five-minute steps.
         * The networks' nowcast runs start up to ten minutes apart (Denmark's ten minutes before Ireland's),
         * so a run that started earlier also ends earlier; and a network's observation often arrives a poll
         * after DWD's. A composite older than that would visibly lag the DWD field beside it, so it is left out.
         */
        const val NETWORK_LAG = 600L

        private const val NOWCAST_PREFIX = "nowcast_"

        /** One network's steps; [nowcastSteps] are those from its nowcast, whose tiles are in [TileUrls.NOWCAST_BUCKET]. */
        private data class Network(val code: String, val steps: Map<Long, RadarFrame>, val nowcastSteps: Set<Long> = emptySet()) {
            private val sorted = steps.keys.sorted()

            /** The network's newest step at or before [step], within [NETWORK_LAG], or null. */
            fun at(step: Long): Attached? {
                val found = sorted.lastOrNull { it <= step }?.takeIf { step - it <= NETWORK_LAG } ?: return null
                return Attached(code, steps.getValue(found), if (found in nowcastSteps) TileUrls.NOWCAST_BUCKET else null)
            }
        }

        private data class Attached(val code: String, val frame: RadarFrame, val bucket: String?)

        private fun RadarFrame.withNetworks(attached: List<Attached>) = copy(
            networkTileIds = attached.map { it.frame.tileId },
            indexes = attached.fold(indexes) { acc, it -> acc + it.frame.indexes },
            networkCodes = attached.associate { it.frame.tileId to it.code },
            networkBuckets = attached.mapNotNull { a -> a.bucket?.let { a.frame.tileId to it } }.toMap(),
        )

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
