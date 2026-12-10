package com.meteocool.mobile.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.updateAll
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters

/** Declared in the manifest; Android calls it every `updatePeriodMillis` and when a widget is placed. */
class NowcastWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NowcastWidget()

    companion object {
        private const val REFRESH_WORK = "nowcast-widget-refresh"

        /**
         * Redraws every placed widget, e.g. when the app goes to the background with a
         * fresh location. Runs as unique WorkManager work, so the fetch survives the app's
         * process being cut back, and a second call replaces a pending one instead of
         * fetching twice.
         */
        fun refreshAll(context: Context) {
            val request = OneTimeWorkRequestBuilder<NowcastRefreshWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(REFRESH_WORK, ExistingWorkPolicy.REPLACE, request)
        }
    }
}

/** Fetches and redraws every placed nowcast widget. */
class NowcastRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        NowcastWidget().updateAll(applicationContext)
        return Result.success()
    }
}
