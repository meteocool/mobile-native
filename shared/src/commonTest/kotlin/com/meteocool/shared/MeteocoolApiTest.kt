package com.meteocool.shared

import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.radar.RadarArchive
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeteocoolApiTest {
    private val requested = mutableListOf<String>()

    private fun api(status: HttpStatusCode = HttpStatusCode.OK, body: String = "") = MeteocoolApi(
        HttpClient(
            MockEngine { request ->
                requested += request.url.toString()
                if (status == HttpStatusCode.OK) respond(body) else respondError(status)
            },
        ),
        api = "https://api.test",
        data = "https://data.test",
    )

    @Test
    fun `asks for the merged timeseries`() = runTest {
        val frames = api(body = """{"products":{"merged":{"60":{"values":{"tile_id":"t","encoding":"rvp6-u8"}}}}}""")
            .radarFrames()
        assertEquals("https://api.test/v3/radar/timeseries?products=merged", requested.single())
        assertEquals(60L, frames?.newestObservation)
    }

    @Test
    fun `live hx also asks for the networks' nowcasts - a past window does not`() = runTest {
        val api = api(body = "{}")
        api.radarFrames("hx")
        api.radarFrames("hx", RadarArchive.Window(100, 200, 200))
        api.radarFrames("colmax")
        assertEquals(
            listOf(
                "https://api.test/v3/radar/timeseries?products=merged&products=nowcast",
                "https://api.test/v3/radar/timeseries?products=merged&start=100&end=200",
                "https://api.test/v3/radar/timeseries?products=colmax",
            ),
            requested,
        )
    }

    @Test
    fun `asks for storms in the box since an hour ago`() = runTest {
        val geoJson = api(body = """{"type":"FeatureCollection","features":[]}""")
            .storms(doubleArrayOf(-10.0, 35.0, 30.0, 60.5), nowSeconds = 3600)
        val url = requested.single()
        assertTrue(
            url.startsWith("https://data.test/storms?bbox=-10.00,35.00,30.00,60.50&since=1970-01-01T00:00:00Z") ||
                url.startsWith("https://data.test/storms?bbox=-10.00%2C35.00%2C30.00%2C60.50&since=1970-01-01T00%3A00%3A00Z"),
            url,
        )
        assertTrue(geoJson!!.contains("FeatureCollection"))
    }

    @Test
    fun `asks for the forecast at the place with dots whatever the locale`() = runTest {
        api(status = HttpStatusCode.ServiceUnavailable).forecast(48.13743, -11.5)
        assertTrue(requested.single().contains("lat=48.1374&lon=-11.5000&threshold=20"), requested.single())
    }

    @Test
    fun `a failed request is null`() = runTest {
        val api = api(status = HttpStatusCode.ServiceUnavailable)
        assertNull(api.lightning())
        assertNull(api.motion())
    }

    @Test
    fun `numbers are written with a fixed number of decimals`() {
        assertEquals("0.05", MeteocoolApi.fixed(0.049, 2))
        assertEquals("-0.50", MeteocoolApi.fixed(-0.5, 2))
        assertEquals("0.00", MeteocoolApi.fixed(-0.001, 2))
        assertEquals("20", MeteocoolApi.fixed(20.0, 0))
    }

    @Test
    fun `a radar value tile URL has no query`() {
        assertEquals("https://assets.meteocool.com/meteoradar/abc/{z}/{x}/{y}.png", TileUrls.value("abc"))
    }

    @Test
    fun `a composed tile URL reads back as its signature and place`() {
        val url = TileUrls.composed("classic-z9-0a1b").replace("{z}/{x}/{y}", "7/66/85")
        assertEquals("app://radar/classic-z9-0a1b/7/66/85", url)
        assertEquals("classic-z9-0a1b" to Triple(7, 66, 85), TileUrls.composedOf(url))
        assertNull(TileUrls.composedOf("app://radar/classic-z9-0a1b/7/66"))
        assertNull(TileUrls.composedOf("app://radar/s/7/x/85"))
        assertNull(TileUrls.composedOf("app://glyphs/a/0-255.pbf"))
    }
}
