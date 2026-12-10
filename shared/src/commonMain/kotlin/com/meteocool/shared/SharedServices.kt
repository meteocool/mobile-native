package com.meteocool.shared

import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.StoredAppSettings
import com.meteocool.shared.widget.NowcastLoader
import io.ktor.client.HttpClient

/**
 * The wiring the app and its widgets share. The app's Koin module builds its
 * singletons from here; a widget, which runs without the app's Koin graph (an
 * Android receiver, an iOS extension), builds its own from the same functions.
 */
object SharedServices {
    /** Ktor with the platform's engine: OkHttp on Android, Darwin on iOS. */
    fun httpClient(): HttpClient = HttpClient()

    fun api(client: HttpClient = httpClient()): MeteocoolApi = MeteocoolApi(client)

    /** The app's settings store: SharedPreferences on Android, the shared app-group defaults on iOS. */
    fun appSettings(): AppSettings = StoredAppSettings(platformSettings())

    fun nowcastLoader(api: MeteocoolApi = api(), settings: AppSettings = appSettings()): NowcastLoader =
        NowcastLoader(api, settings)
}

internal expect fun platformSettings(): com.russhwolf.settings.Settings
