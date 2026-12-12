package com.meteocool.shared.radar

/** A tile's address: zoom, column, and row counted from the south (TMS), as the tile URLs number them. */
data class TileAddress(val z: Int, val x: Int, val tmsY: Int) {
    /** The tile at zoom [z] that contains this one; this one itself when [z] is its own. */
    fun ancestor(z: Int): TileAddress {
        require(z <= this.z) { "z$z is not above z${this.z}" }
        val shift = this.z - z
        return TileAddress(z, x shr shift, tmsY shr shift)
    }
}

/**
 * One input's share of a composed tile: its tile at [from] (the tile's own address, or its ancestor at the input's
 * max zoom), cut to [shape], which is shaped at the composed tile's zoom.
 */
data class Part(val input: FrameInput, val from: TileAddress, val shape: TileCut.Shape)

/** What the composed tile at [at] is made of: [parts] in plan order, the first drawn lowest. */
data class TileRecipe(val palette: String, val at: TileAddress, val parts: List<Part>) {
    /**
     * The composed tile's cache key: the composer's version, [palette], the address, and per part its tile id, the
     * zoom it is read at and the cut pieces that cross this tile. Parts and pieces that don't touch the tile are not
     * in it, so a network that turns up late changes only the keys of the tiles it touches. The frame's max zoom is
     * not in it either: a tile is the same whichever zoom the frame stops at.
     *
     * The key names every part, also one whose tile didn't arrive (a failed download, passed to
     * [FrameComposer.composeAll] as null). A tile composed without one of its parts is therefore never cached under
     * it: the map's store keeps such a tile only for a minute, so the missing part is asked for again.
     */
    val key: String by lazy {
        buildString {
            append(VERSION).append('/').append(palette).append('/')
            append(at.z).append('/').append(at.x).append('/').append(at.tmsY)
            parts.forEach { part ->
                append('/').append(part.input.tileId).append('@').append(part.from.z)
                (part.shape as? TileCut.Shape.Crossed)?.pieces?.forEach { append(':').append(it.key) }
            }
        }
    }

    /**
     * One part, at this very address, and nothing cut: the downloaded tile is the composed one, only coloured
     * ([RadarPng.colour]). Every forecast tile and every single-network product's tile is one.
     */
    val passThrough: Boolean
        get() = parts.size == 1 && parts[0].from == at && parts[0].shape == TileCut.Shape.Settled(TileMask.Whole, TileMask.Whole)

    companion object {
        /** The composer's version in [key]; raise it when composing changes what comes out. */
        const val VERSION = "c2"
    }
}
