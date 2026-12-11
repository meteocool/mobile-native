package com.meteocool.shared

import com.russhwolf.settings.Settings
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import okhttp3.Dispatcher

/** The app's default SharedPreferences, through multiplatform-settings' no-arg factory. */
internal actual fun platformSettings(): Settings = Settings()

internal actual fun platformHttpClient(block: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(OkHttp) {
    engine {
        config {
            dispatcher(Dispatcher().apply { maxRequests = 64; maxRequestsPerHost = TILE_CONNECTIONS_PER_HOST })
        }
    }
    block()
}
