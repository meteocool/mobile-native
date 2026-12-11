package com.meteocool.app.map.tiles

import com.meteocool.shared.radar.RadarTrace
import com.meteocool.shared.radar.TileCache
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.io.IOException
import org.maplibre.compose.resource.MapResourceError
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.TimeSource

/**
 * The radar value tiles as the server sends them, by upstream URL (`.../<tileId>/<z>/<x>/<y>.png`): no palette and no
 * cut, so every colouring and every cut of a tile shares one download. A tile id's tiles never change, so what is kept
 * in the [TileCache] is never stale.
 *
 * - **One fetch per URL**, shared by everyone who asks for it while it runs.
 * - A fetch only the map waits for runs only while someone waits: when the last one leaves, it is cancelled. Zooming
 *   makes MapLibre ask for, then drop, hundreds of tiles; if those kept running they would fill the HTTP engine's few
 *   connections per host, and the tiles the map still needs would queue behind them until they time out.
 * - A fetch a preload started or joined runs to the end even when the preload gives up (its time limit, or a pause):
 *   it is for a tile the map is about to show.
 * - MapLibre keeps a failed tile and does not ask again, so a fetch that fails to connect is tried
 *   [CONNECTION_RETRIES] more times before it reports the failure.
 *
 * The fetches run in [scope]; cancelling it stops them.
 */
