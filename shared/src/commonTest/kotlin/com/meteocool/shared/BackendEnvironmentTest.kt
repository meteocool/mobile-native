package com.meteocool.shared

import com.meteocool.shared.alerts.PushApi
import com.meteocool.shared.api.Backend
import com.meteocool.shared.api.BackendEnvironment
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.api.TileUrls
import com.meteocool.shared.forecast.RainForecast
import com.meteocool.shared.settings.StoredAppSettings
import com.meteocool.shared.share.MapLink
import com.meteocool.shared.stations.StationParameter
import com.meteocool.shared.widget.WidgetSettings
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackendEnvironmentTest {
    @BeforeTest @AfterTest fun clean() = Backend.reset()

    private fun settings(chosen: BackendEnvironment? = null) =
        StoredAppSettings(MapSettings()).also { s -> chosen?.let { s[Backend.SETTING] = it } }

    private val requested = mutableListOf<String>()
    private val client = HttpClient(MockEngine { request ->
        requested += request.url.toString()
        respondError(HttpStatusCode.ServiceUnavailable)
    })

    @Test fun `production until started and by default`() {
        assertEquals(BackendEnvironment.PRODUCTION, Backend.current)
        assertEquals(BackendEnvironment.PRODUCTION, Backend.start(settings()))
    }

    @Test fun `the experimental environment moves the api and the data and asset hosts`() = runTest {
        Backend.start(settings(BackendEnvironment.EXPERIMENTAL))
        val api = MeteocoolApi(client)
        api.lightning()
        api.stations(StationParameter.entries.first())
        api.mapPreview(52.52, 13.41, 7.0, wide = false, palette = "default")
        assertTrue(requested[0].startsWith("https://api-next.meteocool.com/v3/lightning/layer"), requested[0])
        assertTrue(requested[1].startsWith("https://data-staging.meteocool.com/stations/"), requested[1])
        assertTrue(requested[2].startsWith("https://api-next.meteocool.com/"), requested[2])
        assertTrue(TileUrls.radar("abc", "nws").startsWith("https://assets-staging.meteocool.com/meteoradar/abc/"))
        assertTrue(TileUrls.radar("abc", "nws", TileUrls.NOWCAST_BUCKET).startsWith("https://assets-staging.meteocool.com/meteonowcast/abc/"))
        assertEquals("https://assets-staging.meteocool.com/meteoradar/l1/{z}/{x}/{y}.pbf", TileUrls.lightning("l1"))
        assertEquals("https://assets-staging.meteocool.com/meteoradar/m1/{z}/{x}/{y}.pbf", TileUrls.motion("m1"))
    }

    @Test fun `production keeps the hosts the app always used`() {
        Backend.start(settings())
        assertEquals("https://assets.meteocool.com/meteoradar/l1/{z}/{x}/{y}.pbf", TileUrls.lightning("l1"))
        assertTrue(TileUrls.radar("abc", "nws").startsWith("https://assets.meteocool.com/meteoradar/abc/"))
    }

    @Test fun `push registration the base map and shared links stay on production`() = runTest {
        Backend.start(settings(BackendEnvironment.EXPERIMENTAL))
        val push = PushApi(client)
        push.register(JsonObject(emptyMap()))
        push.unregister("token")
        assertEquals(listOf("https://api.meteocool.com/post_location", "https://api.meteocool.com/unregister"), requested)
        assertTrue(TileUrls.BASEMAP.startsWith("https://map.meteocool.com/"))
        assertEquals("https://app.meteocool.com", MapLink.ORIGIN)
    }

    @Test fun `the environment is fixed for the process once started`() {
        val settings = settings(BackendEnvironment.EXPERIMENTAL)
        Backend.start(settings)
        settings[Backend.SETTING] = BackendEnvironment.PRODUCTION
        assertEquals(BackendEnvironment.EXPERIMENTAL, Backend.start(settings))
        assertEquals(BackendEnvironment.EXPERIMENTAL, Backend.current)
    }

    @Test fun `a switch drops the cached widget forecast of the other environment`() {
        val settings = settings()
        Backend.start(settings)
        WidgetSettings.cache(settings, 52.5, 13.4, 1000, forecast())
        Backend.reset()
        settings[Backend.SETTING] = BackendEnvironment.EXPERIMENTAL
        Backend.start(settings)
        assertNull(WidgetSettings.cached(settings, 52.5, 13.4, 1100))

        // Switching back drops what the experimental backend served, too.
        WidgetSettings.cache(settings, 52.5, 13.4, 1000, forecast())
        Backend.reset()
        settings[Backend.SETTING] = BackendEnvironment.PRODUCTION
        Backend.start(settings)
        assertNull(WidgetSettings.cached(settings, 52.5, 13.4, 1100))
    }

    @Test fun `a restart on the same environment keeps the cache`() {
        val settings = settings(BackendEnvironment.EXPERIMENTAL)
        Backend.start(settings)
        WidgetSettings.cache(settings, 52.5, 13.4, 1000, forecast())
        Backend.reset()
        Backend.start(settings)
        assertNotNull(WidgetSettings.cached(settings, 52.5, 13.4, 1100))
    }

    @Test fun `an unreachable experimental backend reads as a failed load`() = runTest {
        Backend.start(settings(BackendEnvironment.EXPERIMENTAL))
        val api = MeteocoolApi(client)
        assertNull(api.radarFrames())
        assertNull(api.lightning())
    }

    @Test fun `a cached forecast from the other environment is ignored`() {
        // The iOS app and its widget extension share the cache but may run on different environments.
        val settings = settings()
        Backend.start(settings)
        WidgetSettings.cache(settings, 52.5, 13.4, 1000, forecast())
        Backend.reset()
        Backend.start(settings(BackendEnvironment.EXPERIMENTAL))
        assertNull(WidgetSettings.cached(settings, 52.5, 13.4, 1100))
        Backend.reset()
        Backend.start(settings())
        assertNotNull(WidgetSettings.cached(settings, 52.5, 13.4, 1100))
    }

    @Test fun `an unknown stored backend falls back to production`() {
        val raw = MapSettings()
        raw.putString("settings.backend", "STAGING_OLD")
        assertEquals(BackendEnvironment.PRODUCTION, Backend.start(StoredAppSettings(raw)))
    }

    private fun forecast() = RainForecast(1000, 300, List(18) { 30.0 }, observed = 1, threshold = 20.0)
}
