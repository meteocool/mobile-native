package com.meteocool.shared

import com.meteocool.shared.radar.TileIndex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TileIndexTest {

    // z5: a 3 x 2 rectangle at x 10, TMS y 20. 0xA4 = 1010 0100: bits 0, 2 and 5 are set.
    private val tiles = Json.parseToJsonElement(
        """
        {
          "5": {"x": 10, "y": 20, "w": 3, "h": 2, "bits": "pA=="},
          "3": {"x": 2, "y": 5, "w": 1, "h": 1, "bits": "gA=="},
          "junk": {"x": 1},
          "4": {"x": 1}
        }
        """.trimIndent(),
    ).jsonObject

    @Test
    fun `bits are row major from the rectangle's corner most significant first`() {
        val index = assertNotNull(TileIndex.parse(tiles))
        assertTrue(index.has(5, 10, 20))
        assertFalse(index.has(5, 11, 20))
        assertTrue(index.has(5, 12, 20))
        assertFalse(index.has(5, 10, 21))
        assertFalse(index.has(5, 11, 21))
        assertTrue(index.has(5, 12, 21))
    }

    @Test
    fun `tiles outside the rectangle do not exist`() {
        val index = assertNotNull(TileIndex.parse(tiles))
        assertFalse(index.has(5, 9, 20))
        assertFalse(index.has(5, 13, 20))
        assertFalse(index.has(5, 10, 22))
        assertFalse(index.has(3, 3, 5))
    }

    @Test
    fun `a zoom the index says nothing about has to be asked for`() {
        val index = assertNotNull(TileIndex.parse(tiles))
        assertTrue(index.has(9, 0, 0))
        assertTrue(index.has(4, 0, 0))
    }

    @Test
    fun `levels without a complete rectangle are left out`() {
        val index = assertNotNull(TileIndex.parse(tiles))
        assertEquals(setOf(3, 5), index.levels.keys)
        assertEquals(3, index.minZoom)
        assertEquals(5, index.maxZoom)
    }

    @Test
    fun `no tiles object or no usable level is no index`() {
        assertNull(TileIndex.parse(null))
        assertNull(TileIndex.parse(Json.parseToJsonElement("""{"5": {"x": 1}}""").jsonObject))
    }

    @Test
    fun `bits that can't be read rule nothing out`() {
        val broken = TileIndex(mapOf(5 to TileIndex.Rows(0, 0, 2, 2, "not base64!")))
        assertTrue(broken.has(5, 0, 0))
        assertTrue(broken.has(5, 1, 1))
        // 3 x 3 needs 9 bits; one byte has 8.
        val short = TileIndex(mapOf(5 to TileIndex.Rows(0, 0, 3, 3, "AA==")))
        assertTrue(short.has(5, 2, 2))
        // Outside the rectangle is still out.
        assertFalse(broken.has(5, 2, 0))
    }

    @Test
    fun `the bounds are the deepest level's rectangle`() {
        // z1, the whole eastern hemisphere north of the equator: x 1, TMS y 1.
        val index = TileIndex(mapOf(
            0 to TileIndex.Rows(0, 0, 1, 1, "gA=="),
            1 to TileIndex.Rows(1, 1, 1, 1, "gA=="),
        ))
        val bounds = assertNotNull(index.bounds())
        assertEquals(0.0, bounds.west, 1e-9)
        assertEquals(180.0, bounds.east, 1e-9)
        assertEquals(0.0, bounds.south, 1e-9)
        assertTrue(abs(bounds.north - 85.0511) < 1e-3, "north ${bounds.north}")
        assertNull(TileIndex(emptyMap()).bounds())
    }
}
