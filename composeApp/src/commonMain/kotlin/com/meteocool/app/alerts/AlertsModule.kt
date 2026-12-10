package com.meteocool.app.alerts

import com.meteocool.shared.alerts.PushApi
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val alertsModule = module {
    includes(alertsPlatformModule())
    singleOf(::AlertRepository)
    singleOf(::RainAlertMonitor)
    single { PushApi(get()) }
    viewModelOf(::AlertsViewModel)
}
