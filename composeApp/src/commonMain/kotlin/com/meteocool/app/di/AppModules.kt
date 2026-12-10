package com.meteocool.app.di

import com.meteocool.app.alerts.alertsModule
import com.meteocool.app.links.linksModule
import com.meteocool.app.map.mapModule
import com.meteocool.app.map.sheet.sheetModule
import com.meteocool.shared.SharedServices
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.timeline.TimelineState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.mp.KoinPlatform

/** What every feature can inject: HTTP, the backend API, settings, the shared timeline. */
val coreModule = module {
    single { SharedServices.httpClient() }
    single { SharedServices.api(get()) }
    // The shared store: on iOS it is the App Group suite, so the widget reads it too.
    single<AppSettings> { SharedServices.appSettings() }
    single { TimelineState(CoroutineScope(SupervisorJob() + Dispatchers.Main)) }
}

/** One line per feature. A new feature adds its module here. */
val appModules: List<Module> = listOf(
    coreModule,
    mapModule,
    sheetModule,
    alertsModule,
    linksModule,
)

/**
 * Starts Koin once per process; [platform] supplies what only the platform can
 * build (the location provider). Safe to call again, e.g. after an Activity is recreated.
 */
fun initKoin(platform: Module) {
    if (KoinPlatform.getKoinOrNull() != null) return
    startKoin { modules(appModules + platform) }
}
