package com.meteocool.app.map

import com.meteocool.app.resources.Res
import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.RadarLut
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import org.maplibre.compose.resource.MapResourceError
import org.maplibre.compose.resource.MapResourceLoad
import org.maplibre.compose.resource.MapResourceLoadRequest
import org.maplibre.compose.resource.MapResourceProvider
import org.maplibre.compose.resource.MapResourceRequest
import org.jetbrains.compose.resources.ExperimentalResourceApi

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

    private suspend fun radar(url: String): MapResourceLoad {
        val (upstream, palette) = TileUrls.paletteOf(url) ?: return failed(MapResourceError.NotFound, url)
        return try {
            val response = client.get(upstream)
            when {
                // The radar covers only part of the world; tiles outside it don't exist.
                response.status == HttpStatusCode.NotFound || response.status == HttpStatusCode.Forbidden ->
                    MapResourceLoad.NoContent()
                !response.status.isSuccess() -> failed(MapResourceError.Server, "${response.status} for $upstream")
                else -> {
                    val image = PngCodec.decode(response.bodyAsBytes())
                        ?: return failed(MapResourceError.Server, "not a PNG: $upstream")
                    RadarLut.paint(image.pixels, RadarLut.forPalette(palette))
                    MapResourceLoad.Bytes(PngCodec.encode(image))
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

    private companion object {
        const val GLYPH_PREFIX = "app://glyphs/"
    }
}
