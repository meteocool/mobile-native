package com.meteocool.shared

import com.meteocool.shared.api.Backend
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.StoredAppSettings
import com.meteocool.shared.widget.NowcastLoader
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout

/**
 * The wiring the app and its widgets share. The app's Koin module builds its
 * singletons from here; a widget, which runs without the app's Koin graph (an
 * Android receiver, an iOS extension), builds its own from the same functions.
 */
object SharedServices {
    /**
     * Ktor with the platform's engine: OkHttp on Android, Darwin on iOS. Timeouts are set so a
     * stalled request fails instead of holding a tile fetch, and the playback waiting on it, forever.
     */
    fun httpClient(): HttpClient = platformHttpClient {
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 15_000
            requestTimeoutMillis = 20_000
        }
    }

    /** The API on this process's [Backend] environment, fixed by the first call here or to [appSettings]. */
    fun api(client: HttpClient = httpClient()): MeteocoolApi {
        val backend = Backend.start(appSettings())
        return MeteocoolApi(client, backend.api, backend.data)
    }

    /**
     * The app's settings store: SharedPreferences on Android, the shared app-group defaults on iOS.
     * One instance per process, so a write through it reaches every observer, the app's
     * and a widget's alike. The first call also fixes the [Backend] environment for this process.
     */
    fun appSettings(): AppSettings = settings

    private val settings: AppSettings by lazy { StoredAppSettings(platformSettings()).also { Backend.start(it) } }

    fun nowcastLoader(api: MeteocoolApi = api(), settings: AppSettings = appSettings()): NowcastLoader =
        NowcastLoader(api, settings)
}

internal expect fun platformSettings(): com.russhwolf.settings.Settings

/**
 * The platform's engine, opened up to [TILE_CONNECTIONS_PER_HOST] connections per host: a radar step at a border
 * asks for DWD's tiles and several networks' from the one tile host at once, and OkHttp's default of 5 per
 * host queued them behind each other.
 */
internal expect fun platformHttpClient(block: HttpClientConfig<*>.() -> Unit): HttpClient

internal const val TILE_CONNECTIONS_PER_HOST = 16

