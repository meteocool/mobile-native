package com.meteocool.app.alerts

import com.meteocool.app.di.initKoin
import com.meteocool.app.di.iosPlatformModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.mp.KoinPlatform
import platform.BackgroundTasks.BGAppRefreshTask
import platform.BackgroundTasks.BGTaskScheduler

private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

/**
 * Registers the background rain check. iOS requires this before the app
 * finishes launching, so the Swift app calls it from its initialiser.
 */
fun registerRainAlerts() {
    BGTaskScheduler.sharedScheduler.registerForTaskWithIdentifier(RAIN_ALERT_TASK, null) { task ->
        val refresh = task as? BGAppRefreshTask ?: return@registerForTaskWithIdentifier
        initKoin(iosPlatformModule())
        val koin = KoinPlatform.getKoin()
        val job = scope.launch {
            val success = runCatching { koin.get<RainAlertMonitor>().check() }.isSuccess
            if (!isActive) return@launch // expired; the handler already completed the task
            // One request at a time: queue the next run before this one ends.
            koin.get<AlertsPlatform>().schedule(true)
            refresh.setTaskCompletedWithSuccess(success)
        }
        refresh.expirationHandler = {
            job.cancel()
            refresh.setTaskCompletedWithSuccess(false)
        }
    }
}
