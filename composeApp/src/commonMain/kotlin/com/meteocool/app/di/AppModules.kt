package com.meteocool.app.di

import com.meteocool.app.alerts.alertsModule
import com.meteocool.app.core.location.LocationSwitch
import com.meteocool.app.links.linksModule
import com.meteocool.app.map.mapModule
import com.meteocool.app.map.sheet.sheetModule
import com.meteocool.shared.SharedServices
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.timeline.TimelineState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.mp.KoinPlatform

/** What every feature can inject: HTTP, the backend API, settings, the shared timeline, the location switch. */
val coreModule = module {
    single { SharedServices.httpClient() }
    single { SharedServices.api(get()) }
    // The shared store: on iOS it is the App Group suite, so the widget reads it too.
    single<AppSettings> { SharedServices.appSettings() }
    single { TimelineState(CoroutineScope(SupervisorJob() + Dispatchers.Main)) }
    single { LocationSwitch() }
}

/** One line per feature. A new feature adds its module here. */
val appModules: List<Module> = listOf(
    coreModule,
    mapModule,
    sheetModule,
    alertsModule,
    linksModule,
)

private val koinStart = SynchronizedObject()

/**
 * Starts Koin once per process; [platform] supplies what only the platform can
 * build (the location provider). A second call does nothing, from any thread:
 * iOS calls it from the app and from the background task, which runs on a
 * background queue. Android calls it once, from `MeteocoolApplication`.
 */
fun initKoin(platform: Module) = synchronized(koinStart) {
    if (KoinPlatform.getKoinOrNull() == null) startKoin { modules(appModules + platform) }
}
