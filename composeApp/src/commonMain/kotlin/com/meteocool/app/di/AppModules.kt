package com.meteocool.app.di

import com.meteocool.app.map.mapModule
import com.meteocool.app.map.sheet.sheetModule
import com.meteocool.shared.api.MeteocoolApi
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.StoredAppSettings
import com.meteocool.shared.timeline.TimelineState
import com.russhwolf.settings.Settings
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.mp.KoinPlatform

/** What every feature can inject: HTTP, the backend API, settings, the shared timeline. */
val coreModule = module {
    single { HttpClient() }
    single { MeteocoolApi(get()) }
    single<AppSettings> { StoredAppSettings(Settings()) }
    single { TimelineState(CoroutineScope(SupervisorJob() + Dispatchers.Main)) }
}

/** One line per feature. A new feature adds its module here. */
val appModules: List<Module> = listOf(
    coreModule,
    mapModule,
    sheetModule,
)

/**
 * Starts Koin once per process; [platform] supplies what only the platform can
 * build (the location provider). Safe to call again, e.g. after an Activity is recreated.
 */
fun initKoin(platform: Module) {
    if (KoinPlatform.getKoinOrNull() != null) return
    startKoin { modules(appModules + platform) }
}
