package com.meteocool.mobile

import android.app.Application
import com.meteocool.app.di.initKoin

/**
 * Starts Koin once per process, before any activity, receiver or worker runs.
 * WorkManager may start the process for a background alert check while the
 * launcher activity starts too; starting Koin here keeps them from racing.
 */
class MeteocoolApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        initKoin(this)
    }
}
