package com.meteocool.app.map

import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.FrameComposer
import com.meteocool.shared.radar.FramePlan
import com.meteocool.shared.radar.RadarFrame
import com.meteocool.shared.radar.RadarFrames
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.RadarPng
import com.meteocool.shared.radar.RadarTrace
import com.meteocool.shared.radar.TileAddress
import com.meteocool.shared.radar.TileCut
import com.meteocool.shared.radar.TileMask
import com.meteocool.shared.radar.TileRecipe
import com.meteocool.shared.radar.ValuePng
import com.meteocool.shared.radar.ValueTile
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.isSuccess
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.time.TimeSource

/**
 * Measures [FrameComposer] on a device, without drawing anything: a debug probe for L1.2, behind
 * `map.debug.radar_trace` ([RadarTrace]). Once per app start it takes the second newest past frame, the one the
 * measuring script steps to first, downloads its value tiles for the Germany view at z6 and composes every tile
 * of the view (the z6 tiles and the coarser ones the map asks for first), timing each.
 *
 * The downloads are done first and not timed. After the map has settled and one warm-up pass, the frame is composed
 * three times over on [Dispatchers.Default] and on one thread, each with a cold mask cache (as on a cold step) and
 * a warm one. `procUs` is a tile's wall time, which is its CPU time on one thread. It prints `MCT compose-tile` per
 * tile and `MCT compose-frame` per pass.
 */
internal object ComposerProbe {
    /** The z6 tiles of Germany at 51.2, 10.4, z6 on the measuring emulator (1080×2424), as the baseline's logs show. */
    private val VIEW = (33..34).flatMap { x -> (41..43).map { y -> TileAddress(6, x, y) } }

    private var done = false
    private val lock = SynchronizedObject()

    suspend fun runOnce(client: HttpClient, frames: RadarFrames, palette: String) {
        val past = frames.frames.filter { !it.forecast }
        val frame = past.getOrNull(past.size - 2)?.takeIf { it.networkTileIds.isNotEmpty() } ?: return
        if (done) return
        try {
            probe(client, frame, palette)
            done = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A debug probe must never take the app down (on iOS an escaping exception ends the process).
            RadarTrace.line { "compose-error $e" }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun probe(client: HttpClient, frame: RadarFrame, palette: String) {
        withContext(Dispatchers.Default) {
            val plan = FramePlan.of(frame, palette, capNetworks = true)
            val addresses = LinkedHashSet<TileAddress>()
            (6 downTo 3).forEach { z -> VIEW.forEach { addresses += it.ancestor(z) } }
            val recipes = addresses.mapNotNull { plan.recipe(it.z, it.x, it.tmsY) }
            val urls = recipes.flatMap { recipe -> recipe.parts.map { upstream(it.input.tileId, it.input.bucket, it.from) } }.distinct()
            val bytes = coroutineScope {
                urls.map { url -> async { url to runCatching { client.get(url).takeIf { it.status.isSuccess() }?.bodyAsBytes() }.getOrNull() } }
                    .awaitAll().toMap()
            }
            RadarTrace.line {
                "compose-start tile=${frame.tileId} step=${frame.step} tiles=${recipes.size} inputs=${plan.inputs.size} " +
                    "downloads=${urls.size} kB=${bytes.values.sumOf { it?.size ?: 0 } / 1024}"
            }
            val lut = RadarLut.forPalette(plan.palette)
            // Let the map load its own tiles first, then one pass to warm the code up (its numbers are not the
            // composer's but the runtime's first run of it).
            delay(15_000)
            pass("warmup", "cold", Dispatchers.Default, recipes, bytes, lut, HashMap())
            repeat(3) { run ->
                listOf("normal" to Dispatchers.Default, "1thread" to Dispatchers.Default.limitedParallelism(1)).forEach { (mode, dispatcher) ->
                    val masks = HashMap<Triple<TileCut.Piece, TileAddress, Int>, TileMask>()
                    listOf("cold", "warm").forEach { state ->
                        pass("$mode-r${run + 1}", state, dispatcher, recipes, bytes, lut, masks)
                    }
                }
            }
        }
    }

    private suspend fun pass(
        mode: String,
        state: String,
        dispatcher: CoroutineDispatcher,
        recipes: List<TileRecipe>,
        bytes: Map<String, ByteArray?>,
        lut: IntArray,
        masks: HashMap<Triple<TileCut.Piece, TileAddress, Int>, TileMask>,
    ) {
        fun mask(piece: TileCut.Piece, at: TileAddress, size: Int): TileMask {
            val key = Triple(piece, at, size)
            synchronized(lock) { masks[key] }?.let { return it }
            val made = piece.inside(at.z, at.x, at.tmsY, size)
            synchronized(lock) { masks[key] = made }
            return made
        }
        val clock = TimeSource.Monotonic
        val wall = clock.markNow()
        val times = coroutineScope {
            recipes.map { recipe ->
                async(dispatcher) {
                    val sources = recipe.parts.map { bytes[upstream(it.input.tileId, it.input.bucket, it.from)] }
                    val start = clock.markNow()
                    var read = 0L
                    var composed = 0L
                    val out = if (recipe.passThrough && sources[0] != null) {
                        RadarPng.colour(sources[0]!!, lut)
                    } else {
                        null
                    } ?: run {
                        val tiles: List<ValueTile?> = sources.map { it?.let(ValuePng::read) }
                        read = start.elapsedNow().inWholeMicroseconds
                        val tile = FrameComposer.compose(recipe, tiles, ::mask)
                        composed = start.elapsedNow().inWholeMicroseconds - read
                        ValuePng.write(tile, lut)
                    }
                    val total = start.elapsedNow().inWholeMicroseconds
                    RadarTrace.line {
                        val at = recipe.at
                        "compose-tile mode=$mode masks=$state at=${at.z}/${at.x}/${at.tmsY} parts=${recipe.parts.size} " +
                            "pass=${recipe.passThrough} in=${sources.sumOf { it?.size ?: 0 }} out=${out.size} procUs=$total " +
                            "readUs=$read composeUs=$composed writeUs=${if (read == 0L && composed == 0L) 0 else total - read - composed}"
                    }
                    total
                }
            }.awaitAll()
        }
        if (times.isEmpty()) return
        val sorted = times.sorted()
        RadarTrace.line {
            "compose-frame mode=$mode masks=$state tiles=${recipes.size} pass=${recipes.count { it.passThrough }} " +
                "cpuMs=${times.sum() / 1000} wallMs=${wall.elapsedNow().inWholeMilliseconds} " +
                "medianUs=${sorted[sorted.size / 2]} p90Us=${sorted[(sorted.size * 9) / 10]}"
        }
    }

    private fun upstream(tileId: String, bucket: String, at: TileAddress): String =
        "${TileUrls.assets}/$bucket/$tileId/${at.z}/${at.x}/${at.tmsY}.png"
}
