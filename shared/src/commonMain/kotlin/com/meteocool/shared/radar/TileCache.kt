package com.meteocool.shared.radar

/**
 * Coloured radar tiles by URL, least recently used first out once they pass [maxBytes], each counted as [costOf]
 * says (its size, unless told otherwise). A tile id's tiles never change, so an entry is never stale. Not
 * thread-safe: the caller locks.
 */
class TileCache(
    private val maxBytes: Int,
    private val costOf: (url: String, tile: ByteArray) -> Int = { _, tile -> tile.size },
) {
    private val entries = LinkedHashMap<String, ByteArray>()
    var bytes: Int = 0
        private set

    val size: Int get() = entries.size

    /** The tile, now the most recently used, or null. */
    fun hit(url: String): ByteArray? {
        val tile = entries.remove(url) ?: return null
        entries[url] = tile
        return tile
    }

    /** Whether the tile is kept, without counting it as used. */
    operator fun contains(url: String): Boolean = url in entries

    fun put(url: String, tile: ByteArray) {
        val cost = costOf(url, tile)
        if (cost > maxBytes) return
        entries.remove(url)?.let { bytes -= costOf(url, it) }
        entries[url] = tile
        bytes += cost
        while (bytes > maxBytes) {
            val oldest = entries.keys.first()
            bytes -= costOf(oldest, entries.remove(oldest)!!)
        }
    }
}
