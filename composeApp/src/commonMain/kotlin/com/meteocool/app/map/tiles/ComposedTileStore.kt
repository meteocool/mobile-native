package com.meteocool.app.map.tiles

import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.FrameComposer
import com.meteocool.shared.radar.Part
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.RadarPng
import com.meteocool.shared.radar.RadarTrace
import com.meteocool.shared.radar.TileAddress
import com.meteocool.shared.radar.TileCache
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import com.meteocool.shared.radar.TileRecipe
import com.meteocool.shared.radar.ValuePng
import com.meteocool.shared.radar.ValueTile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.maplibre.compose.resource.MapResourceError
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.TimeSource

/**
 * Composed radar tiles: one coloured PNG per [TileRecipe], made from its parts' value tiles ([ValueTileStore]) by
 * [FrameComposer], by the recipe's [TileRecipe.key]. Two steps whose parts are the same share the key and the tile.
 *
 * - **One composition per key**, shared by everyone who asks while it runs. Like a fetch in [ValueTileStore], one
 *   only the map waits for is cancelled when the last caller leaves, and its parts' fetches with it; one a preload
 *   started or joined runs to the end.
 * - The parts are fetched at once; the pixel work (decode, compose, write) takes one of [COMPOSE_PARALLEL] permits
 *   only once they are all in, so a slow part holds up its own tile and no other.
 * - **A tile missing a part is never kept under its key.** A part the server lacks ([ValueTileStore.Result.Missing]),
 *   that failed, that isn't a value tile or that [FrameComposer.composeAll] had to leave out makes the tile partial:
 *   it is answered with what arrived, kept only until [ValueTileStore.MISSING_LIFETIME] from now, and composed again
 *   when asked for after that. Only a tile that had all its parts goes into the [TileCache].
 * - A tile with nothing in it is kept as an empty array and answered as [Result.Empty].
 * - Both the whole tiles and the partial ones are bounded in bytes ([maxBytes], [PARTIAL_BYTES]), each tile counted
 *   with its key and [ENTRY_BYTES] on top, so even empty tiles fill them.
 *
 * [mask] gives a crossing piece's pixels (`piece, address, size`); the caller caches them. The compositions run in
 * [scope]; [now] is the clock partial tiles expire by. Nothing here throws for what a server sends: a tile that
 * can't be made is [Result.Failed].
 */
