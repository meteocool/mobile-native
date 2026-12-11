package com.meteocool.shared

import com.meteocool.shared.radar.TileCache
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TileCacheTest {
    @Test
    fun dropsTheLeastRecentlyUsedPastItsBudget() {
        val cache = TileCache(maxBytes = 30)
        cache.put("a", ByteArray(10))
        cache.put("b", ByteArray(10))
        cache.put("c", ByteArray(10))
        assertNotNull(cache.hit("a"))
        cache.put("d", ByteArray(10))

        assertNull(cache.hit("b"), "b was used least recently")
        assertNotNull(cache.hit("a"))
        assertNotNull(cache.hit("c"))
        assertNotNull(cache.hit("d"))
        assertEquals(30, cache.bytes)
    }

    @Test
    fun replacingATileCountsItOnce() {
        val cache = TileCache(maxBytes = 100)
        cache.put("a", ByteArray(10))
        cache.put("a", ByteArray(20))
        assertEquals(20, cache.bytes)
        assertEquals(1, cache.size)
    }

    @Test
    fun aTileBiggerThanTheBudgetIsNotKept() {
        val cache = TileCache(maxBytes = 10)
        cache.put("a", ByteArray(5))
        cache.put("big", ByteArray(11))
        assertNull(cache.hit("big"))
        assertNotNull(cache.hit("a"))
    }

    @Test
    fun containsDoesNotRefreshATile() {
        val cache = TileCache(maxBytes = 20)
        cache.put("a", ByteArray(10))
        cache.put("b", ByteArray(10))
        assertTrue("a" in cache)
        cache.put("c", ByteArray(10))
        assertFalse("a" in cache, "a is still the least recently used")
    }

    @Test
    fun countsEachTileAsItsCostSays() {
        val cache = TileCache(maxBytes = 30) { url, tile -> tile.size + url.length + 4 }
        cache.put("a", ByteArray(0))
        cache.put("b", ByteArray(0))
        assertEquals(10, cache.bytes, "empty tiles cost their key and the constant")
        cache.put("c", ByteArray(20))
        assertEquals(30, cache.bytes, "b and c")
        assertNull(cache.hit("a"), "pushed out by c")
        assertNotNull(cache.hit("b"))
    }
}