class ValueTileStore(
    private val client: HttpClient,
    private val scope: CoroutineScope,
    maxBytes: Int = CACHE_BYTES,
) {
    /** What [get] gives for an upstream URL. */
    sealed interface Result {
        /** The tile's bytes as downloaded; [download] says how, when this call's fetch downloaded it and tracing is on. */
        class Bytes(val bytes: ByteArray, val download: Download? = null) : Result

        /**
         * The server has no such tile (404 or 403). The radar covers only part of the world, and a frame can be
         * published before all its tiles are uploaded, so this holds only until [expires].
         */
        class Missing(val expires: Instant) : Result

        class Failed(val reason: MapResourceError, val message: String) : Result
    }

    /** How a tile was downloaded, for [RadarTrace]: the HTTP [status], and the ms to the head and to the whole body. */
    class Download(val status: Int, val headMs: Long, val bodyMs: Long)

    /** The tile at [upstream] if it is kept, now the most recently used, or null. */
    fun cached(upstream: String): ByteArray? = synchronized(lock) { cache.hit(upstream) }

    /**
     * The tile at [upstream], from the cache or the network. A [preload] fetch is never cancelled; otherwise the fetch
     * is cancelled when this call and every other one waiting for it are.
     */
    suspend fun get(upstream: String, preload: Boolean): Result {
        val fetch = synchronized(lock) {
            cache.hit(upstream)?.let { return Result.Bytes(it) }
            val running = inFlight[upstream]?.also {
                it.awaiters++
                if (preload) it.preload = true
            }
            running ?: Fetch(tileIdOf(upstream), scope.async { fetch(upstream) }, preload = preload).also { created ->
                inFlight[upstream] = created
                created.job.invokeOnCompletion { synchronized(lock) { if (inFlight[upstream] === created) inFlight.remove(upstream) } }
            }
        }
        try {
            return fetch.job.await()
        } finally {
            release(upstream, fetch)
        }
    }

    /** Whether any of [tileIds]' tiles is being fetched. */
    fun busy(tileIds: Set<String>): Boolean = synchronized(lock) { inFlight.values.any { it.tileId in tileIds } }

    /** Suspends until none of [tileIds]' tiles is being downloaded any more. */
    suspend fun awaitSettled(tileIds: Collection<String>) {
        val ids = tileIds.toSet()
        while (busy(ids)) delay(SETTLE_POLL)
    }

    /**
     * Ends one wait for [fetch]. The last one to leave cancels a fetch the map started that has not finished, and
     * takes it out of [inFlight] in the same step, so nobody can attach to a job that is being cancelled. A preloaded
     * one runs on; its completion takes it out.
     */
    private fun release(upstream: String, fetch: Fetch) = synchronized(lock) {
        fetch.awaiters--
        if (fetch.awaiters == 0 && !fetch.preload && !fetch.job.isCompleted) {
            if (inFlight[upstream] === fetch) inFlight.remove(upstream)
            fetch.job.cancel()
        }
    }

    /**
     * Fetches one tile. A request that fails to connect or times out (for instance after waiting behind others for
     * the engine's connections) is tried again after [RETRY_BACKOFF], then twice that, up to [CONNECTION_RETRIES]
     * times; only then is the tile [MapResourceError.Connection], which MapLibre keeps. Only an [IOException] counts
     * as such a failure (Ktor's connect, socket and request timeouts are IOExceptions too); anything else is no
     * reason to ask again and fails the tile at once as [MapResourceError.Server].
     */
    private suspend fun fetch(upstream: String): Result {
        repeat(CONNECTION_RETRIES) { attempt ->
            try {
                return fetchOnce(upstream)
            } catch (e: IOException) {
                delay(RETRY_BACKOFF * (attempt + 1))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return Result.Failed(MapResourceError.Server, e.message ?: upstream)
            }
        }
        return try {
            fetchOnce(upstream)
        } catch (e: IOException) {
            Result.Failed(MapResourceError.Connection, e.message ?: upstream)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Failed(MapResourceError.Server, e.message ?: upstream)
        }
    }

    /** One attempt at [fetch]; throws when the request itself fails. A tile downloaded is kept in the cache. */
    private suspend fun fetchOnce(upstream: String): Result {
        val start = if (RadarTrace.enabled) TimeSource.Monotonic.markNow() else null
        val response = client.get(upstream)
        val head = start?.elapsedNow()
        return when {
            response.status == HttpStatusCode.NotFound || response.status == HttpStatusCode.Forbidden ->
                Result.Missing(expires = Clock.System.now() + MISSING_LIFETIME)
            !response.status.isSuccess() -> Result.Failed(MapResourceError.Server, "${response.status} for $upstream")
            else -> {
                val body = response.bodyAsBytes()
                synchronized(lock) { cache.put(upstream, body) }
                val download = if (start != null && head != null) {
                    Download(response.status.value, head.inWholeMilliseconds, start.elapsedNow().inWholeMilliseconds)
                } else {
                    null
                }
                Result.Bytes(body, download)
            }
        }
    }

    /**
     * A tile being fetched, with the number of calls waiting for it, and whether a preload started or joined it (then
     * it is never cancelled). Guarded by [lock].
     */
    private class Fetch(
        val tileId: String,
        val job: Deferred<Result>,
        var preload: Boolean,
        var awaiters: Int = 1,
    )

    private val lock = SynchronizedObject()
    private val cache = TileCache(maxBytes)
    private val inFlight = HashMap<String, Fetch>()

    companion object {
        /** Downloaded bytes, a past Germany frame being 316–382 kB: about 20 frames. */
        const val CACHE_BYTES = 8 * 1024 * 1024
        const val CONNECTION_RETRIES = 2
        val RETRY_BACKOFF = 300.milliseconds
        val SETTLE_POLL = 50.milliseconds

        /** For a tile the index doesn't rule out but the server hasn't got (yet). */
        val MISSING_LIFETIME = 1.minutes

        /** The tile id of a radar tile's upstream URL, or "" when it has none ([placeOf]). */
        fun tileIdOf(upstream: String): String = placeOf(upstream)?.first ?: ""

        /** The tile id and z/x/y of a radar tile's upstream URL, `.../<tileId>/<z>/<x>/<y>.png`. */
        fun placeOf(upstream: String): Pair<String, Triple<Int, Int, Int>>? {
            val parts = upstream.substringBefore('?').split('/')
            if (parts.size < 4) return null
            val z = parts[parts.size - 3].toIntOrNull() ?: return null
            val x = parts[parts.size - 2].toIntOrNull() ?: return null
            val y = parts[parts.size - 1].substringBefore('.').toIntOrNull() ?: return null
            return parts[parts.size - 4] to Triple(z, x, y)
        }
    }
}
