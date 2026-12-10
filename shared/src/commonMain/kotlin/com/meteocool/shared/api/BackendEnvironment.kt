package com.meteocool.shared.api

import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.SettingKey
import com.meteocool.shared.widget.WidgetSettings
import kotlin.concurrent.Volatile

/**
 * The meteocool backend the app reads from: [api] for the JSON endpoints,
 * [data] for station data and [assets] for radar, lightning and motion tiles.
 * A tile id from one environment's [api] exists only on that environment's [assets].
 *
 * Not covered: push registration ([com.meteocool.shared.alerts.PushApi]),
 * shared links ([com.meteocool.shared.share.MapLink]) and the base map
 * ([TileUrls.BASEMAP]) always use production.
 */
enum class BackendEnvironment(val api: String, val data: String, val assets: String) {
    PRODUCTION("https://api.meteocool.com", "https://data.meteocool.com", "https://assets.meteocool.com"),

    /** meteocool's next backend: the same JSON as production, its own tiles. */
    EXPERIMENTAL("https://api-next.meteocool.com", "https://data-staging.meteocool.com", "https://assets-staging.meteocool.com"),
}

/**
 * The one place that says which [BackendEnvironment] this process uses. It is
 * fixed by the first [start], so a changed [SETTING] takes effect after a restart
 * and a running map never mixes frames of one environment with tiles of the other.
 */
object Backend {
    /** The environment the user chose; read on the next start. */
    val SETTING = SettingKey.enum("settings.backend", BackendEnvironment.PRODUCTION)

    /** The environment the last start ran on, to notice a switch. */
    internal val ACTIVE = SettingKey.enum("settings.backend.active", BackendEnvironment.PRODUCTION)

    /** The environment in use. Production until [start] runs. */
    @Volatile
    var current: BackendEnvironment = BackendEnvironment.PRODUCTION
        private set

    // Two threads starting at once read the same setting and reach the same result,
    // so visibility is all that needs guarding.
    @Volatile
    private var started = false

    /**
     * Fixes [current] from [settings], once per process. When it differs from the
     * environment the previous start ran on, the stored caches of that environment
     * are dropped, so nothing it served shows up after the switch.
     */
    fun start(settings: AppSettings): BackendEnvironment {
        if (started) return current
        val chosen = settings[SETTING]
        if (settings[ACTIVE] != chosen) {
            WidgetSettings.clearCache(settings)
            settings[ACTIVE] = chosen
        }
        current = chosen
        started = true
        return chosen
    }

    /** For tests: back to the state before [start]. */
    internal fun reset() {
        started = false
        current = BackendEnvironment.PRODUCTION
    }
}
