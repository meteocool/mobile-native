package com.meteocool.shared

import com.russhwolf.settings.NSUserDefaultsSettings
import com.russhwolf.settings.Settings
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin
import platform.Foundation.NSUserDefaults

/** The app group both the app and its widget extension read; see the entitlements in iosApp. */
const val APP_GROUP = "group.com.meteocool.mobile"

/**
 * The app group's defaults, so the widget extension sees what the app saved. Without the
 * entitlement (an unsigned build) the suite still works, only private to each process.
 */
internal actual fun platformSettings(): Settings =
    NSUserDefaultsSettings(NSUserDefaults(suiteName = APP_GROUP))

internal actual fun platformHttpClient(block: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(Darwin) {
    engine {
        configureSession { HTTPMaximumConnectionsPerHost = TILE_CONNECTIONS_PER_HOST.toLong() }
    }
    block()
}
