package com.meteocool.app.map

import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.TileIndex
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.maplibre.compose.resource.MapResourceLoad
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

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

    private val tile = TileUrls.radar("t", "classic", "meteoradar").replace("{z}", "5").replace("{x}", "10").replace("{y}", "20")

    @Test
    fun `a tile nobody waits for any more is not fetched on`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val tiles = MapResources(
            HttpClient(
                MockEngine {
                    started.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                },
            ),
        )

        val load = launch(start = CoroutineStart.UNDISPATCHED) { tiles.radar(tile) }
        withTimeout(5.seconds) { started.await() }
        load.cancelAndJoin()

        withTimeout(5.seconds) { cancelled.await() }
        withTimeout(5.seconds) { tiles.awaitSettled(listOf("t")) }
        tiles.close()
    }

    @Test
    fun `a tile one of two waiters leaves keeps being fetched for the other`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val cancelled = AtomicInteger()
        val calls = AtomicInteger()
        val tiles = MapResources(
            HttpClient(
                MockEngine {
                    calls.incrementAndGet()
                    started.complete(Unit)
                    try {
                        release.await()
                    } catch (e: CancellationException) {
                        cancelled.incrementAndGet()
                        throw e
                    }
                    respondError(HttpStatusCode.NotFound)
                },
            ),
        )

        val map = launch(start = CoroutineStart.UNDISPATCHED) { tiles.radar(tile) }
        val prefetch = async(start = CoroutineStart.UNDISPATCHED) { tiles.radar(tile, remember = false) }
        withTimeout(5.seconds) { started.await() }
        map.cancelAndJoin()
        delay(200)
        release.complete(Unit)

        val result = withTimeout(5.seconds) { prefetch.await() }
        assertIs<MapResourceLoad.NoContent>(result)
        assertEquals(1, calls.get())
        assertEquals(0, cancelled.get())
        tiles.close()
    }
}
