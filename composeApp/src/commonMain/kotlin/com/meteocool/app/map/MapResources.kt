package com.meteocool.app.map

import com.meteocool.app.resources.Res
import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.RadarLut
import com.meteocool.shared.radar.TileIndex
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import org.maplibre.compose.resource.MapResourceError
import org.maplibre.compose.resource.MapResourceLoad
import org.maplibre.compose.resource.MapResourceLoadRequest
import org.maplibre.compose.resource.MapResourceProvider
import org.maplibre.compose.resource.MapResourceRequest
import org.jetbrains.compose.resources.ExperimentalResourceApi
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Answers the two kinds of request the map must not send to the network as they are:
 *
 * - radar tiles, marked with a palette by [TileUrls.radar]. They are served as grayscale
 *   bytes (`rvp6-u8`); this fetches one, colours it with [RadarLut] and hands MapLibre
 *   the coloured PNG. The colouring lives here, in common code, so both platforms draw
 *   the same colours from the same tested table;
 * - glyphs, from the Noto Sans ranges bundled as Compose resources.
 */
class MapResources(private val client: HttpClient) : MapResourceProvider {

    override fun accepts(request: MapResourceRequest): Boolean =
        request.url.startsWith(GLYPH_PREFIX) || TileUrls.paletteOf(request.url) != null

    override suspend fun load(request: MapResourceLoadRequest): MapResourceLoad =
        if (request.url.startsWith(GLYPH_PREFIX)) glyphs(request.url) else radar(request.url)

    /**
     * Tells the provider which tiles [tileId] has, so the ones it lacks are answered here
     * instead of being asked for. Keeps the most recent [MAX_INDEXES].
     */
    fun register(tileId: String, index: TileIndex) = synchronized(lock) {
        indexes.remove(tileId)
        indexes[tileId] = index
        while (indexes.size > MAX_INDEXES) indexes.remove(indexes.keys.first())
    }

    internal fun exists(upstream: String): Boolean {
        // .../<bucket>/<tileId>/<z>/<x>/<y>.png
        val parts = upstream.substringBefore('?').split('/')
        if (parts.size < 4) return true
        val z = parts[parts.size - 3].toIntOrNull() ?: return true
        val x = parts[parts.size - 2].toIntOrNull() ?: return true
        val y = parts[parts.size - 1].substringBefore('.').toIntOrNull() ?: return true
        val index = synchronized(lock) { indexes[parts[parts.size - 4]] } ?: return true
        return index.has(z, x, y)
    }

    private suspend fun radar(url: String): MapResourceLoad {
        val (upstream, palette) = TileUrls.paletteOf(url) ?: return failed(MapResourceError.NotFound, url)
        // A tile id's tiles never change, so MapLibre may keep what it gets for as long as the timeline does.
        val expires = Clock.System.now() + TILE_LIFETIME
        // A tile the frame's index rules out is answered here: no round trip, and no 404 for MapLibre to retry.
        if (!exists(upstream)) return MapResourceLoad.NoContent(expires = expires)
        return try {
            val response = client.get(upstream)
            when {
                // The radar covers only part of the world; tiles outside it don't exist. Kept only briefly:
                // a frame can be published before all its tiles are uploaded.
                response.status == HttpStatusCode.NotFound || response.status == HttpStatusCode.Forbidden ->
                    MapResourceLoad.NoContent(expires = Clock.System.now() + MISSING_LIFETIME)
                !response.status.isSuccess() -> failed(MapResourceError.Server, "${response.status} for $upstream")
                else -> {
                    val image = PngCodec.decode(response.bodyAsBytes())
                        ?: return failed(MapResourceError.Server, "not a PNG: $upstream")
                    RadarLut.paint(image.pixels, RadarLut.forPalette(palette))
                    MapResourceLoad.Bytes(PngCodec.encode(image), expires = expires)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(MapResourceError.Connection, e.message ?: upstream)
        }
    }

    @OptIn(ExperimentalResourceApi::class)
    private suspend fun glyphs(url: String): MapResourceLoad {
        // app://glyphs/Noto%20Sans%20Regular/0-255.pbf -> files/glyphs/NotoSansRegular/0-255.pbf
        val (fontStack, range) = url.removePrefix(GLYPH_PREFIX).split('/', limit = 2)
            .takeIf { it.size == 2 } ?: return failed(MapResourceError.NotFound, url)
        val font = fontStack.replace("%20", "").replace(" ", "").substringBefore("%2C").substringBefore(',')
        return try {
            MapResourceLoad.Bytes(Res.readBytes("files/glyphs/$font/$range"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Only Latin, Greek, Cyrillic and punctuation are bundled.
            MapResourceLoad.NoContent()
        }
    }

    private fun failed(reason: MapResourceError, message: String) = MapResourceLoad.Failed(reason, message)

    private val lock = SynchronizedObject()
    private val indexes = LinkedHashMap<String, TileIndex>()

    private companion object {
        const val GLYPH_PREFIX = "app://glyphs/"

        /** Enough for every loaded frame's tile and its networks' several times over. */
        const val MAX_INDEXES = 512

        val TILE_LIFETIME = 1.hours

        /** For a tile the index doesn't rule out but the server hasn't got (yet). */
        val MISSING_LIFETIME = 1.minutes
    }
}
