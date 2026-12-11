package com.meteocool.shared.radar

/**
 * One tile set a composed frame is made from: the frame's own (DWD) tiles or one national network's, with the cut
 * [RadarLayerPlan] gives it. [code] is the network's, null for the frame's own tiles. [maxZoom] is the deepest zoom
 * its tiles are read at; a deeper composed tile reads the ancestor there and enlarges it.
 */
data class FrameInput(
    val tileId: String,
    val bucket: String,
    val code: String?,
    val index: TileIndex?,
    val maxZoom: Int,
    val cut: TileCut?,
)

/**
 * A radar frame as one tile source: [inputs] in plan order (DWD first, then the networks), composed per tile by
 * [FrameComposer]. Not drawn by the map yet; L1.3 mounts one source per [signature].
 */
data class ComposedFrame(
    val step: Long,
    val forecast: Boolean,
    val palette: String,
    val inputs: List<FrameInput>,
    val minZoom: Int,
    val maxZoom: Int,
) {
    /**
     * Names the frame's source: [palette], [maxZoom] and a hash over the ordered inputs (tile id, cut and the zoom
     * each is read to). It changes when any input does, because the map can't be told that a source's tiles changed.
     */
    val signature: String by lazy {
        val inputs = inputs.joinToString(";") { "${it.tileId}|${it.cut?.param.orEmpty()}|${it.maxZoom}" }
        "$palette-z$maxZoom-${fnv1a(inputs).toULong().toString(16)}"
    }

    /**
     * What tile [z]/[x]/[tmsY] (TMS rows) is made of, or null when nothing draws there (no request is needed).
     * An input is left out when its index lacks the tile it would be read from, when its keep box misses the tile,
     * or when its cut takes all of the tile. Each cut is shaped at this tile's own zoom, also for an ancestor.
     */
    fun recipe(z: Int, x: Int, tmsY: Int): TileRecipe? {
        if (z < minZoom || z > maxZoom) return null
        val at = TileAddress(z, x, tmsY)
        val parts = inputs.mapNotNull { input ->
            val from = at.ancestor(minOf(z, input.maxZoom))
            val index = input.index
            if (index != null && (index.minZoom?.let { from.z < it } == true || !index.has(from.z, from.x, from.tmsY))) {
                return@mapNotNull null
            }
            if (!NetworkCoverage.keeps(NetworkCoverage.keep(input.code), z, x, tmsY)) return@mapNotNull null
            val shape = input.cut?.shape(z, x, tmsY) ?: WHOLE
            if (shape == EMPTY) null else Part(input, from, shape)
        }
        return if (parts.isEmpty()) null else TileRecipe(palette, at, parts)
    }

    private companion object {
        val WHOLE = TileCut.Shape.Settled(TileMask.Whole)
        val EMPTY = TileCut.Shape.Settled(TileMask.Empty)

        /** 64-bit FNV-1a over the string's UTF-16 units: stable on every platform, unlike [String.hashCode]'s width. */
        fun fnv1a(text: String): Long {
            var hash = -0x340d631b7bdddcdbL
            for (c in text) {
                hash = hash xor c.code.toLong()
                hash *= 0x100000001b3L
            }
            return hash
        }
    }
}

object FramePlan {
    /**
     * The deepest zoom a frame is composed at during playback; deeper, the map enlarges the z7 tiles. One constant
     * so that it can become a setting later (L2).
     */
    const val PLAYBACK_MAX_ZOOM = 7

    /** How deep an input without an index or a cap is read: the observations are tiled to z9. */
    private const val UNINDEXED_MAX_ZOOM = 9

    /**
     * [frame] as a composed frame. Which networks draw, their caps and DWD's holes come from
     * [RadarLayerPlan.layers], as for the per-network layers, so the rules stay in one place. [maxZoom], when given,
     * caps the frame and every input (for playback, [PLAYBACK_MAX_ZOOM]).
     */
    fun of(
        frame: RadarFrame,
        palette: String,
        capNetworks: Boolean = false,
        networksInView: Set<String>? = null,
        maxZoom: Int? = null,
    ): ComposedFrame {
        val layers = RadarLayerPlan.layers(listOf(frame), frame, palette, capNetworks = capNetworks, networksInView = networksInView)
        val inputs = layers.map { layer ->
            val deepest = layer.maxZoom ?: UNINDEXED_MAX_ZOOM
            FrameInput(
                tileId = layer.tileId,
                bucket = layer.bucket,
                code = frame.networkCodes[layer.tileId],
                index = layer.index,
                maxZoom = if (maxZoom == null) deepest else minOf(deepest, maxZoom),
                cut = layer.cut,
            )
        }
        return ComposedFrame(
            step = frame.step,
            forecast = frame.forecast,
            palette = RadarProducts.paletteFor(frame.encoding, palette),
            inputs = inputs,
            // An input without an index, or whose index names no min zoom, may have tiles at any zoom: DWD's from z0.
            minZoom = inputs.minOfOrNull { it.index?.minZoom ?: 0 } ?: 0,
            maxZoom = maxZoom ?: inputs.maxOfOrNull { it.maxZoom } ?: UNINDEXED_MAX_ZOOM,
        )
    }
}
