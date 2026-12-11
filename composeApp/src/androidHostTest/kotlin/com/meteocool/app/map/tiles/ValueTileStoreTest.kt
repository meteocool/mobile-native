package com.meteocool.app.map.tiles

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.maplibre.compose.resource.MapResourceError
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ValueTileStoreTest {
    private val tile = "https://assets.example/meteoradar/t/5/10/20.png"
    private val body = byteArrayOf(1, 2, 3)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun close() = scope.cancel()

    /**
     * A server whose requests wait until [release] and then answer [status] (with [body] when it is 200), counting
     * requests and cancellations. The first [failures] requests throw instead, as a connection that fails.
     */
    private inner class GatedServer(private val failures: Int = 0, private val status: HttpStatusCode = HttpStatusCode.OK) {
        val calls = AtomicInteger()
        val cancelled = AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val cancelledOnce = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        val store = ValueTileStore(
            HttpClient(
                MockEngine {
                    if (calls.incrementAndGet() <= failures) throw IOException("connection reset")
                    started.complete(Unit)
                    try {
                        release.await()
                    } catch (e: CancellationException) {
                        cancelled.incrementAndGet()
                        cancelledOnce.complete(Unit)
                        throw e
                    }
                    if (status == HttpStatusCode.OK) respond(body, status) else respondError(status)
                },
            ),
            scope,
        )
    }

    @Test
    fun `a tile fetched once is a hit after`() = runBlocking {
        val server = GatedServer().apply { release.complete(Unit) }
        assertNull(server.store.cached(tile))
        val first = assertIs<ValueTileStore.Result.Bytes>(withTimeout(5.seconds) { server.store.get(tile, preload = false) })
        assertContentEquals(body, first.bytes)
        assertContentEquals(body, server.store.cached(tile))
        val second = assertIs<ValueTileStore.Result.Bytes>(server.store.get(tile, preload = false))
        assertContentEquals(body, second.bytes)
        assertEquals(1, server.calls.get())
    }

    @Test
    fun `a tile the server lacks is missing for a minute and not kept`() = runBlocking {
        val server = GatedServer(status = HttpStatusCode.NotFound).apply { release.complete(Unit) }
        val before = Clock.System.now()
        val got = assertIs<ValueTileStore.Result.Missing>(withTimeout(5.seconds) { server.store.get(tile, preload = false) })
        assertTrue(got.expires >= before + ValueTileStore.MISSING_LIFETIME && got.expires <= Clock.System.now() + 1.minutes)
        assertNull(server.store.cached(tile))
        // Asked again, it is asked of the server again: it may have been uploaded since.
        assertIs<ValueTileStore.Result.Missing>(server.store.get(tile, preload = false))
        assertEquals(2, server.calls.get())
    }

    @Test
    fun `a forbidden tile is missing too`() = runBlocking {
        val server = GatedServer(status = HttpStatusCode.Forbidden).apply { release.complete(Unit) }
        assertIs<ValueTileStore.Result.Missing>(withTimeout(5.seconds) { server.store.get(tile, preload = false) })
        Unit
    }

    @Test
    fun `a server error fails the tile at once`() = runBlocking {
        val server = GatedServer(status = HttpStatusCode.InternalServerError).apply { release.complete(Unit) }
        val got = assertIs<ValueTileStore.Result.Failed>(withTimeout(5.seconds) { server.store.get(tile, preload = false) })
        assertEquals(MapResourceError.Server, got.reason)
        assertEquals(1, server.calls.get())
    }

    @Test
    fun `two callers of one tile share one fetch`() = runBlocking {
        val server = GatedServer()
        val a = async(start = CoroutineStart.UNDISPATCHED) { server.store.get(tile, preload = false) }
        val b = async(start = CoroutineStart.UNDISPATCHED) { server.store.get(tile, preload = true) }
        withTimeout(5.seconds) { server.started.await() }
        assertTrue(server.store.busy(setOf("t")))
        assertFalse(server.store.busy(setOf("other")))
        server.release.complete(Unit)
        assertIs<ValueTileStore.Result.Bytes>(withTimeout(5.seconds) { a.await() })
        assertIs<ValueTileStore.Result.Bytes>(withTimeout(5.seconds) { b.await() })
        assertEquals(1, server.calls.get())
    }

    @Test
    fun `a tile nobody waits for any more is not fetched on`() = runBlocking {
        val server = GatedServer()
        val load = launch(start = CoroutineStart.UNDISPATCHED) { server.store.get(tile, preload = false) }
        withTimeout(5.seconds) { server.started.await() }
        load.cancelAndJoin()

        withTimeout(5.seconds) { server.cancelledOnce.await() }
        withTimeout(5.seconds) { server.store.awaitSettled(listOf("t")) }
        assertEquals(1, server.cancelled.get())
    }

    @Test
    fun `a tile one of two waiters leaves keeps being fetched for the other`() = runBlocking {
        val server = GatedServer()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { server.store.get(tile, preload = false) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { server.store.get(tile, preload = false) }
        withTimeout(5.seconds) { server.started.await() }
        // The first waiter is gone once this returns; had that cancelled the fetch, the second's await would throw.
        first.cancelAndJoin()
        server.release.complete(Unit)

        assertIs<ValueTileStore.Result.Bytes>(withTimeout(5.seconds) { second.await() })
        assertEquals(1, server.calls.get())
        assertEquals(0, server.cancelled.get())
    }

    @Test
    fun `a tile both waiters leave is cancelled once`() = runBlocking {
        val server = GatedServer()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { server.store.get(tile, preload = false) }
        val second = launch(start = CoroutineStart.UNDISPATCHED) { server.store.get(tile, preload = false) }
        withTimeout(5.seconds) { server.started.await() }
        first.cancelAndJoin()
        second.cancelAndJoin()

        withTimeout(5.seconds) { server.cancelledOnce.await() }
        withTimeout(5.seconds) { server.store.awaitSettled(listOf("t")) }
        assertEquals(1, server.calls.get())
        assertEquals(1, server.cancelled.get())
    }

    @Test
    fun `a tile asked for again after a cancel is fetched afresh`() = runBlocking {
        val server = GatedServer()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { server.store.get(tile, preload = false) }
        withTimeout(5.seconds) { server.started.await() }
        first.cancelAndJoin()
        withTimeout(5.seconds) { server.cancelledOnce.await() }

        server.release.complete(Unit)
        assertIs<ValueTileStore.Result.Bytes>(withTimeout(5.seconds) { server.store.get(tile, preload = false) })
        assertEquals(2, server.calls.get())
    }

    @Test
    fun `a fetch a preload started runs on when the preload gives up`() = runBlocking {
        val server = GatedServer()
        val preload = launch(start = CoroutineStart.UNDISPATCHED) { server.store.get(tile, preload = true) }
        withTimeout(5.seconds) { server.started.await() }
        // Its time limit ran out, or playback paused.
        preload.cancelAndJoin()
        assertTrue(server.store.busy(setOf("t")))

        // The map asks a moment later and joins the download under way.
        val map = async(start = CoroutineStart.UNDISPATCHED) { server.store.get(tile, preload = false) }
        server.release.complete(Unit)
        assertIs<ValueTileStore.Result.Bytes>(withTimeout(5.seconds) { map.await() })
        assertEquals(1, server.calls.get())
        assertEquals(0, server.cancelled.get())
    }

    @Test
    fun `a fetch a preload joined is not cancelled when the map leaves`() = runBlocking {
        val server = GatedServer()
        val map = launch(start = CoroutineStart.UNDISPATCHED) { server.store.get(tile, preload = false) }
        val preload = launch(start = CoroutineStart.UNDISPATCHED) { server.store.get(tile, preload = true) }
        withTimeout(5.seconds) { server.started.await() }
        map.cancelAndJoin()
        preload.cancelAndJoin()

        server.release.complete(Unit)
        withTimeout(5.seconds) { server.store.awaitSettled(listOf("t")) }
        assertContentEquals(body, server.store.cached(tile))
        assertEquals(0, server.cancelled.get())
    }

    @Test
    fun `a request that fails to connect is tried again`() = runBlocking {
        val server = GatedServer(failures = 2).apply { release.complete(Unit) }
        assertIs<ValueTileStore.Result.Bytes>(withTimeout(5.seconds) { server.store.get(tile, preload = false) })
        assertEquals(3, server.calls.get())
    }

    @Test
    fun `a request that keeps failing to connect fails in the end`() = runBlocking {
        val server = GatedServer(failures = 3)
        val got = assertIs<ValueTileStore.Result.Failed>(withTimeout(5.seconds) { server.store.get(tile, preload = false) })
        assertEquals(MapResourceError.Connection, got.reason)
        assertEquals(3, server.calls.get())
    }

    @Test
    fun `the place of an upstream URL`() {
        assertEquals("t" to Triple(5, 10, 20), ValueTileStore.placeOf(tile))
        assertEquals("t" to Triple(5, 10, 20), ValueTileStore.placeOf("$tile?x=1"))
        assertNull(ValueTileStore.placeOf("t/5/10"))
        assertEquals("", ValueTileStore.tileIdOf("https://assets.example/t/z/10/20.png"))
    }
}
