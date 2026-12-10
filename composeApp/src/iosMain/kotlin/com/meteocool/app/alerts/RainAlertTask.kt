package com.meteocool.app.alerts

import com.meteocool.app.di.initKoin
import com.meteocool.app.di.iosPlatformModule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.meteocool.shared.settings.AppSettings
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
        // Queue the next run first, as Apple recommends: if this one expires, the chain goes on.
        koin.get<AlertsPlatform>().schedule(koin.get<AppSettings>()[AlertKeys.ENABLED])
        // Started only once the expiration handler is set, so an early expiry still cancels it.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val success = try {
                koin.get<RainAlertMonitor>().check()
                true
            } catch (e: CancellationException) {
                throw e // expired; the handler already completed the task
            } catch (e: Exception) {
                false
            }
            refresh.setTaskCompletedWithSuccess(success)
        }
        refresh.expirationHandler = {
            job.cancel()
            refresh.setTaskCompletedWithSuccess(false)
        }
        job.start()
    }
}
