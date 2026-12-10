package com.meteocool.app.map

import com.meteocool.shared.radar.TileIndex
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MapResourcesTest {
    private val base = "https://assets.example/meteoradar"

    // z5: one tile, x 10, TMS y 20.
    private val resources = MapResources(HttpClient(MockEngine { respondError(HttpStatusCode.NotFound) })).apply {
        register("t", TileIndex(mapOf(5 to TileIndex.Rows(10, 20, 2, 1, "gA=="))))
    }

    @Test
    fun `a tile the index has is asked for`() {
        assertTrue(resources.exists("$base/t/5/10/20.png"))
        assertTrue(resources.exists("$base/t/5/10/20.png?mc_palette=classic"))
    }

    @Test
    fun `a tile the index rules out is not`() {
        assertFalse(resources.exists("$base/t/5/11/20.png"))
        assertFalse(resources.exists("$base/t/5/40/40.png?mc_palette=classic"))
    }

    @Test
    fun `anything the index can't answer is asked for`() {
        // Too few segments.
        assertTrue(resources.exists("t/5/11"))
        // z, x or y not a number.
        assertTrue(resources.exists("$base/t/z/11/20.png"))
        assertTrue(resources.exists("$base/t/5/x/20.png"))
        assertTrue(resources.exists("$base/t/5/11/y.png"))
        // A tile id with no index registered.
        assertTrue(resources.exists("$base/other/5/11/20.png"))
        // A zoom the index has no level for.
        assertTrue(resources.exists("$base/t/9/11/20.png"))
    }
}