class ComposedTileStore(
    private val values: ValueTileStore,
    private val scope: CoroutineScope,
    private val mask: (TileCut.Piece, TileAddress, Int) -> TileMask,
    maxBytes: Int = CACHE_BYTES,
    private val now: () -> Instant = { Clock.System.now() },
) {
    sealed interface Result {
        /** A coloured PNG; [expires] is set when the tile is partial and should be asked for again then. */
        class Bytes(val bytes: ByteArray, val expires: Instant? = null) : Result

        /** The tile is transparent: every part that arrived is empty there. Partial ones carry an [expires]. */
        class Empty(val expires: Instant? = null) : Result

        /** None of the parts is on the server (yet). */
        class Missing(val expires: Instant) : Result

        class Failed(val reason: MapResourceError, val message: String) : Result
    }

    /** The tile for [recipe] if it is kept whole or partial and not expired, or null. */
    fun cached(recipe: TileRecipe): Result? = synchronized(lock) { kept(recipe.key) }

    /**
     * The tile for [recipe], kept or composed. A [preload] composition is never cancelled; otherwise it is cancelled
     * when this call and every other one waiting for it are.
     */
    suspend fun get(recipe: TileRecipe, preload: Boolean): Result {
        val key = recipe.key
        val composition = synchronized(lock) {
            kept(key)?.let { return it }
            val running = inFlight[key]?.also {
                it.awaiters++
                if (preload) it.preload = true
            }
            running ?: Composition(scope.async { composeSafely(recipe, preload) }, preload = preload).also { created ->
                inFlight[key] = created
                created.job.invokeOnCompletion { synchronized(lock) { if (inFlight[key] === created) inFlight.remove(key) } }
            }
        }
        try {
            return composition.job.await()
        } finally {
            release(key, composition)
        }
    }

    /** Whether any composition is running. */
    fun busy(): Boolean = synchronized(lock) { inFlight.isNotEmpty() }

    /** How many partial tiles are kept, expired or not: for tests, which check a whole tile leaves none behind. */
    internal fun partialCount(): Int = synchronized(lock) { partials.size }

    /** Suspends until no composition is running. */
    suspend fun awaitSettled() {
        while (busy()) delay(ValueTileStore.SETTLE_POLL)
    }

    private fun release(key: String, composition: Composition) = synchronized(lock) {
        composition.awaiters--
        if (composition.awaiters == 0 && !composition.preload && !composition.job.isCompleted) {
            if (inFlight[key] === composition) inFlight.remove(key)
            composition.job.cancel()
        }
    }

    /** A kept answer for [key], guarded by [lock]. */
    private fun kept(key: String): Result? {
        cache.hit(key)?.let { return if (it.isEmpty()) Result.Empty() else Result.Bytes(it) }
        val partial = partials[key] ?: return null
        if (now() >= partial.expires) {
            forget(key)
            return null
        }
        return if (partial.bytes.isEmpty()) Result.Empty(partial.expires) else Result.Bytes(partial.bytes, partial.expires)
    }

    private suspend fun composeSafely(recipe: TileRecipe, preload: Boolean): Result = try {
        compose(recipe, preload)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.Failed(MapResourceError.Server, e.message ?: recipe.key)
    }

    private suspend fun compose(recipe: TileRecipe, preload: Boolean): Result {
        val start = if (RadarTrace.enabled) TimeSource.Monotonic.markNow() else null
        val got = coroutineScope {
            recipe.parts.map { part -> async { values.get(upstreamOf(recipe.palette, part), preload) } }.awaitAll()
        }
        val fetched = start?.elapsedNow()
        val bytes = got.filterIsInstance<ValueTileStore.Result.Bytes>()
        if (bytes.isEmpty()) {
            val failed = got.filterIsInstance<ValueTileStore.Result.Failed>().firstOrNull()
            val result = failed?.let { Result.Failed(it.reason, it.message) }
                ?: Result.Missing(got.filterIsInstance<ValueTileStore.Result.Missing>().minOfOrNull { it.expires } ?: shortly())
            RadarTrace.line { "comp none ${result::class.simpleName} ${recipe.key}" }
            return result
        }
        val lut = RadarLut.forPalette(recipe.palette)
        var workUs = 0L
        val (png, partial) = gate.withPermit {
            val work = if (start != null) TimeSource.Monotonic.markNow() else null
            paint(recipe, got, lut).also { if (work != null) workUs = work.elapsedNow().inWholeMicroseconds }
        } ?: return Result.Failed(MapResourceError.Server, "no value tile among the parts of ${recipe.key}")
        val expires = if (partial) shortly() else null
        synchronized(lock) {
            if (expires == null) {
                // The whole tile replaces a partial one kept under the same key, which would only take up budget now.
                forget(recipe.key)
                cache.put(recipe.key, png)
            } else {
                forget(recipe.key)
                partials[recipe.key] = Partial(png, expires)
                partialBytes += costOf(recipe.key, png)
                while (partials.size > MAX_PARTIALS || partialBytes > PARTIAL_BYTES) forget(partials.keys.first())
            }
        }
        if (start != null && fetched != null) {
            RadarTrace.line {
                "comp parts=${recipe.parts.size} partial=$partial fetch=${fetched.inWholeMilliseconds} " +
                    "ms=${start.elapsedNow().inWholeMilliseconds} workUs=$workUs in=${bytes.sumOf { it.bytes.size }} " +
                    "out=${png.size} ${recipe.key}"
            }
        }
        return if (png.isEmpty()) Result.Empty(expires) else Result.Bytes(png, expires)
    }

    /** The coloured PNG for [recipe] from what [got] holds, and whether it is partial; null when no part is a value tile. */
    private fun paint(recipe: TileRecipe, got: List<ValueTileStore.Result>, lut: IntArray): Pair<ByteArray, Boolean>? {
        if (recipe.passThrough) {
            val body = (got.single() as ValueTileStore.Result.Bytes).bytes
            // The shortcut: only the palette is rewritten. A value tile it can't recolour is decoded and written.
            val coloured = RadarPng.colour(body, lut) ?: ValuePng.read(body)?.let { encode(it, lut) }
            return coloured?.let { it to false }
        }
        val tiles = got.map { (it as? ValueTileStore.Result.Bytes)?.bytes?.let(ValuePng::read) }
        val unread = got.indices.count { got[it] is ValueTileStore.Result.Bytes && tiles[it] == null }
        // Nothing arrived that is a value tile: a failure, not a transparent tile.
        if (tiles.all { it == null }) return null
        val composed = FrameComposer.composeAll(recipe, tiles, mask)
        val lacking = got.count { it !is ValueTileStore.Result.Bytes } + unread + composed.skipped
        return encode(composed.tile, lut) to (lacking > 0)
    }

    /** [tile] as a coloured PNG, or an empty array when it has nothing in it. */
    private fun encode(tile: ValueTile, lut: IntArray): ByteArray =
        if (tile.values.all { it.toInt() == 0 }) EMPTY else ValuePng.write(tile, lut)

    private fun shortly(): Instant = now() + ValueTileStore.MISSING_LIFETIME

    /** Drops the partial tile kept for [key], if any. Guarded by [lock]. */
    private fun forget(key: String) {
        partials.remove(key)?.let { partialBytes -= costOf(key, it.bytes) }
    }

    /** A composition running, with its callers and whether a preload started or joined it. Guarded by [lock]. */
    private class Composition(val job: Deferred<Result>, var preload: Boolean, var awaiters: Int = 1)

    private class Partial(val bytes: ByteArray, val expires: Instant)

    private val lock = SynchronizedObject()
    private val cache = TileCache(maxBytes, ::costOf)
    private val partials = LinkedHashMap<String, Partial>()
    private var partialBytes = 0
    private val inFlight = HashMap<String, Composition>()
    private val gate = Semaphore(COMPOSE_PARALLEL)

    companion object {
        /** Composed PNG bytes: the plan's budget, a few dozen screens of steps. */
        const val CACHE_BYTES = 20 * 1024 * 1024

        /** Compositions doing pixel work at once; each holds a few 512 px tiles' values. */
        const val COMPOSE_PARALLEL = 2

        /** Partial tiles kept until they expire; they are few, and each is asked for again a minute later. */
        const val MAX_PARTIALS = 256

        /** The partial tiles' bytes, counted as in the cache: a few screens of them. */
        const val PARTIAL_BYTES = 4 * 1024 * 1024

        /** What a kept tile costs beyond its bytes and its key: the entry itself. An empty tile costs this and its key. */
        const val ENTRY_BYTES = 64

        /** A kept tile's cost against its budget: its bytes, its key (two bytes a character) and [ENTRY_BYTES]. */
        private fun costOf(key: String, tile: ByteArray): Int = tile.size + 2 * key.length + ENTRY_BYTES

        private val EMPTY = ByteArray(0)

        /** The upstream URL of [part]'s value tile, as [ValueTileStore] keys it. */
        fun upstreamOf(palette: String, part: Part): String {
            val url = TileUrls.radar(part.input.tileId, palette, part.input.bucket)
                .replace("{z}", "${part.from.z}").replace("{x}", "${part.from.x}").replace("{y}", "${part.from.tmsY}")
            return TileUrls.paletteOf(url)?.first ?: url
        }
    }
}
